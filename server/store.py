"""SQLite WAL-backed hazard cache, query engine, and Situation Brief generator."""

from __future__ import annotations

import json
import sqlite3
import threading
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

from server.gazetteer import haversine_km
from server.inform import (
    compute_risk_weighted_priority,
    is_valid_glide_id,
    load_inform_dataset,
    lookup_inform_country,
    ocha_glide_url,
)
from server.models import FeedStatus, HazardEvent, infer_feed_id

_SEVERITY_ORDER: dict[str, int] = {"red": 0, "orange": 1, "yellow": 2, "green": 3}

_SCHEMA_SQL = """
CREATE TABLE IF NOT EXISTS hazards (
    id TEXT PRIMARY KEY,
    domain TEXT NOT NULL,
    category TEXT NOT NULL,
    subcategory TEXT NOT NULL,
    title TEXT NOT NULL,
    summary TEXT NOT NULL,
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    severity TEXT NOT NULL,
    severity_score INTEGER NOT NULL,
    radius_km REAL NOT NULL,
    magnitude_or_metric TEXT NOT NULL,
    population_exposed INTEGER NOT NULL,
    country TEXT NOT NULL,
    region TEXT NOT NULL,
    source_name TEXT NOT NULL,
    source_type TEXT NOT NULL,
    source_url TEXT NOT NULL,
    glide_id TEXT NOT NULL,
    published_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    provenance TEXT NOT NULL,
    siren_eligible INTEGER NOT NULL,
    feed_id TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_hazards_domain ON hazards(domain);
CREATE INDEX IF NOT EXISTS idx_hazards_subcategory ON hazards(subcategory);
CREATE INDEX IF NOT EXISTS idx_hazards_severity ON hazards(severity);
CREATE INDEX IF NOT EXISTS idx_hazards_feed_id ON hazards(feed_id);
CREATE INDEX IF NOT EXISTS idx_hazards_published_at ON hazards(published_at);

CREATE TABLE IF NOT EXISTS feed_statuses (
    feed_id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    source_type TEXT NOT NULL,
    url TEXT NOT NULL,
    status TEXT NOT NULL,
    event_count INTEGER NOT NULL,
    cached_count INTEGER NOT NULL,
    latency_ms REAL NOT NULL,
    last_sync TEXT NOT NULL,
    last_success TEXT NOT NULL,
    error TEXT NOT NULL
);
"""


def _coerce_event(item: HazardEvent | dict[str, Any]) -> HazardEvent:
    return item if isinstance(item, HazardEvent) else HazardEvent.from_dict(item)


def _coerce_status(item: FeedStatus | dict[str, Any]) -> FeedStatus:
    return item if isinstance(item, FeedStatus) else FeedStatus.from_dict(item)


def _split_csv_or_seq(value: list[str] | tuple[str, ...] | set[str] | str | None) -> set[str]:
    if not value:
        return set()
    if isinstance(value, str):
        return {part.strip().lower() for part in value.split(",") if part.strip()}
    return {str(part).strip().lower() for part in value if str(part).strip()}


def _row_to_dict(row: sqlite3.Row) -> dict[str, Any]:
    d = dict(row)
    d["siren_eligible"] = bool(d["siren_eligible"])
    return d


def _published_epoch(published_at: Any) -> float:
    text = str(published_at or "").strip()
    if not text:
        return 0.0
    try:
        iso_candidate = text[:-1] + "+00:00" if text.endswith("Z") else text
        dt = datetime.fromisoformat(iso_candidate)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return dt.timestamp()
    except ValueError:
        return 0.0


def _event_sort_key(item: dict[str, Any], *, use_geo: bool = False) -> tuple[Any, ...]:
    sev_rank = _SEVERITY_ORDER.get(item["severity"], 9)
    neg_score = -int(item["severity_score"])
    neg_epoch = -_published_epoch(item.get("published_at"))
    if use_geo:
        return (sev_rank, neg_score, float(item.get("distance_km", 0.0)), neg_epoch, item["id"])
    return (sev_rank, neg_score, neg_epoch, item["id"])


class HazardStore:
    """Thread-safe SQLite WAL persistence and query store for HazardEvents."""

    def __init__(self, db_path: str = "data/aegisglobe.sqlite") -> None:
        self.db_path = db_path
        if db_path != ":memory:" and not db_path.startswith("file:"):
            Path(db_path).parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(db_path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        with self._lock:
            if db_path != ":memory:":
                self._conn.execute("PRAGMA journal_mode=WAL;")
                self._conn.execute("PRAGMA synchronous=NORMAL;")
            self._conn.executescript(_SCHEMA_SQL)
            self._conn.commit()

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    def upsert_events(
        self,
        events: list[HazardEvent | dict[str, Any]],
        feed_statuses: list[FeedStatus | dict[str, Any]] | None = None,
    ) -> dict[str, int]:
        """Persist fresh events and feed statuses, retaining CACHED records on feed errors."""
        coerced_events = [_coerce_event(ev) for ev in events]
        coerced_statuses = [_coerce_status(st) for st in (feed_statuses or [])]

        with self._lock:
            cur = self._conn.cursor()

            if coerced_statuses:
                events_by_feed: dict[str, set[str]] = {}
                for ev in coerced_events:
                    fid = ev.feed_id or infer_feed_id(ev.source_name)
                    events_by_feed.setdefault(fid, set()).add(ev.id)

                for st in coerced_statuses:
                    if st.status == "OK":
                        keep_ids = events_by_feed.get(st.feed_id, set())
                        if keep_ids:
                            placeholders = ",".join("?" for _ in keep_ids)
                            cur.execute(
                                f"DELETE FROM hazards WHERE feed_id = ? AND id NOT IN ({placeholders})",
                                (st.feed_id, *keep_ids),
                            )
                        else:
                            cur.execute("DELETE FROM hazards WHERE feed_id = ?", (st.feed_id,))
                    else:
                        # Mark existing records from failing feed as CACHED without deleting them.
                        cur.execute(
                            "UPDATE hazards SET provenance = 'CACHED' WHERE feed_id = ?",
                            (st.feed_id,),
                        )

            cur.executemany(
                """
                INSERT INTO hazards (
                    id, domain, category, subcategory, title, summary, lat, lon,
                    severity, severity_score, radius_km, magnitude_or_metric,
                    population_exposed, country, region, source_name, source_type,
                    source_url, glide_id, published_at, updated_at, provenance,
                    siren_eligible, feed_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    domain=excluded.domain,
                    category=excluded.category,
                    subcategory=excluded.subcategory,
                    title=excluded.title,
                    summary=excluded.summary,
                    lat=excluded.lat,
                    lon=excluded.lon,
                    severity=excluded.severity,
                    severity_score=excluded.severity_score,
                    radius_km=excluded.radius_km,
                    magnitude_or_metric=excluded.magnitude_or_metric,
                    population_exposed=excluded.population_exposed,
                    country=excluded.country,
                    region=excluded.region,
                    source_name=excluded.source_name,
                    source_type=excluded.source_type,
                    source_url=excluded.source_url,
                    glide_id=excluded.glide_id,
                    published_at=excluded.published_at,
                    updated_at=excluded.updated_at,
                    provenance=excluded.provenance,
                    siren_eligible=excluded.siren_eligible,
                    feed_id=excluded.feed_id
                """,
                [
                    (
                        ev.id,
                        ev.domain,
                        ev.category,
                        ev.subcategory,
                        ev.title,
                        ev.summary,
                        ev.lat,
                        ev.lon,
                        ev.severity,
                        ev.severity_score,
                        ev.radius_km,
                        ev.magnitude_or_metric,
                        ev.population_exposed,
                        ev.country,
                        ev.region,
                        ev.source_name,
                        ev.source_type,
                        ev.source_url,
                        ev.glide_id,
                        ev.published_at,
                        ev.updated_at,
                        ev.provenance,
                        int(bool(ev.siren_eligible)),
                        ev.feed_id or infer_feed_id(ev.source_name),
                    )
                    for ev in coerced_events
                ],
            )

            if coerced_statuses:
                prev_rows = cur.execute("SELECT feed_id, last_success FROM feed_statuses").fetchall()
                prev_success = {r["feed_id"]: r["last_success"] for r in prev_rows}

                for st in coerced_statuses:
                    if st.status != "OK":
                        cached_cnt = cur.execute(
                            "SELECT COUNT(*) AS c FROM hazards WHERE feed_id = ?",
                            (st.feed_id,),
                        ).fetchone()["c"]
                        st.cached_count = int(cached_cnt)
                        if not st.last_success:
                            st.last_success = prev_success.get(st.feed_id, "")

                    cur.execute(
                        """
                        INSERT INTO feed_statuses (
                            feed_id, name, source_type, url, status, event_count,
                            cached_count, latency_ms, last_sync, last_success, error
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(feed_id) DO UPDATE SET
                            name=excluded.name,
                            source_type=excluded.source_type,
                            url=excluded.url,
                            status=excluded.status,
                            event_count=excluded.event_count,
                            cached_count=excluded.cached_count,
                            latency_ms=excluded.latency_ms,
                            last_sync=excluded.last_sync,
                            last_success=excluded.last_success,
                            error=excluded.error
                        """,
                        (
                            st.feed_id,
                            st.name,
                            st.source_type,
                            st.url,
                            st.status,
                            st.event_count,
                            st.cached_count,
                            st.latency_ms,
                            st.last_sync,
                            st.last_success,
                            st.error,
                        ),
                    )

            total = cur.execute("SELECT COUNT(*) AS c FROM hazards").fetchone()["c"]
            self._conn.commit()
        return {"upserted": len(coerced_events), "total": int(total)}

    def load_snapshot(self, json_path: str | Path, *, mark_cached: bool = True) -> int:
        """Seed SQLite cache from a baseline JSON snapshot file."""
        path = Path(json_path)
        if not path.exists():
            return 0
        payload = json.loads(path.read_text(encoding="utf-8"))
        raw_hazards = payload.get("hazards") or []
        events: list[HazardEvent] = []
        for item in raw_hazards:
            ev = HazardEvent.from_dict(item)
            if mark_cached:
                ev.provenance = "CACHED"
            events.append(ev)
        if not events:
            return 0
        res = self.upsert_events(events)
        return res["upserted"]

    def query_events(
        self,
        *,
        domain: str | None = None,
        categories: list[str] | str | None = None,
        severity: list[str] | str | None = None,
        window_hours: int | None = None,
        q: str | None = None,
        lat: float | None = None,
        lon: float | None = None,
        radius_km: float | None = None,
        as_models: bool = False,
    ) -> list[dict[str, Any]] | list[HazardEvent]:
        """Query persisted hazards with multi-facet filtering and optional Haversine radius."""
        sql = "SELECT * FROM hazards WHERE 1=1"
        params: list[Any] = []

        if domain and domain.strip().lower() in {"natural", "non_natural"}:
            sql += " AND domain = ?"
            params.append(domain.strip().lower())

        cat_set = _split_csv_or_seq(categories)
        if cat_set:
            placeholders = ",".join("?" for _ in cat_set)
            sql += f" AND subcategory IN ({placeholders})"
            params.extend(sorted(cat_set))

        sev_set = _split_csv_or_seq(severity)
        if sev_set:
            placeholders = ",".join("?" for _ in sev_set)
            sql += f" AND severity IN ({placeholders})"
            params.extend(sorted(sev_set))

        if window_hours is not None and window_hours > 0:
            cutoff = (datetime.now(timezone.utc) - timedelta(hours=int(window_hours))).strftime(
                "%Y-%m-%dT%H:%M:%SZ"
            )
            sql += " AND published_at >= ?"
            params.append(cutoff)

        if q and q.strip():
            like_q = f"%{q.strip().lower()}%"
            sql += (
                " AND (LOWER(title) LIKE ? OR LOWER(summary) LIKE ? OR LOWER(country) LIKE ? "
                "OR LOWER(region) LIKE ? OR LOWER(source_name) LIKE ? OR LOWER(glide_id) LIKE ? "
                "OR LOWER(subcategory) LIKE ?)"
            )
            params.extend([like_q] * 7)

        with self._lock:
            rows = self._conn.execute(sql, params).fetchall()

        results: list[dict[str, Any]] = []
        use_geo = lat is not None and lon is not None
        for row in rows:
            item = _row_to_dict(row)
            if use_geo:
                dist = round(haversine_km(float(lat), float(lon), item["lat"], item["lon"]), 2)
                if radius_km is not None and dist > float(radius_km):
                    continue
                item["distance_km"] = dist
            results.append(item)

        results.sort(key=lambda item: _event_sort_key(item, use_geo=use_geo))

        if as_models:
            return [HazardEvent.from_dict(item) for item in results]
        return results

    def get_feed_statuses(self, *, as_models: bool = False) -> list[dict[str, Any]] | list[FeedStatus]:
        with self._lock:
            rows = self._conn.execute("SELECT * FROM feed_statuses ORDER BY feed_id ASC").fetchall()
        items = [dict(r) for r in rows]
        if as_models:
            return [FeedStatus.from_dict(item) for item in items]
        return items

    def get_counts(self, events: list[dict[str, Any]] | None = None) -> dict[str, Any]:
        items = events if events is not None else self.query_events()
        by_sub: dict[str, int] = {}
        counts = {
            "total": len(items),
            "natural": 0,
            "non_natural": 0,
            "red": 0,
            "orange": 0,
            "yellow": 0,
            "green": 0,
            "live": 0,
            "cached": 0,
            "siren_eligible": 0,
            "by_subcategory": by_sub,
        }
        for ev in items:
            domain = ev["domain"]
            sev = ev["severity"]
            sub = ev["subcategory"]
            if domain in counts:
                counts[domain] += 1
            if sev in counts:
                counts[sev] += 1
            if ev["provenance"] == "CACHED":
                counts["cached"] += 1
            else:
                counts["live"] += 1
            if ev["siren_eligible"]:
                counts["siren_eligible"] += 1
            by_sub[sub] = by_sub.get(sub, 0) + 1
        return counts

    def build_situation_brief(
        self,
        events: list[dict[str, Any]] | None = None,
        *,
        title: str = "AegisGlobe Executive Situation Brief",
        max_items: int = 12,
    ) -> dict[str, Any]:
        """Generate Consultant-grade Markdown, shareable WhatsApp/Telegram text, and JSON brief
        enriched with GDACS population exposure, OCHA/ReliefWeb GLIDE reconciliation, and INFORM Risk."""
        items = events if events is not None else self.query_events()
        ordered = sorted(items, key=lambda e: _event_sort_key(e, use_geo=False))
        counts = self.get_counts(ordered)
        feeds = self.get_feed_statuses()
        inform_data = load_inform_dataset()
        inform_release = str(inform_data.get("release") or "INFORM Risk Index")
        generated_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        top = ordered[:max_items]

        # Build ReliefWeb direct URL lookup by verified GLIDE ID for cross-source reconciliation
        reliefweb_url_by_glide: dict[str, str] = {}
        for ev in ordered:
            g = str(ev.get("glide_id") or "").strip().upper()
            src_url = str(ev.get("source_url") or "").strip()
            if is_valid_glide_id(g) and src_url.startswith(("https://reliefweb.int/", "http://reliefweb.int/")):
                reliefweb_url_by_glide.setdefault(g, src_url)

        ok_feeds = sum(1 for f in feeds if f["status"] == "OK")
        err_feeds = [f["feed_id"] for f in feeds if f["status"] != "OK"]
        max_exposure_by_glide: dict[str, int] = {}
        non_glide_exposure = 0
        glide_ids_unique: set[str] = set()
        for ev in ordered:
            pop_val = max(0, int(ev.get("population_exposed") or 0))
            g_norm = str(ev.get("glide_id") or "").strip().upper()
            if is_valid_glide_id(g_norm):
                glide_ids_unique.add(g_norm)
                if pop_val > max_exposure_by_glide.get(g_norm, 0):
                    max_exposure_by_glide[g_norm] = pop_val
            else:
                non_glide_exposure += pop_val
        exposure_total = non_glide_exposure + sum(max_exposure_by_glide.values())

        md_lines = [
            f"# {title}",
            f"**Generated:** {generated_at} UTC  ",
            (
                f"**Active Hazards:** {counts['total']} "
                f"(Natural: {counts['natural']} | Non-Natural: {counts['non_natural']})  "
            ),
            (
                f"**Severity Triage:** Red: {counts['red']} | Orange: {counts['orange']} | "
                f"Yellow: {counts['yellow']} | Green: {counts['green']}  "
            ),
            (
                f"**Humanitarian Context:** {inform_release} | "
                f"GLIDE-Tracked Crises: {len(glide_ids_unique)} | "
                f"Reported Exposure: {exposure_total:,}  "
            ),
            f"**Feed Telemetry:** {ok_feeds}/{len(feeds)} OK"
            + (f" (Degraded/Cached: {', '.join(err_feeds)})" if err_feeds else ""),
            "",
            "## Priority Incidents",
        ]

        enriched_top: list[dict[str, Any]] = []
        xref_rows: list[str] = []

        if not top:
            md_lines.append("_No active hazards matching the current operational filter._")
        else:
            for idx, ev in enumerate(top, start=1):
                raw_glide = str(ev.get("glide_id") or "").strip().upper()
                valid_glide = raw_glide if is_valid_glide_id(raw_glide) else ""
                ocha_url = ocha_glide_url(valid_glide, reliefweb_url_by_glide.get(valid_glide, "")) if valid_glide else ""
                pop = max(0, int(ev.get("population_exposed") or 0))
                inform_entry = lookup_inform_country(ev.get("country"), dataset=inform_data)
                priority_score = compute_risk_weighted_priority(
                    ev.get("severity_score", 25),
                    inform_entry["risk"] if inform_entry else None,
                    pop,
                )

                ev_copy = dict(ev)
                ev_copy["ocha_glide_url"] = ocha_url
                ev_copy["inform"] = inform_entry
                ev_copy["risk_weighted_priority"] = priority_score
                enriched_top.append(ev_copy)

                metric = f" ({ev['magnitude_or_metric']})" if ev.get("magnitude_or_metric") else ""
                exposure_str = f" | Exposed: **{pop:,}**" if pop > 0 else ""
                inform_str = (
                    f" | INFORM: **{inform_entry['risk']:.1f}/10** ({inform_entry['class']}, "
                    f"HA {inform_entry['hazard']:.1f} / VU {inform_entry['vulnerability']:.1f} / CC {inform_entry['coping']:.1f})"
                    if inform_entry
                    else ""
                )
                glide_str = f" | GLIDE: [`{valid_glide}`]({ocha_url})" if valid_glide and ocha_url else ""

                md_lines.append(
                    f"{idx}. **[{ev['severity'].upper()}] {ev['title']}**{metric} — "
                    f"{ev['country']} ({ev['region']}) | Source: {ev['source_name']} "
                    f"[{ev['provenance']}]{exposure_str}{inform_str}{glide_str}"
                )

                if valid_glide or pop > 0 or inform_entry:
                    safe_title = str(ev["title"]).replace("|", "/").strip()
                    safe_country = str(ev["country"]).replace("|", "/").strip()
                    glide_cell = f"[`{valid_glide}`]({ocha_url})" if valid_glide and ocha_url else "—"
                    pop_cell = f"{pop:,}" if pop > 0 else "—"
                    inform_cell = f"{inform_entry['risk']:.1f} ({inform_entry['class']})" if inform_entry else "—"
                    xref_rows.append(
                        f"| {safe_title} | {safe_country} | {ev['severity'].upper()} | {pop_cell} | {glide_cell} | {inform_cell} | {priority_score:.1f} |"
                    )

        if xref_rows:
            md_lines.extend(
                [
                    "",
                    "## Humanitarian GLIDE & Exposure Cross-Reference",
                    "| Incident | Country | Severity | Exposed Pop. | GLIDE / OCHA Link | INFORM Risk | Priority |",
                    "| --- | --- | --- | ---: | --- | --- | ---: |",
                    *xref_rows,
                ]
            )

        share_lines = [
            f"AEGISGLOBE SITUATION BRIEF ({generated_at})",
            (
                f"Active: {counts['total']} | Red: {counts['red']} | Orange: {counts['orange']} | "
                f"GLIDE: {len(glide_ids_unique)} | Exposed: {exposure_total:,}"
            ),
        ]
        for ev in enriched_top[:5]:
            parts = [f"- [{ev['severity'].upper()}] {ev['title']} ({ev['country']}) [{ev['source_name']}]"]
            if ev.get("population_exposed", 0) > 0:
                parts.append(f"Exposed: {int(ev['population_exposed']):,}")
            if ev.get("inform"):
                parts.append(f"INFORM {ev['inform']['risk']:.1f}")
            if ev.get("glide_id") and is_valid_glide_id(ev["glide_id"]):
                parts.append(f"GLIDE {ev['glide_id']}")
            share_lines.append(" | ".join(parts))

        return {
            "markdown": "\n".join(md_lines),
            "share_text": "\n".join(share_lines),
            "json": {
                "generated_at": generated_at,
                "inform_release": inform_release,
                "total": counts["total"],
                "exposure_total": exposure_total,
                "glide_count": len(glide_ids_unique),
                "counts": counts,
                "top_hazards": enriched_top,
                "feeds": feeds,
            },
        }
