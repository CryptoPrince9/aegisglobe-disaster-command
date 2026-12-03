"""CLI and async helper to sync live disaster feeds into a baseline JSON snapshot."""

from __future__ import annotations

import argparse
import asyncio
import json
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import httpx

from server.feeds import sync_all_feeds
from server.store import HazardStore


def _write_json(path: Path, payload: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")


async def run_snapshot(
    *,
    out_path: str | Path = "data/baseline_hazards.json",
    baseline_path: str | Path | None = None,
    mirror_path: str | Path | None = None,
    db_path: str = ":memory:",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Sync all feeds into HazardStore (seeded by optional baseline) and write JSON snapshot(s)."""
    store = HazardStore(db_path)
    try:
        if baseline_path and Path(baseline_path).exists():
            store.load_snapshot(baseline_path, mark_cached=True)

        await sync_all_feeds(client, store=store)
        hazards = store.query_events()
        feeds = store.get_feed_statuses()
        counts = store.get_counts(hazards)
        synced_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

        payload: dict[str, Any] = {
            "synced_at": synced_at,
            "count": len(hazards),
            "counts": counts,
            "hazards": hazards,
            "feeds": feeds,
        }

        primary = Path(out_path)
        _write_json(primary, payload)

        if baseline_path:
            baseline = Path(baseline_path)
            if baseline.resolve() != primary.resolve():
                _write_json(baseline, payload)

        if mirror_path:
            mirror = Path(mirror_path)
            if mirror.resolve() != primary.resolve():
                _write_json(mirror, payload)

        return payload
    finally:
        store.close()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Sync live AegisGlobe disaster feeds to JSON snapshot.")
    parser.add_argument(
        "--out",
        default="data/baseline_hazards.json",
        help="Output JSON snapshot path (default: data/baseline_hazards.json)",
    )
    parser.add_argument(
        "--baseline",
        default=None,
        help="Optional baseline JSON path used as fallback seed and updated after sync",
    )
    parser.add_argument(
        "--mirror",
        default=None,
        help="Optional secondary mirror JSON path (e.g., docs/hazards.json)",
    )
    parser.add_argument(
        "--db",
        default=":memory:",
        help="Optional SQLite DB path (default: in-memory)",
    )
    args = parser.parse_args(argv)

    payload = asyncio.run(
        run_snapshot(
            out_path=args.out,
            baseline_path=args.baseline,
            mirror_path=args.mirror,
            db_path=args.db,
        )
    )
    counts = payload["counts"]
    print(
        f"Synced {payload['count']} hazards "
        f"(natural={counts['natural']}, non_natural={counts['non_natural']}, "
        f"live={counts['live']}, cached={counts['cached']}) -> {args.out}"
    )
    for feed in payload["feeds"]:
        print(
            f"  [{feed['status']}] {feed['feed_id']:<18} "
            f"events={feed['event_count']:<4} cached={feed['cached_count']:<3} "
            f"{feed['latency_ms']:.0f}ms"
            + (f" err={feed['error']}" if feed["error"] else "")
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
