from __future__ import annotations

import json
from datetime import datetime, timezone

import httpx
import pytest

from server.feeds import (
    parse_cyber_feeds,
    parse_eonet_json,
    parse_gdacs_geojson,
    parse_meteoalarm_rss,
    parse_news_rss,
    parse_noaa_nhc_json,
    parse_noaa_nws_geojson,
    parse_noaa_swpc_json,
    parse_noaa_tsunami_atom,
    parse_reliefweb_rss,
    parse_usgs_geojson,
    parse_volcano_rss,
    sync_all_feeds,
)
from server.models import FeedStatus, HazardEvent
from server.store import HazardStore
from server.sync_snapshot import run_snapshot
from server.taxonomy import NATURAL_CATEGORIES, NON_NATURAL_CATEGORIES

ALL_SUBCATEGORIES = set(NATURAL_CATEGORIES) | set(NON_NATURAL_CATEGORIES)
CANONICAL_FIELDS = {
    "id",
    "domain",
    "category",
    "subcategory",
    "title",
    "summary",
    "lat",
    "lon",
    "severity",
    "severity_score",
    "radius_km",
    "magnitude_or_metric",
    "population_exposed",
    "country",
    "region",
    "source_name",
    "source_type",
    "source_url",
    "glide_id",
    "published_at",
    "updated_at",
    "provenance",
    "siren_eligible",
}


def _assert_canonical_event(event: HazardEvent) -> None:
    data = event.to_dict()
    assert CANONICAL_FIELDS <= set(data.keys())
    assert event.domain in {"natural", "non_natural"}
    assert event.subcategory in ALL_SUBCATEGORIES
    assert event.severity in {"red", "orange", "yellow", "green"}
    assert 0 <= event.severity_score <= 100
    assert -90.0 <= event.lat <= 90.0
    assert -180.0 <= event.lon <= 180.0
    assert event.provenance in {"LIVE", "CACHED"}
    assert isinstance(event.siren_eligible, bool)


def test_normalizers_map_natural_and_non_natural_with_schema():
    eq = parse_usgs_geojson(
        {
            "features": [
                {
                    "id": "us1",
                    "geometry": {"coordinates": [140.5, 35.6, 10]},
                    "properties": {
                        "mag": 6.3,
                        "place": "Near East Coast of Honshu, Japan",
                        "time": 1796310000000,
                        "updated": 1796310600000,
                        "url": "https://usgs.gov/1",
                        "tsunami": 1,
                    },
                },
                {
                    "id": "us2",
                    "geometry": {"coordinates": [-118.2, 34.0, 5]},
                    "properties": {
                        "mag": 2.7,
                        "place": "4 km NW of Los Angeles, CA",
                        "time": 1796310000000,
                        "url": "https://usgs.gov/2",
                        "tsunami": 0,
                    },
                },
            ]
        }
    )
    assert len(eq) == 2
    _assert_canonical_event(eq[0])
    assert eq[0].domain == "natural"
    assert eq[0].subcategory == "earthquake"
    assert eq[0].siren_eligible is True
    assert eq[1].severity == "green"
    assert eq[1].siren_eligible is False

    eonet = parse_eonet_json(
        {
            "events": [
                {
                    "id": "EON1",
                    "title": "Port Tank Farm Blaze",
                    "categories": [{"id": "manmade"}],
                    "geometry": [{"date": "2026-12-03T10:00:00Z", "coordinates": [4.47, 51.92]}],
                    "sources": [{"url": "https://eonet.gsfc.nasa.gov"}],
                },
                {
                    "id": "EON2",
                    "title": "Mountain Ridge Wildfire",
                    "categories": [{"id": "wildfires"}],
                    "geometry": [{"date": "2026-12-03T09:00:00Z", "coordinates": [-120.5, 39.2]}],
                    "link": "https://eonet.gsfc.nasa.gov/api/v3/events/EON2",
                },
            ]
        }
    )
    assert len(eonet) == 2
    _assert_canonical_event(eonet[0])
    _assert_canonical_event(eonet[1])
    assert eonet[0].domain == "non_natural"
    assert eonet[0].siren_eligible is True
    assert eonet[1].domain == "natural"
    assert eonet[1].subcategory == "wildfire"


def test_gdacs_noaa_volcano_meteoalarm_reliefweb_parsers():
    gdacs = parse_gdacs_geojson(
        {
            "features": [
                {
                    "geometry": {"type": "Point", "coordinates": [121.6, 23.9]},
                    "properties": {
                        "eventtype": "TC",
                        "eventid": 1001,
                        "episodeid": 2,
                        "name": "Typhoon Koinu",
                        "htmldescription": "Red Tropical Cyclone in Taiwan",
                        "alertlevel": "Red",
                        "alertscore": 3,
                        "glide": "TC-2026-000100-TWN",
                        "country": "Taiwan",
                        "fromdate": "2026-12-03T06:00:00",
                        "datemodified": "2026-12-03T12:00:00",
                        "url": {"report": "https://www.gdacs.org/report.aspx?eventid=1001"},
                        "severitydata": {"severitytext": "Max wind 185 km/h", "severity": 185},
                    },
                },
                {
                    "geometry": {"type": "Point", "coordinates": [3.3, 6.5]},
                    "properties": {
                        "eventtype": "WF",
                        "eventid": 1002,
                        "name": "Forest fires in Nigeria",
                        "alertlevel": "Green",
                        "country": "Nigeria",
                        "fromdate": "2026-12-01T00:00:00",
                        "url": {"report": "https://www.gdacs.org/report.aspx?eventid=1002"},
                    },
                },
            ]
        }
    )
    assert len(gdacs) == 2
    _assert_canonical_event(gdacs[0])
    assert gdacs[0].subcategory == "cyclone"
    assert gdacs[0].severity == "red"
    assert gdacs[0].glide_id == "TC-2026-000100-TWN"
    assert gdacs[0].siren_eligible is True
    assert gdacs[1].subcategory == "wildfire"
    assert gdacs[1].siren_eligible is False

    nws = parse_noaa_nws_geojson(
        {
            "features": [
                {
                    "id": "nws-tornado-1",
                    "geometry": {
                        "type": "Polygon",
                        "coordinates": [[[-97.6, 35.4], [-97.4, 35.4], [-97.4, 35.6], [-97.6, 35.6], [-97.6, 35.4]]],
                    },
                    "properties": {
                        "event": "Tornado Warning",
                        "severity": "Extreme",
                        "areaDesc": "Oklahoma County, OK",
                        "sent": "2026-12-03T14:00:00Z",
                        "headline": "Tornado Warning issued for Oklahoma City",
                        "description": "Radar indicated tornado moving NE.",
                        "@id": "https://api.weather.gov/alerts/nws-tornado-1",
                    },
                },
                {
                    "id": "nws-flood-2",
                    "geometry": None,
                    "properties": {
                        "event": "Flash Flood Warning",
                        "severity": "Severe",
                        "areaDesc": "Houston; Harris County, TX",
                        "sent": "2026-12-03T14:15:00Z",
                        "headline": "Flash Flood Warning for Houston",
                        "description": "Life-threatening flash flooding.",
                    },
                },
                {
                    "id": "nws-marine-skip",
                    "geometry": None,
                    "properties": {
                        "event": "Small Craft Advisory",
                        "severity": "Minor",
                        "areaDesc": "Outer Coastal Waters",
                        "sent": "2026-12-03T14:15:00Z",
                    },
                },
            ]
        }
    )
    assert len(nws) == 2
    assert nws[0].subcategory == "tornado_storm"
    assert nws[0].severity == "red"
    assert abs(nws[0].lat - 35.5) < 0.05 and abs(nws[0].lon - (-97.5)) < 0.05
    assert nws[1].subcategory == "flood"
    assert nws[1].severity == "orange"
    assert nws[1].country == "United States"

    nhc = parse_noaa_nhc_json(
        {
            "activeStorms": [
                {
                    "id": "AL052026",
                    "name": "Hurricane Helene",
                    "classification": "HU",
                    "intensity": "110",
                    "pressure": "955",
                    "latitudeNumeric": 27.5,
                    "longitudeNumeric": -83.2,
                    "lastUpdate": "2026-12-03T12:00:00Z",
                    "publicAdvisory": {"url": "https://www.nhc.noaa.gov/text/AL052026.shtml"},
                }
            ]
        }
    )
    assert len(nhc) == 1
    assert nhc[0].subcategory == "cyclone"
    assert nhc[0].severity == "red"
    assert nhc[0].siren_eligible is True

    tsunami_xml = """<?xml version="1.0" encoding="UTF-8"?>
    <feed xmlns="http://www.w3.org/2005/Atom" xmlns:geo="http://www.w3.org/2003/01/geo/wgs84_pos#">
      <entry>
        <id>urn:uuid:ts1</id>
        <title>100 miles S of Kodiak, Alaska</title>
        <updated>2026-12-03T11:03:09Z</updated>
        <geo:lat>56.2</geo:lat>
        <geo:long>-152.4</geo:long>
        <summary>Category: Warning. Preliminary Magnitude: 8.1(Mwp). Major tsunami warning issued.</summary>
      </entry>
      <entry>
        <id>urn:uuid:ts2</id>
        <title>35 miles SE of Amchitka, Alaska</title>
        <updated>2026-12-03T11:03:09Z</updated>
        <geo:lat>51.115</geo:lat>
        <geo:long>179.591</geo:long>
        <summary>Category: Information. An earthquake has occurred; a tsunami is not expected. Definition: An information statement indicates that a tsunami warning, advisory, or watch has been issued elsewhere.</summary>
      </entry>
    </feed>"""
    tsunami = parse_noaa_tsunami_atom(tsunami_xml)
    assert len(tsunami) == 2
    assert tsunami[0].subcategory == "tsunami"
    assert tsunami[0].severity == "red"
    assert tsunami[0].siren_eligible is True
    assert tsunami[1].severity == "green"
    assert tsunami[1].siren_eligible is False

    swpc = parse_noaa_swpc_json(
        [
            {
                "product_id": "ALTK07",
                "issue_datetime": "2026-12-03 15:00:00.000",
                "message": "ALERT: Geomagnetic K-index of 7 (G3 Strong Storm)\n",
            }
        ]
    )
    assert len(swpc) == 1
    assert swpc[0].subcategory == "space_weather"
    assert swpc[0].severity == "orange"
    assert abs(swpc[0].lat - 40.015) < 0.05

    gvp_xml = """<?xml version="1.0" encoding="UTF-8"?>
    <rss version="2.0" xmlns:georss="http://www.georss.org/georss">
      <channel>
        <item>
          <title>Etna (Italy) - New Eruptive Activity</title>
          <description>&lt;p&gt;Aviation Color Code Red ash plume observed.&lt;/p&gt;</description>
          <link>https://volcano.si.edu/volcano.cfm?vn=211060</link>
          <guid>https://volcano.si.edu/#211060</guid>
          <pubDate>Wed, 03 Dec 2026 10:00:00 +0000</pubDate>
          <georss:point>37.748 14.999</georss:point>
        </item>
      </channel>
    </rss>"""
    volcanoes = parse_volcano_rss(gvp_xml)
    assert len(volcanoes) == 1
    assert volcanoes[0].subcategory == "volcano"
    assert volcanoes[0].severity == "red"
    assert "<p>" not in volcanoes[0].summary

    meteo_atom = """<?xml version="1.0" encoding="UTF-8"?>
    <feed xmlns="http://www.w3.org/2005/Atom" xmlns:cap="urn:oasis:names:tc:emergency:cap:1.2">
      <entry>
        <id>ma-de-1</id>
        <title>Red Severe Thunderstorm Warning issued for Germany - Hamburg</title>
        <updated>2026-12-03T12:00:00Z</updated>
        <cap:event>Thunderstorm</cap:event>
        <cap:severity>Extreme</cap:severity>
        <cap:areaDesc>Hamburg</cap:areaDesc>
        <link title="Germany" rel="related" href="https://meteoalarm.org?region=DE" />
      </entry>
    </feed>"""
    meteo = parse_meteoalarm_rss(meteo_atom)
    assert len(meteo) == 1
    assert meteo[0].subcategory == "tornado_storm"
    assert meteo[0].severity == "red"
    assert meteo[0].country == "Germany"

    rw_xml = """<?xml version="1.0" encoding="utf-8"?>
    <rss version="2.0">
      <channel>
        <item>
          <title>Iraq: Flash Floods - Dec 2026</title>
          <link>https://reliefweb.int/disaster/ff-2026-000206-irq</link>
          <guid>https://reliefweb.int/disaster/ff-2026-000206-irq</guid>
          <pubDate>Thu, 03 Dec 2026 08:00:00 +0000</pubDate>
          <description>&lt;div class="tag country"&gt;Affected country: Iraq&lt;/div&gt;&lt;div class="tag glide"&gt;Glide: FF-2026-000206-IRQ&lt;/div&gt;&lt;p&gt;Heavy rainfall flooded Baghdad and Erbil.&lt;/p&gt;</description>
        </item>
        <item>
          <title>Indonesia: Earthquake - Aug 2026</title>
          <link>https://reliefweb.int/disaster/eq-2026-000150-idn</link>
          <guid>https://reliefweb.int/disaster/eq-2026-000150-idn</guid>
          <pubDate>Sat, 15 Aug 2026 05:00:00 +0000</pubDate>
          <description>&lt;div class="tag country"&gt;Affected country: Indonesia&lt;/div&gt;&lt;div class="tag glide"&gt;Glide: EQ-2026-000150-IDN&lt;/div&gt;&lt;p&gt;A magnitude 7.7 earthquake struck offshore; tsunami warning was lifted.&lt;/p&gt;</description>
        </item>
        <item>
          <title>Minister Anand announces new funding to strengthen Ukraine's security</title>
          <link>https://reliefweb.int/report/ukraine/funding-1</link>
          <guid>https://reliefweb.int/report/ukraine/funding-1</guid>
          <pubDate>Thu, 03 Dec 2026 10:00:00 +0000</pubDate>
          <description>&lt;div class="tag country"&gt;Countries: Ukraine, Canada&lt;/div&gt;&lt;p&gt;News release: funding to strengthen capacity against chemical threats.&lt;/p&gt;</description>
        </item>
        <item>
          <title>Nepal: Flash Floods - Aug 2026</title>
          <link>https://reliefweb.int/disaster/ff-2026-000162-npl</link>
          <guid>https://reliefweb.int/disaster/ff-2026-000162-npl</guid>
          <pubDate>Wed, 26 Aug 2026 09:00:00 +0000</pubDate>
          <description>&lt;div class="tag country"&gt;Affected countries: China, Nepal&lt;/div&gt;&lt;div class="tag glide"&gt;Glide: FF-2026-000162-NPL&lt;/div&gt;&lt;p&gt;Flash flood surge from China side hit Rasuwa district.&lt;/p&gt;</description>
        </item>
        <item>
          <title>World: How Can Open Mapping Drive Better Climate-Health Work</title>
          <link>https://reliefweb.int/report/world/open-mapping</link>
          <guid>https://reliefweb.int/report/world/open-mapping</guid>
          <pubDate>Thu, 03 Dec 2026 10:00:00 +0000</pubDate>
          <description>&lt;div class="tag country"&gt;Country: United Kingdom&lt;/div&gt;&lt;p&gt;Conference article discussing flood resilience mapping.&lt;/p&gt;</description>
        </item>
      </channel>
    </rss>"""
    rw = parse_reliefweb_rss(rw_xml)
    assert len(rw) == 3
    assert rw[0].domain == "natural"
    assert rw[0].subcategory == "flood"
    assert rw[0].glide_id == "FF-2026-000206-IRQ"
    assert rw[0].siren_eligible is False
    assert rw[1].subcategory == "earthquake"
    assert rw[1].glide_id == "EQ-2026-000150-IDN"
    assert rw[2].country == "Nepal"
    assert rw[2].subcategory == "flood"


def test_meteoalarm_word_boundary_severity_and_fog_filter():
    # "Średzki" contains substring "red" -> must NOT upgrade a Moderate/Yellow alert to red.
    meteo_pl = """<?xml version="1.0" encoding="UTF-8"?>
    <feed xmlns="http://www.w3.org/2005/Atom" xmlns:cap="urn:oasis:names:tc:emergency:cap:1.2">
      <entry>
        <id>ma-pl-1</id>
        <title>Yellow Snow-ice Warning issued for Poland - Wielkopolskie Province Średzki</title>
        <updated>2026-12-03T12:00:00Z</updated>
        <cap:event>Snow-ice</cap:event>
        <cap:severity>Moderate</cap:severity>
        <cap:areaDesc>Wielkopolskie Province Średzki</cap:areaDesc>
        <link title="Poland" rel="related" href="https://meteoalarm.org?region=PL" />
      </entry>
      <entry>
        <id>ma-pl-2</id>
        <title>Yellow Fog Warning issued for Poland - Wielkopolskie Province Średzki</title>
        <updated>2026-12-03T12:00:00Z</updated>
        <cap:event>Fog</cap:event>
        <cap:severity>Moderate</cap:severity>
        <cap:areaDesc>Wielkopolskie Province Średzki</cap:areaDesc>
        <link title="Poland" rel="related" href="https://meteoalarm.org?region=PL" />
      </entry>
    </feed>"""
    meteo = parse_meteoalarm_rss(meteo_pl)
    assert len(meteo) == 1
    assert meteo[0].subcategory == "blizzard"
    assert meteo[0].severity == "yellow"
    assert meteo[0].siren_eligible is False


def test_cyber_and_news_rss_dedup_and_never_siren():
    cyber = parse_cyber_feeds(
        cloudflare_data={
            "incidents": [
                {
                    "id": "cf-inc-1",
                    "name": "Major Routing Outage in Frankfurt",
                    "status": "investigating",
                    "impact": "major",
                    "created_at": "2026-12-03T14:00:00Z",
                    "updated_at": "2026-12-03T15:00:00Z",
                    "resolved_at": None,
                    "shortlink": "https://www.cloudflarestatus.com/incidents/cf-inc-1",
                }
            ]
        },
        cisa_kev_data={
            "vulnerabilities": [
                {
                    "cveID": "CVE-2026-9999",
                    "vendorProject": "Cisco",
                    "product": "IOS XE",
                    "vulnerabilityName": "Cisco IOS XE Active Exploitation",
                    "dateAdded": "2026-12-02",
                    "shortDescription": "Actively exploited RCE vulnerability.",
                    "knownRansomwareCampaignUse": "Known",
                }
            ]
        },
    )
    assert len(cyber) == 2
    for ev in cyber:
        _assert_canonical_event(ev)
        assert ev.domain == "non_natural"
        assert ev.subcategory == "cyber_telecom"
        assert ev.source_type == "cyber_advisory"
        assert ev.siren_eligible is False
    assert cyber[0].country == "Germany"

    rss_bbc = """<?xml version="1.0" encoding="UTF-8"?>
    <rss version="2.0"><channel>
      <item>
        <title>Port blackout hits Rotterdam terminal after substation fire</title>
        <description>Widespread power grid outage disrupts operations in Rotterdam.</description>
        <link>https://bbc.co.uk/news/1</link>
        <pubDate>Thu, 03 Dec 2026 12:00:00 +0000</pubDate>
      </item>
      <item>
        <title>UN discusses nuclear energy treaty in Geneva</title>
        <description>Diplomatic summit negotiations continue.</description>
        <link>https://bbc.co.uk/news/2</link>
        <pubDate>Thu, 03 Dec 2026 12:00:00 +0000</pubDate>
      </item>
    </channel></rss>"""
    rss_sky = """<?xml version="1.0" encoding="UTF-8"?>
    <rss version="2.0"><channel>
      <item>
        <title>Port blackout hits Rotterdam terminal after substation fire</title>
        <description>Same blackout story reported by another outlet.</description>
        <link>https://news.sky.com/story/1</link>
        <pubDate>Thu, 03 Dec 2026 12:30:00 +0000</pubDate>
      </item>
    </channel></rss>"""
    seen_hashes: set[str] = set()
    ev_bbc = parse_news_rss(rss_bbc, source_name="BBC World", seen_hashes=seen_hashes)
    ev_sky = parse_news_rss(rss_sky, source_name="Sky News", seen_hashes=seen_hashes)
    assert len(ev_bbc) == 1
    assert len(ev_sky) == 0  # SHA-256 deduplicated across outlets
    assert ev_bbc[0].domain == "non_natural"
    assert ev_bbc[0].subcategory == "power_grid"
    assert ev_bbc[0].country == "Netherlands"
    assert ev_bbc[0].source_type == "news_rss"
    assert ev_bbc[0].siren_eligible is False


@pytest.mark.anyio
async def test_partial_feed_failure_preserves_cached_events(tmp_path):
    store = HazardStore(str(tmp_path / "test.sqlite"))
    cached_gdacs = HazardEvent(
        id="gdacs-EQ-1580774",
        domain="natural",
        category="Earthquake",
        subcategory="earthquake",
        title="Earthquake in Tonga Islands Region",
        summary="Cached GDACS earthquake event",
        lat=-17.2074,
        lon=-171.0645,
        severity="orange",
        severity_score=70,
        radius_km=120.0,
        magnitude_or_metric="M 6.1",
        population_exposed=25000,
        country="Tonga",
        region="Oceania",
        source_name="GDACS",
        source_type="official_hazard",
        source_url="https://www.gdacs.org/report.aspx?eventid=1580774",
        glide_id="EQ-2026-000001-TON",
        published_at="2026-12-03T11:00:00Z",
        updated_at="2026-12-03T11:00:00Z",
        provenance="LIVE",
        siren_eligible=True,
        feed_id="gdacs",
    )
    store.upsert_events([cached_gdacs])

    def handler(request: httpx.Request) -> httpx.Response:
        url = str(request.url)
        if "earthquake.usgs.gov" in url:
            return httpx.Response(
                200,
                json={
                    "features": [
                        {
                            "id": "us-live-1",
                            "geometry": {"coordinates": [140.5, 35.6, 10]},
                            "properties": {
                                "mag": 6.4,
                                "place": "Near East Coast of Honshu, Japan",
                                "time": 1796310000000,
                                "url": "https://usgs.gov/us-live-1",
                                "tsunami": 1,
                            },
                        }
                    ]
                },
            )
        if "gdacs.org" in url:
            return httpx.Response(500, text="Internal Server Error")
        if "volcano.si.edu" in url:
            return httpx.Response(200, text="<rss><unclosed>")  # malformed XML
        return httpx.Response(503, text="Simulated Unavailable")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        events, statuses = await sync_all_feeds(client)

    store.upsert_events(events, statuses)
    persisted = store.query_events()
    by_id = {ev["id"]: ev for ev in persisted}

    assert "gdacs-EQ-1580774" in by_id
    assert by_id["gdacs-EQ-1580774"]["provenance"] == "CACHED"
    assert "usgs-us-live-1" in by_id
    assert by_id["usgs-us-live-1"]["provenance"] == "LIVE"

    status_map = {st["feed_id"]: st for st in store.get_feed_statuses()}
    assert status_map["gdacs"]["status"] == "ERROR"
    assert status_map["gdacs"]["cached_count"] == 1
    assert "500" in status_map["gdacs"]["error"]
    assert status_map["volcano_gvp"]["status"] == "ERROR"
    assert status_map["usgs"]["status"] == "OK"


def test_store_filtering_haversine_and_situation_brief(tmp_path):
    store = HazardStore(str(tmp_path / "filter.sqlite"))
    now_iso = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    ev_tokyo = HazardEvent(
        id="usgs-tk-1",
        domain="natural",
        category="Earthquake",
        subcategory="earthquake",
        title="M 6.5 Earthquake near Tokyo",
        summary="Strong shaking felt across Kanto plain.",
        lat=35.6762,
        lon=139.6503,
        severity="red",
        severity_score=88,
        radius_km=150.0,
        magnitude_or_metric="M 6.5",
        population_exposed=500000,
        country="Japan",
        region="Asia",
        source_name="USGS",
        source_type="official_hazard",
        source_url="https://usgs.gov/tk1",
        glide_id="",
        published_at=now_iso,
        updated_at=now_iso,
        provenance="LIVE",
        siren_eligible=True,
        feed_id="usgs",
    )
    ev_rotterdam = HazardEvent(
        id="news-rd-1",
        domain="non_natural",
        category="Power Grid Failure",
        subcategory="power_grid",
        title="Port blackout in Rotterdam",
        summary="Substation failure offline.",
        lat=51.9244,
        lon=4.4777,
        severity="orange",
        severity_score=68,
        radius_km=40.0,
        magnitude_or_metric="Substation outage",
        population_exposed=100000,
        country="Netherlands",
        region="Europe",
        source_name="BBC World",
        source_type="news_rss",
        source_url="https://bbc.co.uk/rd1",
        glide_id="",
        published_at=now_iso,
        updated_at=now_iso,
        provenance="LIVE",
        siren_eligible=False,
        feed_id="bbc_world",
    )
    store.upsert_events([ev_tokyo, ev_rotterdam])

    non_nat = store.query_events(domain="non_natural")
    assert len(non_nat) == 1 and non_nat[0]["id"] == "news-rd-1"

    near_tokyo = store.query_events(lat=35.68, lon=139.65, radius_km=25.0)
    assert len(near_tokyo) == 1 and near_tokyo[0]["id"] == "usgs-tk-1"
    assert near_tokyo[0]["distance_km"] < 5.0

    brief = store.build_situation_brief()
    assert "AegisGlobe" in brief["markdown"]
    assert "M 6.5 Earthquake near Tokyo" in brief["markdown"]
    assert "Port blackout in Rotterdam" in brief["share_text"]
    assert brief["json"]["total"] == 2


@pytest.mark.anyio
async def test_sync_snapshot_writes_utf8_json_with_required_keys(tmp_path):
    baseline_path = tmp_path / "data" / "baseline_hazards.json"
    out_path = tmp_path / "docs" / "hazards.json"
    mirror_path = tmp_path / "mirror" / "hazards.json"

    baseline_path.parent.mkdir(parents=True, exist_ok=True)
    baseline_path.write_text(
        json.dumps(
            {
                "synced_at": "2026-12-03T10:00:00Z",
                "count": 1,
                "hazards": [
                    HazardEvent(
                        id="gdacs-cached-seed",
                        domain="natural",
                        category="Flood",
                        subcategory="flood",
                        title="Cached Flood Baseline",
                        summary="Baseline seeded event",
                        lat=30.04,
                        lon=31.23,
                        severity="orange",
                        severity_score=65,
                        radius_km=50.0,
                        magnitude_or_metric="Alert Orange",
                        population_exposed=10000,
                        country="Egypt",
                        region="Africa",
                        source_name="GDACS",
                        source_type="official_hazard",
                        source_url="https://gdacs.org/1",
                        glide_id="",
                        published_at="2026-12-03T10:00:00Z",
                        updated_at="2026-12-03T10:00:00Z",
                        provenance="LIVE",
                        siren_eligible=True,
                        feed_id="gdacs",
                    ).to_dict()
                ],
                "feeds": [],
            }
        ),
        encoding="utf-8",
    )

    def handler(request: httpx.Request) -> httpx.Response:
        if "earthquake.usgs.gov" in str(request.url):
            return httpx.Response(
                200,
                json={
                    "features": [
                        {
                            "id": "us-snap-1",
                            "geometry": {"coordinates": [139.65, 35.67, 12]},
                            "properties": {
                                "mag": 5.8,
                                "place": "Tokyo, Japan",
                                "time": 1796310000000,
                                "url": "https://usgs.gov/snap1",
                            },
                        }
                    ]
                },
            )
        return httpx.Response(500, text="Down")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        payload = await run_snapshot(
            out_path=out_path,
            baseline_path=baseline_path,
            mirror_path=mirror_path,
            client=client,
        )

    assert out_path.exists()
    assert mirror_path.exists()
    loaded = json.loads(out_path.read_text(encoding="utf-8"))
    assert {"synced_at", "count", "hazards", "feeds"} <= set(loaded.keys())
    assert loaded["count"] == len(loaded["hazards"]) == payload["count"]
    ids = {h["id"]: h for h in loaded["hazards"]}
    assert "usgs-us-snap-1" in ids and ids["usgs-us-snap-1"]["provenance"] == "LIVE"
    assert "gdacs-cached-seed" in ids and ids["gdacs-cached-seed"]["provenance"] == "CACHED"


@pytest.mark.anyio
async def test_meteoalarm_total_country_fallback_failure_preserves_cached_events(tmp_path):
    store = HazardStore(str(tmp_path / "meteo_fallback.sqlite"))
    cached_meteo = HazardEvent(
        id="meteo-cached-de-1",
        domain="natural",
        category="Tornado & Severe Storm",
        subcategory="tornado_storm",
        title="Orange Wind Warning - Germany",
        summary="Cached MeteoAlarm warning",
        lat=52.52,
        lon=13.405,
        severity="orange",
        severity_score=68,
        radius_km=60.0,
        magnitude_or_metric="Wind",
        population_exposed=0,
        country="Germany",
        region="Europe",
        source_name="MeteoAlarm",
        source_type="official_hazard",
        source_url="https://meteoalarm.org/",
        glide_id="",
        published_at="2026-12-03T10:00:00Z",
        updated_at="2026-12-03T10:00:00Z",
        provenance="LIVE",
        siren_eligible=True,
        feed_id="meteoalarm",
    )
    store.upsert_events([cached_meteo])

    def handler(request: httpx.Request) -> httpx.Response:
        url = str(request.url)
        if "meteoalarm-legacy-rss-europe" in url:
            return httpx.Response(
                200,
                text=(
                    '<?xml version="1.0" encoding="UTF-8"?>'
                    "<rss version=\"2.0\"><channel><title>MeteoAlarm Europe</title>"
                    "<description>This RSS feed has been deprecated. Please use Atom.</description>"
                    "</channel></rss>"
                ),
            )
        if "meteoalarm-legacy-atom-germany" in url:
            raise httpx.ReadTimeout("Germany Atom timeout", request=request)
        if "meteoalarm-legacy-atom-france" in url:
            return httpx.Response(200, text="<feed><broken-xml>")
        if "meteoalarm-legacy-atom-" in url:
            return httpx.Response(500, text="Upstream error")
        return httpx.Response(503, text="Simulated Unavailable")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        events, statuses = await sync_all_feeds(client)

    store.upsert_events(events, statuses)
    persisted = {ev["id"]: ev for ev in store.query_events()}
    status_map = {st["feed_id"]: st for st in store.get_feed_statuses()}

    assert "meteo-cached-de-1" in persisted
    assert persisted["meteo-cached-de-1"]["provenance"] == "CACHED"
    assert status_map["meteoalarm"]["status"] == "ERROR"
    assert status_map["meteoalarm"]["cached_count"] == 1
    assert "failed" in status_map["meteoalarm"]["error"].lower()


@pytest.mark.anyio
async def test_meteoalarm_empty_valid_country_atom_feed_marks_ok():
    def handler(request: httpx.Request) -> httpx.Response:
        url = str(request.url)
        if "meteoalarm-legacy-rss-europe" in url:
            return httpx.Response(
                200,
                text=(
                    '<?xml version="1.0" encoding="UTF-8"?>'
                    "<rss version=\"2.0\"><channel><title>MeteoAlarm Europe</title>"
                    "<description>This RSS feed has been deprecated. Please use Atom.</description>"
                    "</channel></rss>"
                ),
            )
        if "meteoalarm-legacy-atom-germany" in url:
            return httpx.Response(
                200,
                text='<?xml version="1.0" encoding="UTF-8"?><feed xmlns="http://www.w3.org/2005/Atom"></feed>',
            )
        return httpx.Response(500, text="Unavailable")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        _, statuses = await sync_all_feeds(client)

    status_map = {st.feed_id: st for st in statuses}
    assert status_map["meteoalarm"].status == "OK"
    assert status_map["meteoalarm"].event_count == 0


@pytest.mark.anyio
async def test_sync_all_feeds_handles_timeout_and_malformed_json():
    def handler(request: httpx.Request) -> httpx.Response:
        url = str(request.url)
        if "earthquake.usgs.gov" in url:
            raise httpx.ConnectTimeout("USGS connect timed out", request=request)
        if "gdacs.org" in url:
            return httpx.Response(200, text="{not valid json", headers={"Content-Type": "application/json"})
        if "eonet.gsfc.nasa.gov" in url:
            return httpx.Response(
                200,
                json={
                    "events": [
                        {
                            "id": "EON_VALID",
                            "title": "Valid Volcano Eruption",
                            "categories": [{"id": "volcanoes"}],
                            "geometry": [{"date": "2026-12-03T15:00:00Z", "coordinates": [15.0, 37.7]}],
                        }
                    ]
                },
            )
        return httpx.Response(503, text="Unavailable")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        events, statuses = await sync_all_feeds(client)

    status_map = {st.feed_id: st for st in statuses}
    assert status_map["usgs"].status == "ERROR"
    assert "Timeout" in status_map["usgs"].error
    assert status_map["gdacs"].status == "ERROR"
    assert "JSONDecodeError" in status_map["gdacs"].error
    assert status_map["nasa_eonet"].status == "OK"
    assert any(ev.id == "eonet-EON_VALID" for ev in events)


def test_store_sorts_newest_published_at_first_within_severity_tier(tmp_path):
    store = HazardStore(str(tmp_path / "sort_order.sqlite"))
    events = [
        HazardEvent(
            id="ev_old",
            domain="natural",
            category="Volcanic Activity",
            subcategory="volcano",
            title="Legacy 2002 EONET Volcano",
            summary="Older active volcano entry",
            lat=10.0,
            lon=20.0,
            severity="orange",
            severity_score=68,
            radius_km=50.0,
            magnitude_or_metric="Active",
            population_exposed=0,
            country="Italy",
            region="Europe",
            source_name="NASA EONET",
            source_type="official_hazard",
            source_url="https://eonet.gsfc.nasa.gov/1",
            glide_id="",
            published_at="2002-05-10T10:00:00Z",
            updated_at="2002-05-10T10:00:00Z",
            provenance="LIVE",
            siren_eligible=True,
            feed_id="nasa_eonet",
        ),
        HazardEvent(
            id="ev_new",
            domain="natural",
            category="Earthquake",
            subcategory="earthquake",
            title="Fresh 2026 Earthquake",
            summary="Newest event",
            lat=35.0,
            lon=140.0,
            severity="orange",
            severity_score=68,
            radius_km=80.0,
            magnitude_or_metric="M 6.0",
            population_exposed=0,
            country="Japan",
            region="Asia",
            source_name="USGS",
            source_type="official_hazard",
            source_url="https://usgs.gov/new",
            glide_id="",
            published_at="2026-12-03T16:30:00Z",
            updated_at="2026-12-03T16:30:00Z",
            provenance="LIVE",
            siren_eligible=True,
            feed_id="usgs",
        ),
        HazardEvent(
            id="ev_mid",
            domain="natural",
            category="Flood",
            subcategory="flood",
            title="Mid Nov 2026 Flood",
            summary="Middle event",
            lat=33.3,
            lon=44.3,
            severity="orange",
            severity_score=68,
            radius_km=60.0,
            magnitude_or_metric="Flood",
            population_exposed=0,
            country="Iraq",
            region="Middle East",
            source_name="GDACS",
            source_type="official_hazard",
            source_url="https://gdacs.org/mid",
            glide_id="",
            published_at="2026-11-15T10:00:00Z",
            updated_at="2026-11-15T10:00:00Z",
            provenance="LIVE",
            siren_eligible=True,
            feed_id="gdacs",
        ),
    ]
    store.upsert_events(events)

    queried_ids = [ev["id"] for ev in store.query_events()]
    assert queried_ids == ["ev_new", "ev_mid", "ev_old"]

    brief = store.build_situation_brief()
    brief_ids = [ev["id"] for ev in brief["json"]["top_hazards"]]
    assert brief_ids == ["ev_new", "ev_mid", "ev_old"]
    assert brief["markdown"].index("Fresh 2026 Earthquake") < brief["markdown"].index("Legacy 2002 EONET Volcano")


def test_who_cdc_state_dept_and_financial_parsers():
    from server.feeds import (
        parse_cdc_travel_health_rss,
        parse_state_dept_advisories_rss,
        parse_who_don_json,
    )

    who = parse_who_don_json(
        {
            "value": [
                {
                    "Id": "1",
                    "Title": "Influenza A(H5N1) - United States of America",
                    "PublicationDate": "2026-12-03T10:00:00Z",
                    "UrlName": "2026-DON629",
                    "Overview": "Human avian influenza detection reported.",
                },
                {
                    "Id": "2",
                    "Title": "Arboviral diseases (chikungunya, dengue, Zika) - Global",
                    "PublicationDate": "2026-12-03T16:00:00Z",
                    "UrlName": "2026-DON631",
                },
            ]
        }
    )
    assert len(who) == 2
    assert who[0].subcategory == "epidemic_pandemic"
    assert who[0].severity == "red"
    assert who[0].siren_eligible is False
    assert who[1].country == "Global"

    cdc_xml = """<?xml version="1.0" encoding="utf-8"?>
    <rss version="2.0"><channel>
      <item>
        <title>Level 2 - Yellow Fever in Venezuela</title>
        <link>https://wwwnc.cdc.gov/travel/notices/level2/yellow-fever-venezuela</link>
        <description>Practice enhanced precautions.</description>
        <pubDate>Wed, 02 Dec 2026 05:00:00 GMT</pubDate>
      </item>
    </channel></rss>"""
    cdc = parse_cdc_travel_health_rss(cdc_xml)
    assert len(cdc) == 1
    assert cdc[0].subcategory == "epidemic_pandemic"
    assert cdc[0].severity == "orange"
    assert cdc[0].siren_eligible is False

    state_xml = """<?xml version="1.0" encoding="UTF-8"?>
    <rss version="2.0"><channel>
      <item>
        <title>Sudan - Level 4: Do Not Travel</title>
        <link>https://travel.state.gov/sudan</link>
        <description>Do not travel due to civil war, armed conflict, and civil unrest.</description>
        <pubDate>Tue, 01 Dec 2026 00:00:00 GMT</pubDate>
      </item>
      <item>
        <title>Japan - Level 1: Exercise Normal Precautions</title>
        <link>https://travel.state.gov/japan</link>
        <description>Normal precautions.</description>
      </item>
    </channel></rss>"""
    state = parse_state_dept_advisories_rss(state_xml)
    assert len(state) == 1
    assert state[0].subcategory == "civil_war"
    assert state[0].severity == "red"
    assert state[0].siren_eligible is False

    # Test v1.1.0 news RSS classification across financial, supply-chain, displacement, and UN health
    news_xml = """<?xml version="1.0" encoding="UTF-8"?>
    <rss version="2.0"><channel>
      <item>
        <title>Bank run and sovereign default spark financial crisis in Beirut</title>
        <link>https://www.bbc.com/news/business-1</link>
        <description>Currency collapse forces emergency capital controls across Lebanon.</description>
        <pubDate>Thu, 03 Dec 2026 08:00:00 GMT</pubDate>
      </item>
      <item>
        <title>Red Sea shipping attacks disrupt Suez Canal maritime supply chain near Cairo</title>
        <link>https://www.cnbc.com/world/supply-1</link>
        <description>Major container vessels rerouted away from Suez Canal chokepoint.</description>
        <pubDate>Thu, 03 Dec 2026 09:00:00 GMT</pubDate>
      </item>
      <item>
        <title>Refugee crisis triggers mass displacement across Sudan border</title>
        <link>https://news.un.org/en/story/displacement-1</link>
        <description>Humanitarian emergency escalates as millions displaced flee fighting.</description>
        <pubDate>Thu, 03 Dec 2026 10:00:00 GMT</pubDate>
      </item>
      <item>
        <title>UN health agency warns of cholera outbreak spreading in Nairobi</title>
        <link>https://news.un.org/en/story/health-1</link>
        <description>Health emergency response teams deploy across Kenya districts.</description>
        <pubDate>Thu, 03 Dec 2026 11:00:00 GMT</pubDate>
      </item>
    </channel></rss>"""
    news_events = parse_news_rss(news_xml, source_name="UN & Financial News", feed_id="cnbc_economy")
    assert len(news_events) == 4
    by_subcat = {ev.subcategory: ev for ev in news_events}
    assert set(by_subcat.keys()) == {
        "financial_crisis",
        "supply_chain_energy",
        "humanitarian_displacement",
        "epidemic_pandemic",
    }

    assert by_subcat["financial_crisis"].domain == "non_natural"
    assert by_subcat["financial_crisis"].severity == "red"
    assert by_subcat["financial_crisis"].siren_eligible is False

    assert by_subcat["supply_chain_energy"].domain == "non_natural"
    assert by_subcat["supply_chain_energy"].severity == "orange"
    assert by_subcat["supply_chain_energy"].siren_eligible is False

    assert by_subcat["humanitarian_displacement"].domain == "non_natural"
    assert by_subcat["humanitarian_displacement"].severity == "red"
    assert by_subcat["humanitarian_displacement"].siren_eligible is False

    assert by_subcat["epidemic_pandemic"].domain == "natural"
    assert by_subcat["epidemic_pandemic"].severity == "orange"
    assert by_subcat["epidemic_pandemic"].siren_eligible is False


@pytest.mark.anyio
async def test_sync_all_feeds_registers_all_23_feeds():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(503, text="Mock offline")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        _, statuses = await sync_all_feeds(client)

    feed_ids = [st.feed_id for st in statuses]
    assert len(feed_ids) == 23
    assert len(set(feed_ids)) == 23
    assert {
        "who_don",
        "cdc_travel_health",
        "state_dept_advisories",
        "un_peace_security",
        "un_health",
        "bbc_world",
        "bbc_business",
        "al_jazeera",
        "sky_news",
        "sky_business",
        "cnbc_economy",
    } <= set(feed_ids)

