from __future__ import annotations

import json
from datetime import datetime, timedelta, timezone
from pathlib import Path

from fastapi.testclient import TestClient

from server.app import app, create_app
from server.models import FeedStatus, HazardEvent
from server.taxonomy import NATURAL_CATEGORIES, NON_NATURAL_CATEGORIES


def _iso_hours_ago(hours: float) -> str:
    return (datetime.now(timezone.utc) - timedelta(hours=hours)).strftime("%Y-%m-%dT%H:%M:%SZ")


def _write_fixture_baseline(path: Path) -> Path:
    now_iso = _iso_hours_ago(0.2)
    old_iso = _iso_hours_ago(96)
    hazards = [
        HazardEvent(
            id="eq-tokyo-near",
            domain="natural",
            category="Earthquake",
            subcategory="earthquake",
            title="M 6.1 Earthquake near Chiba / Tokyo Bay",
            summary="Moderate-to-strong shallow earthquake near Chiba.",
            lat=35.58,
            lon=140.45,
            severity="orange",
            severity_score=76,
            radius_km=85.0,
            magnitude_or_metric="M 6.1",
            population_exposed=420000,
            country="Japan",
            region="East Asia",
            source_name="USGS",
            source_type="official_hazard",
            source_url="https://earthquake.usgs.gov/earthquakes/eventpage/eq-tokyo-near",
            glide_id="EQ-2026-0001-JPN",
            published_at=now_iso,
            updated_at=now_iso,
            provenance="LIVE",
            feed_id="usgs",
        ).to_dict(),
        HazardEvent(
            id="eq-osaka-far",
            domain="natural",
            category="Earthquake",
            subcategory="earthquake",
            title="M 4.6 Earthquake near Osaka",
            summary="Light seismic tremor in Kansai region.",
            lat=34.69,
            lon=135.50,
            severity="yellow",
            severity_score=44,
            radius_km=35.0,
            magnitude_or_metric="M 4.6",
            population_exposed=15000,
            country="Japan",
            region="East Asia",
            source_name="USGS",
            source_type="official_hazard",
            source_url="https://earthquake.usgs.gov/earthquakes/eventpage/eq-osaka-far",
            glide_id="",
            published_at=old_iso,
            updated_at=old_iso,
            provenance="LIVE",
            feed_id="usgs",
        ).to_dict(),
        HazardEvent(
            id="cyber-tokyo-telecom",
            domain="non_natural",
            category="Cyber & Telecom Outage",
            subcategory="cyber_telecom",
            title="Major Submarine Cable & Telecom Outage near Tokyo",
            summary="Regional fiber disruption impacting mobile and enterprise routing.",
            lat=35.62,
            lon=140.40,
            severity="red",
            severity_score=91,
            radius_km=60.0,
            magnitude_or_metric="Tier-1 Outage",
            population_exposed=850000,
            country="Japan",
            region="East Asia",
            source_name="Cloudflare Status",
            source_type="cyber_advisory",
            source_url="https://www.cloudflarestatus.com/",
            glide_id="",
            published_at=now_iso,
            updated_at=now_iso,
            provenance="LIVE",
            feed_id="cloudflare_status",
        ).to_dict(),
        HazardEvent(
            id="ind-rotterdam-chem",
            domain="non_natural",
            category="Industrial & Chemical",
            subcategory="industrial_chemical",
            title="Refinery Chemical Tank Leak in Rotterdam",
            summary="Hazmat cordon established around industrial harbor terminal.",
            lat=51.90,
            lon=4.35,
            severity="orange",
            severity_score=71,
            radius_km=25.0,
            magnitude_or_metric="Hazmat Level 2",
            population_exposed=12000,
            country="Netherlands",
            region="Europe",
            source_name="BBC World",
            source_type="news_rss",
            source_url="https://www.bbc.com/news/world-europe-example",
            glide_id="",
            published_at=_iso_hours_ago(3),
            updated_at=_iso_hours_ago(3),
            provenance="LIVE",
            feed_id="bbc_world",
        ).to_dict(),
    ]
    feeds = [
        FeedStatus(
            feed_id="usgs",
            name="USGS Earthquakes",
            source_type="official_hazard",
            url="https://earthquake.usgs.gov/",
            status="OK",
            event_count=2,
            cached_count=0,
            latency_ms=112.4,
            last_sync=now_iso,
            last_success=now_iso,
        ).to_dict(),
        FeedStatus(
            feed_id="cloudflare_status",
            name="Cloudflare Status",
            source_type="cyber_advisory",
            url="https://www.cloudflarestatus.com/api/v2/summary.json",
            status="OK",
            event_count=1,
            cached_count=0,
            latency_ms=85.0,
            last_sync=now_iso,
            last_success=now_iso,
        ).to_dict(),
    ]
    payload = {
        "synced_at": now_iso,
        "count": len(hazards),
        "hazards": hazards,
        "feeds": feeds,
    }
    path.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    return path


def _build_test_client(tmp_path: Path, **kwargs) -> TestClient:
    baseline_path = _write_fixture_baseline(tmp_path / "baseline_hazards.json")
    test_app = create_app(
        db_path=tmp_path / "hazards_test.sqlite",
        baseline_path=baseline_path,
        web_dir=tmp_path / "missing_web",
        enable_background_sync=False,
        **kwargs,
    )
    return TestClient(test_app)


def test_health_and_root_fallback(tmp_path: Path) -> None:
    with _build_test_client(tmp_path) as client:
        resp = client.get("/api/health")
        assert resp.status_code == 200
        body = resp.json()
        assert body["status"] == "ok"
        assert body["count"] == 4
        assert isinstance(body["last_sync"], str) and len(body["last_sync"]) > 0

        root_resp = client.get("/")
        assert root_resp.status_code == 200


def test_hazards_filtering_and_haversine_distance(tmp_path: Path) -> None:
    with _build_test_client(tmp_path) as client:
        all_resp = client.get("/api/hazards")
        assert all_resp.status_code == 200
        all_data = all_resp.json()
        assert len(all_data["hazards"]) == 4
        assert all_data["counts"]["total"] == 4
        assert all_data["counts"]["natural"] == 2
        assert all_data["counts"]["non_natural"] == 2
        assert isinstance(all_data["synced_at"], str) and len(all_data["synced_at"]) > 0

        non_nat = client.get("/api/hazards?domain=non_natural").json()
        assert len(non_nat["hazards"]) == 2
        assert all(ev["domain"] == "non_natural" for ev in non_nat["hazards"])

        cat_filtered = client.get("/api/hazards?categories=earthquake,cyber_telecom").json()
        assert {ev["id"] for ev in cat_filtered["hazards"]} == {
            "eq-tokyo-near",
            "eq-osaka-far",
            "cyber-tokyo-telecom",
        }

        sev_filtered = client.get("/api/hazards?severity=red").json()
        assert [ev["id"] for ev in sev_filtered["hazards"]] == ["cyber-tokyo-telecom"]

        recent_filtered = client.get("/api/hazards?window_hours=24").json()
        assert "eq-osaka-far" not in {ev["id"] for ev in recent_filtered["hazards"]}

        query_filtered = client.get("/api/hazards?q=Rotterdam").json()
        assert [ev["id"] for ev in query_filtered["hazards"]] == ["ind-rotterdam-chem"]

        geo_filtered = client.get("/api/hazards?lat=35.6&lon=140.5&radius_km=50").json()
        geo_ids = {ev["id"] for ev in geo_filtered["hazards"]}
        assert geo_ids == {"eq-tokyo-near", "cyber-tokyo-telecom"}
        for ev in geo_filtered["hazards"]:
            assert "distance_km" in ev
            assert isinstance(ev["distance_km"], (int, float))
            assert 0.0 <= ev["distance_km"] <= 50.0


def test_sync_feeds_status_checklists_and_baseline_endpoint(tmp_path: Path) -> None:
    now_iso = _iso_hours_ago(0.05)

    async def fake_sync(*, store):
        live_event = HazardEvent(
            id="gdacs-fl-999",
            domain="natural",
            category="Flood",
            subcategory="flood",
            title="Severe Riverine Flood in Bangkok",
            summary="Chao Phraya basin flood alert.",
            lat=13.75,
            lon=100.50,
            severity="red",
            severity_score=90,
            radius_km=80.0,
            magnitude_or_metric="GDACS RED",
            population_exposed=300000,
            country="Thailand",
            region="Southeast Asia",
            source_name="GDACS",
            source_type="official_hazard",
            source_url="https://www.gdacs.org/",
            glide_id="FL-2026-0099-THA",
            published_at=now_iso,
            updated_at=now_iso,
            provenance="LIVE",
            feed_id="gdacs",
        )
        status = FeedStatus(
            feed_id="gdacs",
            name="GDACS Multi-Hazard",
            source_type="official_hazard",
            url="https://www.gdacs.org/",
            status="OK",
            event_count=1,
            cached_count=0,
            latency_ms=42.5,
            last_sync=now_iso,
            last_success=now_iso,
        )
        store.upsert_events([live_event], [status])
        return [live_event], [status]

    with _build_test_client(tmp_path, sync_fn=fake_sync) as client:
        # Before sync, feeds/status falls back to baseline telemetry
        pre_feeds = client.get("/api/feeds/status")
        assert pre_feeds.status_code == 200
        assert len(pre_feeds.json()["feeds"]) == 2

        sync_resp = client.post("/api/sync")
        assert sync_resp.status_code == 200
        sync_body = sync_resp.json()
        assert sync_body["status"] == "ok"
        assert sync_body["fetched"] == 1
        assert sync_body["count"] >= 1
        assert any(f["feed_id"] == "gdacs" and f["status"] == "OK" for f in sync_body["feeds"])

        feeds_resp = client.get("/api/feeds/status")
        assert feeds_resp.status_code == 200
        assert any(f["feed_id"] == "gdacs" for f in feeds_resp.json()["feeds"])

        checklists_resp = client.get("/api/checklists")
        assert checklists_resp.status_code == 200
        checklists = checklists_resp.json()["checklists"]
        expected_cats = set(NATURAL_CATEGORIES) | set(NON_NATURAL_CATEGORIES)
        assert expected_cats.issubset(set(checklists.keys()))

        baseline_resp = client.get("/baseline_hazards.json")
        assert baseline_resp.status_code == 200
        baseline_json = baseline_resp.json()
        assert baseline_json["count"] == 4
        assert len(baseline_json["hazards"]) == 4


def test_brief_endpoint_markdown_share_text_and_json(tmp_path: Path) -> None:
    with _build_test_client(tmp_path) as client:
        resp = client.post("/api/brief")
        assert resp.status_code == 200
        data = resp.json()
        assert "# AegisGlobe Executive Situation Brief" in data["markdown"]
        assert "AEGISGLOBE SITUATION BRIEF" in data["share_text"]
        assert data["json"]["total"] == 4
        assert len(data["json"]["top_hazards"]) == 4

        filtered_resp = client.post(
            "/api/brief",
            json={"domain": "non_natural", "title": "Infrastructure Brief"},
        )
        assert filtered_resp.status_code == 200
        filtered_data = filtered_resp.json()
        assert "# Infrastructure Brief" in filtered_data["markdown"]
        assert filtered_data["json"]["total"] == 2
        assert all(ev["domain"] == "non_natural" for ev in filtered_data["json"]["top_hazards"])


def test_web_static_serving_and_background_loop(tmp_path: Path) -> None:
    web_dir = tmp_path / "web"
    web_dir.mkdir()
    (web_dir / "index.html").write_text("<html><body>AegisGlobe Ready</body></html>", encoding="utf-8")
    baseline_path = _write_fixture_baseline(tmp_path / "baseline_hazards.json")

    sync_calls = 0

    async def counting_sync(*, store):
        nonlocal sync_calls
        sync_calls += 1
        return [], []

    test_app = create_app(
        db_path=tmp_path / "bg.sqlite",
        baseline_path=baseline_path,
        web_dir=web_dir,
        enable_background_sync=True,
        sync_interval_seconds=300,
        sync_fn=counting_sync,
    )
    with TestClient(test_app) as client:
        index_resp = client.get("/")
        assert index_resp.status_code == 200
        assert "AegisGlobe Ready" in index_resp.text

        health = client.get("/api/health")
        assert health.status_code == 200
        assert sync_calls >= 1


def test_module_level_app_smoke(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setattr(app.state, "db_path", tmp_path / "smoke.sqlite")
    monkeypatch.setattr(app.state, "store", None)
    with TestClient(app) as client:
        resp = client.get("/api/health")
        assert resp.status_code == 200
        body = resp.json()
        assert body["status"] == "ok"
        assert body["count"] > 0
