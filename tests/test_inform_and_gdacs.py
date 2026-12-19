"""TDD regression tests for EU DRMKC INFORM Risk Index, GDACS RSS+GeoJSON exposure/GLIDE merge, and OCHA brief reconciliation."""

from __future__ import annotations

from fastapi.testclient import TestClient

from server.app import create_app
from server.feeds import (
    merge_gdacs_events,
    parse_gdacs_geojson,
    parse_gdacs_rss,
    reconcile_glide_cross_references,
)
from server.inform import (
    classify_inform_score,
    compute_risk_weighted_priority,
    load_inform_dataset,
    lookup_inform_country,
    ocha_glide_url,
)
from server.models import HazardEvent
from server.store import HazardStore


def test_inform_classification_and_lookup_edge_cases() -> None:
    assert classify_inform_score(7.8) == "Very High"
    assert classify_inform_score(5.5) == "High"
    assert classify_inform_score(4.0) == "Medium"
    assert classify_inform_score(2.5) == "Low"
    assert classify_inform_score(1.2) == "Very Low"

    dataset = load_inform_dataset()
    assert dataset["workflow_id"] >= 515
    assert len(dataset["countries"]) >= 180

    # Exact country name, alias, multi-country GDACS string, and Global -> None
    som = lookup_inform_country("Somalia", dataset=dataset)
    assert som is not None
    assert som["iso3"] == "SOM"
    assert som["risk"] >= 6.5
    assert som["class"] == "Very High"
    assert len(som["num"]) == 3

    usa = lookup_inform_country("United States", dataset=dataset)
    assert usa is not None and usa["iso3"] == "USA"

    multi = lookup_inform_country("Angola, Democratic Republic of the Congo", dataset=dataset)
    assert multi is not None and multi["iso3"] in {"AGO", "COD"}

    assert lookup_inform_country("Global", dataset=dataset) is None
    assert lookup_inform_country("", dataset=dataset) is None

    # Risk-weighted priority ranks high-INFORM high-exposure event above low-INFORM identical severity
    jpn = lookup_inform_country("Japan", dataset=dataset)
    assert jpn is not None
    p_som = compute_risk_weighted_priority(70, som["risk"], 150_000)
    p_jpn = compute_risk_weighted_priority(70, jpn["risk"], 0)
    assert p_som > p_jpn

    # OCHA GLIDE URL validation
    assert ocha_glide_url("EQ-2026-000188-PAN") == "https://reliefweb.int/disasters?search=EQ-2026-000188-PAN"
    assert ocha_glide_url("-") == ""
    assert ocha_glide_url("N/A") == ""
    assert ocha_glide_url("EQ-2026-000188-PAN", "https://reliefweb.int/disaster/eq-2026-000188-pan") == (
        "https://reliefweb.int/disaster/eq-2026-000188-pan"
    )


def test_api_inform_endpoint_serves_dataset(tmp_path) -> None:
    app = create_app(db_path=str(tmp_path / "inform_api.sqlite"), enable_background_sync=False)
    with TestClient(app) as client:
        resp = client.get("/api/inform")
        assert resp.status_code == 200
        body = resp.json()
        assert "countries" in body
        assert "AFG" in body["countries"]
        assert body["countries"]["AFG"]["risk"] > 0


def test_gdacs_rss_extracts_population_glide_and_ignores_placeholders() -> None:
    xml_sample = """<?xml version="1.0" encoding="utf-8"?>
    <rss version="2.0" xmlns:gdacs="http://www.gdacs.org" xmlns:geo="http://www.w3.org/2003/01/geo/wgs84_pos#">
      <channel>
        <item>
          <title>Orange drought alert in Somalia</title>
          <description>Drought affecting exposed population in Somalia.</description>
          <link>https://www.gdacs.org/report.aspx?eventtype=DR&amp;eventid=1016412</link>
          <pubDate>Thu, 17 Dec 2026 06:00:00 GMT</pubDate>
          <geo:lat>5.15</geo:lat>
          <geo:long>46.19</geo:long>
          <gdacs:eventtype>DR</gdacs:eventtype>
          <gdacs:eventid>1016412</gdacs:eventid>
          <gdacs:alertlevel>Orange</gdacs:alertlevel>
          <gdacs:alertscore>2.1</gdacs:alertscore>
          <gdacs:country>Somalia</gdacs:country>
          <gdacs:glide>DR-2025-000172-SOM</gdacs:glide>
          <gdacs:population value="420000" unit="Pop">420 thousand</gdacs:population>
          <gdacs:vulnerability value="7.9" />
        </item>
        <item>
          <title>Green earthquake in Japan</title>
          <description>Minor tremor.</description>
          <link>https://www.gdacs.org/report.aspx?eventtype=EQ&amp;eventid=999999</link>
          <pubDate>Thu, 17 Dec 2026 05:00:00 GMT</pubDate>
          <geo:lat>35.6</geo:lat>
          <geo:long>139.7</geo:long>
          <gdacs:eventtype>EQ</gdacs:eventtype>
          <gdacs:eventid>999999</gdacs:eventid>
          <gdacs:alertlevel>Green</gdacs:alertlevel>
          <gdacs:country>Japan</gdacs:country>
          <gdacs:glide>-</gdacs:glide>
          <gdacs:population value="not-a-number">unknown</gdacs:population>
        </item>
      </channel>
    </rss>"""

    events = parse_gdacs_rss(xml_sample)
    assert len(events) == 2

    som = next(e for e in events if e.id == "gdacs-DR-1016412")
    assert som.population_exposed == 420_000
    assert som.glide_id == "DR-2025-000172-SOM"
    assert som.severity == "orange"
    assert som.siren_eligible is True

    jpn = next(e for e in events if e.id == "gdacs-EQ-999999")
    assert jpn.population_exposed == 0
    assert jpn.glide_id == ""


def test_merge_gdacs_and_reconcile_glide_across_ocha_brief() -> None:
    geojson = {
        "features": [
            {
                "geometry": {"type": "Point", "coordinates": [46.19, 5.15]},
                "properties": {
                    "eventtype": "DR",
                    "eventid": 1016412,
                    "alertlevel": "Orange",
                    "alertscore": 2.1,
                    "name": "Drought in Somalia",
                    "description": "Ongoing hydrological drought.",
                    "country": "Somalia",
                    "glide": "",
                    "fromdate": "2026-12-17T06:00:00Z",
                    "url": {"report": "https://www.gdacs.org/report.aspx?eventtype=DR&eventid=1016412"},
                },
            }
        ]
    }
    rss_xml = """<?xml version="1.0" encoding="utf-8"?>
    <rss version="2.0" xmlns:gdacs="http://www.gdacs.org" xmlns:geo="http://www.w3.org/2003/01/geo/wgs84_pos#">
      <channel>
        <item>
          <title>Drought in Somalia</title>
          <description>420,000 people exposed.</description>
          <link>https://www.gdacs.org/report.aspx?eventtype=DR&amp;eventid=1016412</link>
          <geo:lat>5.15</geo:lat><geo:long>46.19</geo:long>
          <gdacs:eventtype>DR</gdacs:eventtype><gdacs:eventid>1016412</gdacs:eventid>
          <gdacs:alertlevel>Orange</gdacs:alertlevel><gdacs:country>Somalia</gdacs:country>
          <gdacs:glide>DR-2025-000172-SOM</gdacs:glide>
          <gdacs:population value="420000" />
        </item>
      </channel>
    </rss>"""

    merged_gdacs = merge_gdacs_events(parse_gdacs_geojson(geojson), parse_gdacs_rss(rss_xml))
    assert len(merged_gdacs) == 1
    assert merged_gdacs[0].population_exposed == 420_000
    assert merged_gdacs[0].glide_id == "DR-2025-000172-SOM"

    reliefweb_ev = HazardEvent(
        id="rw-dr-som",
        domain="natural",
        category="Drought & Landslide",
        subcategory="drought_landslide",
        title="Somalia: Drought - Dec 2026",
        summary="UN OCHA cluster response active.",
        lat=5.15,
        lon=46.19,
        severity="red",
        severity_score=85,
        radius_km=120.0,
        magnitude_or_metric="DR-2025-000172-SOM",
        population_exposed=0,
        country="Somalia",
        region="Africa",
        source_name="ReliefWeb UN OCHA",
        source_type="official_hazard",
        source_url="https://reliefweb.int/disaster/dr-2025-000172-som",
        glide_id="DR-2025-000172-SOM",
        published_at="2026-12-17T08:00:00Z",
        updated_at="2026-12-17T08:00:00Z",
        feed_id="reliefweb",
    )

    reconciled = reconcile_glide_cross_references([merged_gdacs[0], reliefweb_ev])
    rw_after = next(e for e in reconciled if e.id == "rw-dr-som")
    assert rw_after.population_exposed == 420_000

    store = HazardStore(":memory:")
    try:
        store.upsert_events(reconciled)
        brief = store.build_situation_brief()
        md = brief["markdown"]
        assert "420,000" in md
        assert "DR-2025-000172-SOM" in md
        assert "https://reliefweb.int/disaster/dr-2025-000172-som" in md
        assert "INFORM" in md
        assert "## Humanitarian GLIDE & Exposure Cross-Reference" in md
        assert brief["json"]["exposure_total"] == 420_000
        assert brief["json"]["glide_count"] == 1
        assert brief["json"]["inform_release"]
    finally:
        store.close()
