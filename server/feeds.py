"""Live commercial-safe disaster & OSINT feed parsers and async aggregator."""

from __future__ import annotations

import asyncio
import hashlib
import html
import re
import time
from datetime import datetime, timedelta, timezone
from email.utils import parsedate_to_datetime
from typing import TYPE_CHECKING, Any
from xml.etree.ElementTree import Element

import defusedxml.ElementTree as ET
import httpx

from server.gazetteer import GAZETTEER, resolve_location
from server.inform import is_valid_glide_id
from server.models import FeedStatus, HazardEvent, category_label_for
from server.taxonomy import classify_crisis_article, classify_non_natural_article

if TYPE_CHECKING:
    from server.store import HazardStore

DEFAULT_HEADERS: dict[str, str] = {
    "User-Agent": "AegisGlobeCommand/1.0 (aakwaqf@gmail.com)",
    "Accept": (
        "application/geo+json, application/json, application/xml, text/xml, "
        "application/rss+xml, application/atom+xml, */*;q=0.8"
    ),
}

USGS_DAY_URL = "https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_day.geojson"
USGS_SIG_URL = "https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/significant_month.geojson"
GDACS_API_URL = (
    "https://www.gdacs.org/gdacsapi/api/events/geteventlist/SEARCH"
    "?eventlist=EQ;TC;FL;VO;DR;WF&alertlevel=Green;Orange;Red"
)
GDACS_RSS_URL = "https://www.gdacs.org/xml/rss.xml"
NASA_EONET_URL = "https://eonet.gsfc.nasa.gov/api/v3/events?status=open&limit=250"
NASA_EONET_PRIORITY_URL = (
    "https://eonet.gsfc.nasa.gov/api/v3/events?status=open&category=manmade,volcanoes,severeStorms,floods"
)
NOAA_NWS_URL = "https://api.weather.gov/alerts/active?status=actual"
NOAA_NHC_URL = "https://www.nhc.noaa.gov/CurrentStorms.json"
NOAA_TSUNAMI_URL = "https://www.tsunami.gov/events/xml/PAAQAtom.xml"
NOAA_SWPC_URL = "https://services.swpc.noaa.gov/products/alerts.json"
SMITHSONIAN_GVP_URL = "https://volcano.si.edu/news/WeeklyVolcanoRSS.xml"
METEOALARM_RSS_URL = "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-rss-europe"
METEOALARM_COUNTRY_ATOM_URLS: tuple[str, ...] = (
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-germany",
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-france",
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-austria",
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-italy",
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-spain",
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-united-kingdom",
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-greece",
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-poland",
    "https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-ukraine",
)
RELIEFWEB_DISASTERS_URL = "https://reliefweb.int/disasters/rss.xml"
RELIEFWEB_UPDATES_URL = "https://reliefweb.int/updates/rss.xml"
CLOUDFLARE_STATUS_URL = "https://www.cloudflarestatus.com/api/v2/summary.json"
CISA_KEV_URL = "https://www.cisa.gov/sites/default/files/feeds/known_exploited_vulnerabilities.json"
BBC_WORLD_RSS_URL = "https://feeds.bbci.co.uk/news/world/rss.xml"
BBC_BUSINESS_RSS_URL = "https://feeds.bbci.co.uk/news/business/rss.xml"
AL_JAZEERA_RSS_URL = "https://www.aljazeera.com/xml/rss/all.xml"
SKY_NEWS_RSS_URL = "https://feeds.skynews.com/feeds/rss/world.xml"
SKY_BUSINESS_RSS_URL = "https://feeds.skynews.com/feeds/rss/business.xml"
CNBC_ECONOMY_RSS_URL = "https://search.cnbc.com/rs/search/combinedcms/view.xml?partnerId=wrss01&id=20910258"
WHO_DON_API_URL = "https://www.who.int/api/news/diseaseoutbreaknews?$orderby=PublicationDate%20desc&$top=30"
CDC_TRAVEL_HEALTH_RSS_URL = "https://wwwnc.cdc.gov/travel/rss/notices.xml"
STATE_DEPT_ADVISORIES_RSS_URL = "https://travel.state.gov/_res/rss/TAsTWs.xml"
UN_PEACE_SECURITY_RSS_URL = "https://news.un.org/feed/subscribe/en/news/topic/peace-and-security/feed/rss.xml"
UN_HEALTH_RSS_URL = "https://news.un.org/feed/subscribe/en/news/topic/health/feed/rss.xml"

_HTML_TAG_RE = re.compile(r"<[^>]+>")
_SPACE_RE = re.compile(r"\s+")
_NON_ALNUM_RE = re.compile(r"[^a-z0-9]+")
_US_STATE_RE = re.compile(r"(?:,\s*|\b)([A-Z]{2})\b")

_SEVERITY_BASE_SCORE: dict[str, int] = {
    "red": 88,
    "orange": 68,
    "yellow": 45,
    "green": 22,
}

# Build fast country -> primary city / region lookup from Task 1's canonical gazetteer.
_COUNTRY_FALLBACK: dict[str, dict[str, Any]] = {}
for _entry in GAZETTEER:
    _c_key = _entry["country"].strip().lower()
    if _c_key and _c_key not in _COUNTRY_FALLBACK:
        _COUNTRY_FALLBACK[_c_key] = _entry

_COUNTRY_ALIASES: dict[str, str] = {
    "usa": "united states",
    "u.s.": "united states",
    "united states of america": "united states",
    "uk": "united kingdom",
    "turkey": "turkey",
    "türkiye": "turkey",
    "turkiye": "turkey",
    "uae": "united arab emirates",
    "dr congo": "democratic republic of the congo",
    "drc": "democratic republic of the congo",
    "south korea": "south korea",
    "north korea": "north korea",
    "syrian arab republic": "syria",
    "republic of south sudan": "south sudan",
    "burma": "myanmar",
    "iran, islamic republic of": "iran",
    "venezuela, bolivarian republic of": "venezuela",
    "russian federation": "russia",
    "occupied palestinian territory": "palestine",
    "west bank": "palestine",
    "gaza": "palestine",
    "congo, democratic republic of the": "democratic republic of the congo",
    "korea, north": "north korea",
    "korea, south": "south korea",
    "central african republic": "central african republic",
    "iran": "iran",
}

_COUNTRY_PATTERN = re.compile(
    r"(?<!\w)("
    + "|".join(
        re.escape(k)
        for k in sorted(set(_COUNTRY_FALLBACK) | set(_COUNTRY_ALIASES), key=len, reverse=True)
        if len(k) >= 4
    )
    + r")(?!\w)",
    re.IGNORECASE,
)

# Representative US state coordinates for NWS alerts that omit polygon geometry.
_US_STATE_CENTROIDS: dict[str, tuple[float, float]] = {
    "AL": (32.80, -86.79),
    "AK": (61.37, -152.40),
    "AZ": (33.73, -111.43),
    "AR": (34.97, -92.37),
    "CA": (36.12, -119.68),
    "CO": (39.06, -105.31),
    "CT": (41.60, -72.76),
    "DE": (39.32, -75.51),
    "FL": (27.77, -81.69),
    "GA": (33.04, -83.64),
    "HI": (21.09, -157.50),
    "ID": (44.24, -114.48),
    "IL": (40.35, -88.99),
    "IN": (39.85, -86.26),
    "IA": (42.01, -93.21),
    "KS": (38.53, -96.73),
    "KY": (37.67, -84.67),
    "LA": (31.17, -91.87),
    "ME": (44.69, -69.38),
    "MD": (39.06, -76.80),
    "MA": (42.23, -71.53),
    "MI": (43.33, -84.54),
    "MN": (45.69, -93.90),
    "MS": (32.74, -89.68),
    "MO": (38.46, -92.29),
    "MT": (46.92, -110.45),
    "NE": (41.13, -98.27),
    "NV": (38.31, -117.06),
    "NH": (43.45, -71.56),
    "NJ": (40.30, -74.52),
    "NM": (34.84, -106.25),
    "NY": (42.17, -74.95),
    "NC": (35.63, -79.81),
    "ND": (47.53, -99.78),
    "OH": (40.39, -82.76),
    "OK": (35.57, -96.93),
    "OR": (44.57, -122.07),
    "PA": (40.59, -77.21),
    "PR": (18.22, -66.59),
    "RI": (41.68, -71.51),
    "SC": (33.86, -80.95),
    "SD": (44.30, -99.44),
    "TN": (35.75, -86.69),
    "TX": (31.05, -97.56),
    "UT": (40.15, -111.86),
    "VT": (44.05, -72.71),
    "VA": (37.77, -78.17),
    "WA": (47.40, -121.49),
    "WV": (38.49, -80.95),
    "WI": (44.27, -89.62),
    "WY": (42.76, -107.30),
    "DC": (38.91, -77.04),
}


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _parse_datetime_iso(raw: Any, fallback: str | None = None) -> str:
    if raw is None or raw == "":
        return fallback or _utc_now_iso()
    if isinstance(raw, (int, float)):
        ts = float(raw)
        if ts > 1e12:
            ts /= 1000.0
        return datetime.fromtimestamp(ts, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    text = str(raw).strip()
    if not text:
        return fallback or _utc_now_iso()

    # ISO-8601 (handles Z, offsets, fractional seconds, or space separator)
    try:
        iso_candidate = text[:-1] + "+00:00" if text.endswith("Z") else text
        dt = datetime.fromisoformat(iso_candidate)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    except ValueError:
        pass

    # RFC-2822 RSS dates
    try:
        dt = parsedate_to_datetime(text)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    except (TypeError, ValueError):
        pass

    # Space Weather / date-only patterns
    for fmt in ("%Y-%m-%d %H:%M:%S.%f", "%Y-%m-%d %H:%M:%S", "%Y-%m-%d"):
        try:
            dt = datetime.strptime(text, fmt).replace(tzinfo=timezone.utc)
            return dt.strftime("%Y-%m-%dT%H:%M:%SZ")
        except ValueError:
            continue

    return fallback or _utc_now_iso()


def _strip_html(raw: str | None) -> str:
    if not raw:
        return ""
    unescaped = html.unescape(str(raw))
    cleaned = _HTML_TAG_RE.sub(" ", unescaped)
    return _SPACE_RE.sub(" ", cleaned).strip()


def _safe_float(val: Any, default: float | None = None) -> float | None:
    if val is None or val == "":
        return default
    try:
        num = float(val)
        return num
    except (TypeError, ValueError):
        return default


def _parse_xml_safe(xml_text: str) -> Element:
    cleaned = (xml_text or "").lstrip("\ufeff \t\r\n")
    return ET.fromstring(cleaned)


def _local_name(tag: str) -> str:
    return tag.rsplit("}", 1)[-1] if "}" in tag else tag


def _child_text(elem: Element, *names: str) -> str:
    wanted = set(names)
    for child in elem:
        if _local_name(child.tag) in wanted and child.text:
            return child.text.strip()
    return ""


def _descendant_text(elem: Element, *names: str) -> str:
    wanted = set(names)
    for node in elem.iter():
        if _local_name(node.tag) in wanted and node.text and node.text.strip():
            return node.text.strip()
    return ""


def _extract_link(elem: Element) -> str:
    direct = _child_text(elem, "link")
    if direct:
        return direct
    for child in elem:
        if _local_name(child.tag) == "link":
            rel = (child.attrib.get("rel") or "").lower()
            href = (child.attrib.get("href") or "").strip()
            if href and rel in {"", "alternate"}:
                return href
    for child in elem:
        if _local_name(child.tag) == "link" and child.attrib.get("href"):
            return child.attrib["href"].strip()
    return ""


def _extract_xml_coords(elem: Element) -> tuple[float, float] | None:
    for node in elem.iter():
        lname = _local_name(node.tag)
        if lname == "point" and node.text:
            parts = node.text.strip().split()
            if len(parts) >= 2:
                lat = _safe_float(parts[0])
                lon = _safe_float(parts[1])
                if lat is not None and lon is not None:
                    return lat, lon
    lat_str = _descendant_text(elem, "lat")
    lon_str = _descendant_text(elem, "long", "lon")
    lat = _safe_float(lat_str)
    lon = _safe_float(lon_str)
    if lat is not None and lon is not None:
        return lat, lon
    return None


def _geometry_centroid(geometry: Any) -> tuple[float, float] | None:
    """Return (lat, lon) centroid from a GeoJSON geometry dict or EONET geometry entry."""
    if not isinstance(geometry, dict):
        return None
    gtype = (geometry.get("type") or "").strip()
    coords = geometry.get("coordinates")
    if not coords:
        return None

    points: list[tuple[float, float]] = []

    def _collect(node: Any) -> None:
        if (
            isinstance(node, (list, tuple))
            and len(node) >= 2
            and isinstance(node[0], (int, float))
            and isinstance(node[1], (int, float))
        ):
            points.append((float(node[1]), float(node[0])))
        elif isinstance(node, (list, tuple)):
            for item in node:
                _collect(item)

    if gtype == "Point" or (not gtype and isinstance(coords[0], (int, float))):
        if len(coords) >= 2:
            lat = _safe_float(coords[1])
            lon = _safe_float(coords[0])
            if lat is not None and lon is not None:
                return lat, lon
        return None

    _collect(coords)
    if not points:
        return None
    avg_lat = sum(p[0] for p in points) / len(points)
    avg_lon = sum(p[1] for p in points) / len(points)
    return avg_lat, avg_lon


def _infer_region_from_country(country: str) -> str:
    norm = (country or "").strip().lower()
    if not norm:
        return "Global"
    norm = _COUNTRY_ALIASES.get(norm, norm)
    entry = _COUNTRY_FALLBACK.get(norm)
    if entry:
        return str(entry["region"])
    for c_name, c_entry in _COUNTRY_FALLBACK.items():
        if c_name in norm or norm in c_name:
            return str(c_entry["region"])
    return "Global"


def _resolve_geo(text: str, *, allow_country_fallback: bool = False) -> tuple[float, float, str, str] | None:
    """Resolve text to (lat, lon, country, region) via Task 1 gazetteer or country fallback."""
    loc = resolve_location(text)
    if loc:
        return float(loc["lat"]), float(loc["lon"]), str(loc["country"]), str(loc["region"])
    if allow_country_fallback and text:
        match = _COUNTRY_PATTERN.search(text)
        if match:
            raw_c = match.group(1).strip().lower()
            canon = _COUNTRY_ALIASES.get(raw_c, raw_c)
            entry = _COUNTRY_FALLBACK.get(canon)
            if entry:
                return (
                    float(entry["lat"]),
                    float(entry["lon"]),
                    str(entry["country"]),
                    str(entry["region"]),
                )
    return None


def _make_event(
    *,
    event_id: str,
    domain: str,
    subcategory: str,
    title: str,
    summary: str,
    lat: float,
    lon: float,
    severity: str,
    severity_score: int,
    radius_km: float,
    magnitude_or_metric: str,
    population_exposed: int,
    country: str,
    region: str,
    source_name: str,
    source_type: str,
    source_url: str,
    glide_id: str = "",
    published_at: str = "",
    updated_at: str = "",
    feed_id: str = "",
) -> HazardEvent:
    pub = _parse_datetime_iso(published_at)
    upd = _parse_datetime_iso(updated_at or published_at, fallback=pub)
    return HazardEvent(
        id=event_id,
        domain=domain,
        category=category_label_for(domain, subcategory),
        subcategory=subcategory,
        title=title,
        summary=summary[:800],
        lat=lat,
        lon=lon,
        severity=severity,
        severity_score=severity_score,
        radius_km=radius_km,
        magnitude_or_metric=magnitude_or_metric,
        population_exposed=population_exposed,
        country=country or "Global",
        region=region or _infer_region_from_country(country),
        source_name=source_name,
        source_type=source_type,
        source_url=source_url,
        glide_id=glide_id,
        published_at=pub,
        updated_at=upd,
        provenance="LIVE",
        feed_id=feed_id,
    )


def parse_usgs_geojson(data: dict[str, Any]) -> list[HazardEvent]:
    """Normalize USGS Earthquake GeoJSON into canonical HazardEvents."""
    events: list[HazardEvent] = []
    for feat in data.get("features") or []:
        fid = str(feat.get("id") or "").strip()
        props = feat.get("properties") or {}
        coords = (feat.get("geometry") or {}).get("coordinates") or []
        if not fid or len(coords) < 2:
            continue

        lon = _safe_float(coords[0])
        lat = _safe_float(coords[1])
        depth = _safe_float(coords[2]) if len(coords) > 2 else None
        mag = _safe_float(props.get("mag"))
        if lat is None or lon is None or mag is None:
            continue

        tsunami = int(props.get("tsunami") or 0)
        alert = str(props.get("alert") or "").strip().lower()
        if mag >= 7.0 or alert == "red":
            severity = "red"
            score = min(100, int(82 + max(0.0, mag - 7.0) * 10))
        elif mag >= 5.5 or alert == "orange" or (tsunami == 1 and mag >= 5.0):
            severity = "orange"
            score = min(84, int(58 + max(0.0, mag - 5.5) * 12))
        elif mag >= 4.5 or alert == "yellow":
            severity = "yellow"
            score = min(59, int(38 + max(0.0, mag - 4.5) * 18))
        else:
            severity = "green"
            score = max(10, min(35, int(mag * 8)))

        place = str(props.get("place") or "Global Seismic Event").strip()
        geo_match = _resolve_geo(place)
        if geo_match:
            country = geo_match[2]
            region = geo_match[3]
        else:
            country = place.split(",")[-1].strip() if "," in place else place
            if len(country) == 2 and country.upper() in _US_STATE_CENTROIDS:
                country = "United States"
            region = _infer_region_from_country(country)

        metric = f"M {mag:.1f}"
        if depth is not None:
            metric += f" • Depth {depth:.0f} km"
        if tsunami:
            metric += " • Tsunami Flag"

        radius_km = min(500.0, max(20.0, round((max(mag, 1.0) ** 2) * 3.5, 1)))
        sig = int(props.get("sig") or 0)
        pop_est = max(0, sig * 50) if mag >= 4.5 else 0

        events.append(
            _make_event(
                event_id=f"usgs-{fid}",
                domain="natural",
                subcategory="earthquake",
                title=f"M {mag:.1f} Earthquake - {place}",
                summary=f"{metric} seismic event near {place}.",
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=score,
                radius_km=radius_km,
                magnitude_or_metric=metric,
                population_exposed=pop_est,
                country=country,
                region=region,
                source_name="USGS",
                source_type="official_hazard",
                source_url=str(props.get("url") or "https://earthquake.usgs.gov/"),
                published_at=props.get("time"),
                updated_at=props.get("updated") or props.get("time"),
                feed_id="usgs",
            )
        )
    return events


_GDACS_SUBCATEGORY_MAP: dict[str, str] = {
    "EQ": "earthquake",
    "TC": "cyclone",
    "FL": "flood",
    "VO": "volcano",
    "DR": "drought_landslide",
    "WF": "wildfire",
    "TS": "tsunami",
}

_GDACS_RADIUS_MAP: dict[str, float] = {
    "earthquake": 120.0,
    "cyclone": 300.0,
    "flood": 80.0,
    "volcano": 60.0,
    "drought_landslide": 150.0,
    "wildfire": 45.0,
    "tsunami": 250.0,
}


def _extract_gdacs_population(props: dict[str, Any], desc: str) -> int:
    pop_obj = props.get("population")
    if isinstance(pop_obj, dict):
        val = _safe_float(pop_obj.get("value"))
        if val is not None:
            return int(val)
    elif isinstance(pop_obj, (int, float)):
        return int(pop_obj)
    match = re.search(r"([\d,.]+)\s*(million|thousand)?\s*(?:people|exposed|population)", desc, re.I)
    if match:
        num = _safe_float(match.group(1).replace(",", ""), 0.0) or 0.0
        unit = (match.group(2) or "").lower()
        if unit == "million":
            num *= 1_000_000
        elif unit == "thousand":
            num *= 1_000
        return int(num)
    return 0


def parse_gdacs_geojson(data: dict[str, Any]) -> list[HazardEvent]:
    """Normalize GDACS GeoJSON API features into canonical HazardEvents."""
    events: list[HazardEvent] = []
    for feat in data.get("features") or []:
        props = feat.get("properties") or {}
        centroid = _geometry_centroid(feat.get("geometry"))
        if not centroid:
            continue
        lat, lon = centroid

        ev_type = str(props.get("eventtype") or "").strip().upper()
        subcategory = _GDACS_SUBCATEGORY_MAP.get(ev_type)
        if not subcategory:
            continue

        ev_id = str(props.get("eventid") or "").strip()
        if not ev_id:
            continue

        raw_alert = str(props.get("alertlevel") or "Green").strip().lower()
        severity = raw_alert if raw_alert in {"red", "orange", "green"} else "yellow"
        alert_score = _safe_float(props.get("alertscore"))
        base_score = _SEVERITY_BASE_SCORE[severity]
        score = min(100, max(base_score, int(alert_score * 30))) if alert_score else base_score

        title = str(props.get("name") or props.get("eventname") or f"GDACS {ev_type}").strip()
        summary = _strip_html(props.get("htmldescription") or props.get("description") or title)
        country = str(props.get("country") or "Global").strip()
        sev_data = props.get("severitydata") or {}
        metric = str(sev_data.get("severitytext") or f"GDACS {severity.upper()}").strip()
        url_obj = props.get("url")
        source_url = (
            str(url_obj.get("report") or "")
            if isinstance(url_obj, dict)
            else str(url_obj or "https://www.gdacs.org/")
        )

        events.append(
            _make_event(
                event_id=f"gdacs-{ev_type}-{ev_id}",
                domain="natural",
                subcategory=subcategory,
                title=title,
                summary=summary,
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=score,
                radius_km=_GDACS_RADIUS_MAP.get(subcategory, 80.0),
                magnitude_or_metric=metric,
                population_exposed=_extract_gdacs_population(props, summary),
                country=country,
                region=_infer_region_from_country(country),
                source_name="GDACS",
                source_type="official_hazard",
                source_url=source_url,
                glide_id=_clean_glide_id(props.get("glide")),
                published_at=props.get("fromdate"),
                updated_at=props.get("datemodified") or props.get("todate") or props.get("fromdate"),
                feed_id="gdacs",
            )
        )
    return events


def _clean_glide_id(raw: Any) -> str:
    val = str(raw or "").strip().upper()
    return val if is_valid_glide_id(val) else ""


def _extract_gdacs_rss_population(item: Element, desc: str) -> int:
    for el in item.iter():
        if el.tag.split("}")[-1].lower() == "population":
            attr_val = _safe_float(el.attrib.get("value"))
            if attr_val is not None and attr_val > 0:
                return int(attr_val)
            txt = (el.text or "").strip()
            if txt:
                direct = _safe_float(txt.replace(",", ""))
                if direct is not None and direct > 0:
                    return int(direct)
                parsed = _extract_gdacs_population({}, txt)
                if parsed > 0:
                    return parsed
    return _extract_gdacs_population({}, desc)


def _extract_gdacs_rss_attr_float(item: Element, target_tag: str) -> float | None:
    for el in item.iter():
        if el.tag.split("}")[-1].lower() == target_tag:
            for raw in (el.attrib.get("value"), el.text):
                val = _safe_float(raw)
                if val is not None:
                    return val
    return None


def parse_gdacs_rss(xml_text: str) -> list[HazardEvent]:
    """Normalize GDACS RSS XML items (including population exposure, vulnerability, and GLIDE IDs)."""
    root = _parse_xml_safe(xml_text)
    events: list[HazardEvent] = []
    for item in root.findall("./channel/item"):
        coords = _extract_xml_coords(item)
        if not coords:
            continue
        ev_type = _descendant_text(item, "eventtype").upper() or "EQ"
        subcategory = _GDACS_SUBCATEGORY_MAP.get(ev_type, "earthquake")
        ev_id = _descendant_text(item, "eventid") or hashlib.sha256(
            (_child_text(item, "title") or "").encode("utf-8")
        ).hexdigest()[:12]
        alert = (_descendant_text(item, "alertlevel") or "green").lower()
        severity = alert if alert in {"red", "orange", "yellow", "green"} else "green"
        alert_score = _extract_gdacs_rss_attr_float(item, "alertscore")
        base_score = _SEVERITY_BASE_SCORE[severity]
        score = min(100, max(base_score, int(alert_score * 30))) if alert_score else base_score
        title = _child_text(item, "title") or f"GDACS {ev_type}"
        summary = _strip_html(_child_text(item, "description")) or title
        country = _descendant_text(item, "country") or "Global"
        pop_exposed = _extract_gdacs_rss_population(item, summary)
        vuln = _extract_gdacs_rss_attr_float(item, "vulnerability")
        metric = f"GDACS {severity.upper()}"
        if vuln is not None and vuln > 0:
            metric = f"{metric} · Vuln {vuln:.1f}"
        glide_id = _clean_glide_id(_descendant_text(item, "glide"))
        events.append(
            _make_event(
                event_id=f"gdacs-{ev_type}-{ev_id}",
                domain="natural",
                subcategory=subcategory,
                title=title,
                summary=summary,
                lat=coords[0],
                lon=coords[1],
                severity=severity,
                severity_score=score,
                radius_km=_GDACS_RADIUS_MAP.get(subcategory, 80.0),
                magnitude_or_metric=metric,
                population_exposed=pop_exposed,
                country=country,
                region=_infer_region_from_country(country),
                source_name="GDACS",
                source_type="official_hazard",
                source_url=_extract_link(item) or "https://www.gdacs.org/",
                glide_id=glide_id,
                published_at=_child_text(item, "pubDate", "fromdate"),
                feed_id="gdacs",
            )
        )
    return events


def merge_gdacs_events(
    geojson_events: list[HazardEvent],
    rss_events: list[HazardEvent],
) -> list[HazardEvent]:
    """Merge GDACS GeoJSON and RSS events so population exposure and GLIDE IDs enrich matching records."""
    by_id: dict[str, HazardEvent] = {ev.id: ev for ev in geojson_events}
    sev_order = {"red": 0, "orange": 1, "yellow": 2, "green": 3}

    for rss_ev in rss_events:
        existing = by_id.get(rss_ev.id)
        if existing is None:
            by_id[rss_ev.id] = rss_ev
            continue
        if rss_ev.population_exposed > existing.population_exposed:
            existing.population_exposed = rss_ev.population_exposed
        if not existing.glide_id and rss_ev.glide_id:
            existing.glide_id = rss_ev.glide_id
        if sev_order.get(rss_ev.severity, 3) < sev_order.get(existing.severity, 3):
            existing.severity = rss_ev.severity
            existing.severity_score = max(existing.severity_score, rss_ev.severity_score)
            existing.siren_eligible = existing.siren_eligible or rss_ev.siren_eligible
        if len(rss_ev.summary) > len(existing.summary) + 15:
            existing.summary = rss_ev.summary
        if (not existing.country or existing.country == "Global") and rss_ev.country and rss_ev.country != "Global":
            existing.country = rss_ev.country
            existing.region = rss_ev.region

    return list(by_id.values())


def reconcile_glide_cross_references(events: list[HazardEvent]) -> list[HazardEvent]:
    """Propagate GDACS population exposure across events sharing the same verified GLIDE ID."""
    max_pop_by_glide: dict[str, int] = {}
    for ev in events:
        glide = _clean_glide_id(ev.glide_id)
        if glide != ev.glide_id:
            ev.glide_id = glide
        if glide and ev.population_exposed > max_pop_by_glide.get(glide, 0):
            max_pop_by_glide[glide] = ev.population_exposed

    for ev in events:
        if ev.glide_id and ev.population_exposed == 0:
            shared_pop = max_pop_by_glide.get(ev.glide_id, 0)
            if shared_pop > 0:
                ev.population_exposed = shared_pop

    return events


def _classify_eonet_manmade(title: str, summary: str) -> str:
    cls = classify_non_natural_article(title, summary)
    if cls:
        return cls[0]
    text = f"{title} {summary}".lower()
    if any(k in text for k in ("nuclear", "radiation", "radiological", "reactor")):
        return "nuclear_radiological"
    if any(k in text for k in ("oil", "spill", "tanker", "vessel", "ship", "maritime")):
        return "oil_maritime"
    if any(k in text for k in ("chemical", "hazmat", "refinery", "plant", "tank farm", "pipeline")):
        return "industrial_chemical"
    if any(k in text for k in ("power", "grid", "blackout", "substation")):
        return "power_grid"
    if any(k in text for k in ("cyber", "telecom", "cable", "outage")):
        return "cyber_telecom"
    if any(k in text for k in ("train", "rail", "plane", "aircraft", "derail", "bridge")):
        return "transport_disaster"
    if any(k in text for k in ("blaze", "fire", "warehouse", "explosion", "smoke")):
        return "structural_fire"
    return "industrial_chemical"


_EONET_CATEGORY_MAP: dict[str, str] = {
    "wildfires": "wildfire",
    "severeStorms": "tornado_storm",
    "floods": "flood",
    "volcanoes": "volcano",
    "earthquakes": "earthquake",
    "drought": "drought_landslide",
    "landslides": "drought_landslide",
    "snow": "blizzard",
    "seaLakeIce": "blizzard",
    "tempExtremes": "heatwave_cold",
    "dustHaze": "air_quality_haze",
    "waterColor": "air_quality_haze",
}


def parse_eonet_json(data: dict[str, Any], *, max_events: int = 200) -> list[HazardEvent]:
    """Normalize NASA EONET v3 JSON events into canonical HazardEvents."""
    raw_events = list(data.get("events") or [])
    if len(raw_events) > max_events:
        priority: list[dict[str, Any]] = []
        wildfires: list[dict[str, Any]] = []
        for ev in raw_events:
            cat_ids = {c.get("id") for c in (ev.get("categories") or [])}
            if cat_ids <= {"wildfires", "seaLakeIce"}:
                wildfires.append(ev)
            else:
                priority.append(ev)

        def _latest_date(ev: dict[str, Any]) -> str:
            geoms = ev.get("geometry") or []
            return str(geoms[-1].get("date") or "") if geoms else ""

        wildfires.sort(key=_latest_date, reverse=True)
        priority.sort(key=_latest_date, reverse=True)
        remaining = max(0, max_events - len(priority))
        raw_events = priority + wildfires[:remaining]

    events: list[HazardEvent] = []
    for ev in raw_events:
        eid = str(ev.get("id") or "").strip()
        geoms = ev.get("geometry") or []
        if not eid or not geoms:
            continue
        latest_geom = geoms[-1]
        centroid = _geometry_centroid(latest_geom)
        if not centroid:
            continue
        lat, lon = centroid

        title = str(ev.get("title") or eid).strip()
        summary = str(ev.get("description") or title).strip()
        cat_ids = [str(c.get("id") or "") for c in (ev.get("categories") or [])]

        if "manmade" in cat_ids:
            domain = "non_natural"
            subcategory = _classify_eonet_manmade(title, summary)
            severity = "red" if any(k in title.lower() for k in ("catastrophic", "mass", "nuclear")) else "orange"
        else:
            domain = "natural"
            primary = cat_ids[0] if cat_ids else "wildfires"
            if primary == "severeStorms" and any(
                k in title.lower() for k in ("cyclone", "typhoon", "hurricane", "tropical")
            ):
                subcategory = "cyclone"
            else:
                subcategory = _EONET_CATEGORY_MAP.get(primary, "wildfire")
            mag_val = _safe_float(latest_geom.get("magnitudeValue"))
            if primary in {"volcanoes", "severeStorms", "floods"}:
                severity = "orange"
            elif primary == "seaLakeIce":
                severity = "green"
            elif primary == "wildfires" and mag_val is not None and mag_val >= 5000:
                severity = "orange"
            else:
                severity = "yellow"

        mag_val = _safe_float(latest_geom.get("magnitudeValue"))
        mag_unit = str(latest_geom.get("magnitudeUnit") or "").strip()
        metric = f"{mag_val:g} {mag_unit}".strip() if mag_val is not None else subcategory.replace("_", " ").title()

        geo_match = _resolve_geo(f"{title} {summary}", allow_country_fallback=True)
        country = geo_match[2] if geo_match else "Global"
        region = geo_match[3] if geo_match else "Global"
        sources = ev.get("sources") or []
        source_url = str(ev.get("link") or (sources[0].get("url") if sources else "") or "https://eonet.gsfc.nasa.gov/")

        events.append(
            _make_event(
                event_id=f"eonet-{eid}",
                domain=domain,
                subcategory=subcategory,
                title=title,
                summary=summary,
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=50.0,
                magnitude_or_metric=metric,
                population_exposed=0,
                country=country,
                region=region,
                source_name="NASA EONET",
                source_type="official_hazard",
                source_url=source_url,
                published_at=latest_geom.get("date"),
                updated_at=latest_geom.get("date"),
                feed_id="nasa_eonet",
            )
        )
    return events


_NWS_SKIP_EVENTS: frozenset[str] = frozenset(
    {
        "Small Craft Advisory",
        "Rip Current Statement",
        "Beach Hazards Statement",
        "Dense Fog Advisory",
        "Brisk Wind Advisory",
        "Hazardous Seas Warning",
        "Air Quality Alert",
        "Marine Weather Statement",
    }
)


def _map_nws_subcategory(event_name: str) -> str:
    low = (event_name or "").lower()
    if "tsunami" in low:
        return "tsunami"
    if any(k in low for k in ("hurricane", "tropical", "typhoon", "storm surge")):
        return "cyclone"
    if "flood" in low:
        return "flood"
    if any(k in low for k in ("blizzard", "winter", "ice storm", "freezing", "snow", "frost")):
        return "blizzard"
    if any(k in low for k in ("heat", "cold", "chill")):
        return "heatwave_cold"
    if any(k in low for k in ("air quality", "dust storm", "blowing dust", "dense smoke", "haze")):
        return "air_quality_haze"
    if any(k in low for k in ("fire", "red flag")):
        return "wildfire"
    if "volcan" in low or "ash" in low:
        return "volcano"
    if "earthquake" in low:
        return "earthquake"
    return "tornado_storm"


def _resolve_nws_area(area_desc: str, headline: str) -> tuple[float, float, str, str] | None:
    loc = resolve_location(f"{area_desc} {headline}")
    if loc:
        return float(loc["lat"]), float(loc["lon"]), str(loc["country"]), str(loc["region"])
    for match in _US_STATE_RE.finditer(area_desc or ""):
        coords = _US_STATE_CENTROIDS.get(match.group(1))
        if coords:
            return coords[0], coords[1], "United States", "North America"
    return None


def parse_noaa_nws_geojson(data: dict[str, Any]) -> list[HazardEvent]:
    """Normalize NOAA NWS Active Alerts GeoJSON into canonical HazardEvents."""
    events: list[HazardEvent] = []
    seen_ids: set[str] = set()
    for feat in data.get("features") or []:
        props = feat.get("properties") or {}
        event_name = str(props.get("event") or "").strip()
        raw_sev = str(props.get("severity") or "Minor").strip()
        if event_name in _NWS_SKIP_EVENTS and raw_sev not in {"Extreme", "Severe"}:
            continue

        sev_map = {"Extreme": "red", "Severe": "orange", "Moderate": "yellow", "Minor": "green"}
        severity = sev_map.get(raw_sev, "green")

        area_desc = str(props.get("areaDesc") or "").strip()
        headline = str(props.get("headline") or event_name).strip()
        centroid = _geometry_centroid(feat.get("geometry"))
        if centroid:
            lat, lon = centroid
        else:
            area_loc = _resolve_nws_area(area_desc, headline)
            if not area_loc:
                continue
            lat, lon = area_loc[0], area_loc[1]

        raw_id = str(feat.get("id") or props.get("id") or headline).strip()
        digest = hashlib.sha256(raw_id.encode("utf-8")).hexdigest()[:16]
        eid = f"nws-{digest}"
        if eid in seen_ids:
            continue
        seen_ids.add(eid)

        subcategory = _map_nws_subcategory(event_name)
        desc = _strip_html(props.get("description") or headline)
        events.append(
            _make_event(
                event_id=eid,
                domain="natural",
                subcategory=subcategory,
                title=headline or f"{event_name} - {area_desc}",
                summary=desc,
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=60.0 if severity in {"red", "orange"} else 35.0,
                magnitude_or_metric=f"{event_name} ({raw_sev})",
                population_exposed=0,
                country="United States",
                region="North America",
                source_name="NOAA NWS",
                source_type="official_hazard",
                source_url=str(props.get("@id") or "https://www.weather.gov/"),
                published_at=props.get("sent") or props.get("effective"),
                updated_at=props.get("sent"),
                feed_id="noaa_nws",
            )
        )
    return events


def parse_noaa_nhc_json(data: dict[str, Any]) -> list[HazardEvent]:
    """Normalize NOAA NHC CurrentStorms JSON into canonical HazardEvents."""
    events: list[HazardEvent] = []
    for storm in data.get("activeStorms") or []:
        sid = str(storm.get("id") or storm.get("name") or "").strip()
        lat = _safe_float(storm.get("latitudeNumeric") or storm.get("latitude"))
        lon = _safe_float(storm.get("longitudeNumeric") or storm.get("longitude"))
        if not sid or lat is None or lon is None:
            continue

        wind_kt = _safe_float(storm.get("intensity"), 0.0) or 0.0
        pressure = _safe_float(storm.get("pressure"))
        if wind_kt >= 96:
            severity = "red"
        elif wind_kt >= 64:
            severity = "orange"
        elif wind_kt >= 34:
            severity = "yellow"
        else:
            severity = "green"

        name = str(storm.get("name") or sid).strip()
        classification = str(storm.get("classification") or "TC").strip()
        metric = f"{classification} • {wind_kt:.0f} kt" + (f" • {pressure:.0f} mb" if pressure else "")
        adv = storm.get("publicAdvisory") or {}
        url = str(adv.get("url") or "https://www.nhc.noaa.gov/")
        region = "North America" if lon < -20 else "Asia"

        events.append(
            _make_event(
                event_id=f"nhc-{sid}",
                domain="natural",
                subcategory="cyclone",
                title=f"{name} ({classification})",
                summary=f"Active tropical system tracked by NOAA NHC: {metric}.",
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=280.0,
                magnitude_or_metric=metric,
                population_exposed=0,
                country="Atlantic / Pacific Basin",
                region=region,
                source_name="NOAA NHC",
                source_type="official_hazard",
                source_url=url,
                published_at=storm.get("lastUpdate"),
                feed_id="noaa_nhc",
            )
        )
    return events


def parse_noaa_tsunami_atom(xml_text: str) -> list[HazardEvent]:
    """Normalize NOAA National Tsunami Warning Center Atom XML feed."""
    root = _parse_xml_safe(xml_text)
    events: list[HazardEvent] = []
    for node in root:
        if _local_name(node.tag) != "entry":
            continue
        coords = _extract_xml_coords(node)
        if not coords:
            continue
        title = _child_text(node, "title") or "Tsunami Bulletin"
        raw_summary = ""
        for child in node:
            if _local_name(child.tag) == "summary":
                raw_summary = "".join(child.itertext())
                break
        summary = _SPACE_RE.sub(" ", html.unescape(raw_summary)).strip() or title
        header_part = summary.split("Definition:", 1)[0].lower()
        if "category: information" in header_part or "tsunami is not expected" in header_part:
            severity = "green"
        elif "category: warning" in header_part or "tsunami warning" in header_part:
            severity = "red"
        elif "category: watch" in header_part or "tsunami watch" in header_part:
            severity = "orange"
        elif "category: advisory" in header_part or "tsunami advisory" in header_part:
            severity = "yellow"
        else:
            severity = "green"
        low = summary.lower()

        mag_match = re.search(r"Magnitude:\s*([\d.]+)\s*\(?([A-Za-z]+)?\)?", summary, re.I)
        metric = f"Tsunami {severity.upper()}" + (f" • M {mag_match.group(1)}" if mag_match else "")
        raw_id = _child_text(node, "id") or title
        digest = hashlib.sha256(raw_id.encode("utf-8")).hexdigest()[:14]

        geo_match = _resolve_geo(f"{title} {summary}", allow_country_fallback=True)
        country = geo_match[2] if geo_match else ("United States" if "alaska" in low or "hawaii" in low else "Pacific")
        region = geo_match[3] if geo_match else ("North America" if country == "United States" else "Oceania")

        events.append(
            _make_event(
                event_id=f"tsunami-{digest}",
                domain="natural",
                subcategory="tsunami",
                title=f"Tsunami Bulletin: {title}",
                summary=summary,
                lat=coords[0],
                lon=coords[1],
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=250.0,
                magnitude_or_metric=metric,
                population_exposed=0,
                country=country,
                region=region,
                source_name="NOAA Tsunami",
                source_type="official_hazard",
                source_url=_extract_link(node) or "https://www.tsunami.gov/",
                published_at=_child_text(node, "updated", "published"),
                feed_id="noaa_tsunami",
            )
        )
    return events


def parse_noaa_swpc_json(data: list[dict[str, Any]] | dict[str, Any]) -> list[HazardEvent]:
    """Normalize NOAA SWPC space weather alerts into Boulder-anchored HazardEvents."""
    items = data if isinstance(data, list) else (data.get("alerts") or [])
    events: list[HazardEvent] = []
    seen_codes: set[str] = set()
    for item in items:
        pid = str(item.get("product_id") or "").strip()
        msg = str(item.get("message") or "").strip()
        if not pid or not msg:
            continue

        upper = msg.upper()
        if any(tag in upper for tag in ("G4", "G5", "R4", "R5", "S4", "S5", "EXTREME")):
            severity = "red"
        elif any(tag in upper for tag in ("G3", "R3", "S3", "STRONG", "ALTK07", "ALTK08", "ALTK09")):
            severity = "orange"
        elif any(tag in upper for tag in ("G1", "G2", "R1", "R2", "S1", "S2", "WATCH:", "WARNING:")):
            severity = "yellow"
        else:
            severity = "green"

        if pid in seen_codes and severity == "green":
            continue
        seen_codes.add(pid)

        lines = [ln.strip() for ln in msg.splitlines() if ln.strip()]
        headline = next(
            (ln for ln in lines if ln.startswith(("ALERT:", "WARNING:", "WATCH:", "CONTINUED ALERT:", "SUMMARY:"))),
            lines[0],
        )
        issue_dt = str(item.get("issue_datetime") or "").strip()
        digest = hashlib.sha256(f"{pid}|{issue_dt}|{headline}".encode("utf-8")).hexdigest()[:12]

        events.append(
            _make_event(
                event_id=f"swpc-{pid}-{digest}",
                domain="natural",
                subcategory="space_weather",
                title=f"NOAA SWPC: {headline}",
                summary=" ".join(lines[:6]),
                lat=40.015,
                lon=-105.2705,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=500.0,
                magnitude_or_metric=pid,
                population_exposed=0,
                country="United States",
                region="Global",
                source_name="NOAA SWPC",
                source_type="official_hazard",
                source_url="https://www.swpc.noaa.gov/products/alerts-watches-and-warnings",
                published_at=issue_dt,
                feed_id="noaa_swpc",
            )
        )
        if len(events) >= 15:
            break
    return events


def parse_volcano_rss(xml_text: str) -> list[HazardEvent]:
    """Normalize Smithsonian GVP Weekly Volcanic Activity RSS XML."""
    root = _parse_xml_safe(xml_text)
    events: list[HazardEvent] = []
    for item in root.findall("./channel/item"):
        coords = _extract_xml_coords(item)
        if not coords:
            continue
        title = _child_text(item, "title") or "Volcanic Activity Report"
        desc = _strip_html(_child_text(item, "description")) or title
        low = f"{title} {desc}".lower()

        if "color code was red" in low or "color code red" in low or "alert level was red" in low:
            severity = "red"
        elif "new eruptive activity" in low or "color code orange" in low or "color code was orange" in low:
            severity = "orange"
        elif "yellow" in low or "continuing activity" in low:
            severity = "yellow"
        else:
            severity = "yellow"

        country_match = re.search(r"\(([^)]+)\)", title)
        country = country_match.group(1).strip() if country_match else "Global"
        guid = _child_text(item, "guid") or title
        digest = hashlib.sha256(guid.encode("utf-8")).hexdigest()[:14]

        events.append(
            _make_event(
                event_id=f"gvp-{digest}",
                domain="natural",
                subcategory="volcano",
                title=title,
                summary=desc,
                lat=coords[0],
                lon=coords[1],
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=60.0,
                magnitude_or_metric=f"Volcano Alert {severity.upper()}",
                population_exposed=0,
                country=country,
                region=_infer_region_from_country(country),
                source_name="Smithsonian GVP",
                source_type="official_hazard",
                source_url=_extract_link(item) or guid,
                published_at=_child_text(item, "pubDate"),
                feed_id="volcano_gvp",
            )
        )
    return events


_METEO_RED_RE = re.compile(r"\b(extreme|red)\b", re.IGNORECASE)
_METEO_ORANGE_RE = re.compile(r"\b(severe|orange)\b", re.IGNORECASE)
_METEO_YELLOW_RE = re.compile(r"\b(moderate|yellow)\b", re.IGNORECASE)
_METEO_CAP_SEVERITY_MAP: dict[str, str] = {
    "extreme": "red",
    "severe": "orange",
    "moderate": "yellow",
    "minor": "green",
}


def _map_meteoalarm_subcategory(text: str) -> str:
    low = (text or "").lower()
    if any(k in low for k in ("snow", "ice", "avalanche", "blizzard", "freezing")):
        return "blizzard"
    if any(k in low for k in ("rain", "flood", "coastal")):
        return "flood"
    if any(k in low for k in ("heat", "high-temperature", "cold", "low-temperature", "frost")):
        return "heatwave_cold"
    if any(k in low for k in ("forest-fire", "fire")):
        return "wildfire"
    return "tornado_storm"


def _map_meteoalarm_severity(raw_sev: str, title: str) -> str:
    cap_norm = (raw_sev or "").strip().lower()
    if cap_norm in _METEO_CAP_SEVERITY_MAP:
        return _METEO_CAP_SEVERITY_MAP[cap_norm]
    if _METEO_RED_RE.search(title or ""):
        return "red"
    if _METEO_ORANGE_RE.search(title or ""):
        return "orange"
    if _METEO_YELLOW_RE.search(title or ""):
        return "yellow"
    return "green"


def parse_meteoalarm_rss(xml_text: str) -> list[HazardEvent]:
    """Normalize MeteoAlarm RSS items or CAP Atom entries into HazardEvents."""
    root = _parse_xml_safe(xml_text)
    events: list[HazardEvent] = []
    seen_keys: set[tuple[str, float, float, str, str]] = set()

    # Branch 1: RSS <channel>/<item>
    for item in root.findall("./channel/item"):
        title = _child_text(item, "title")
        desc = _strip_html(_child_text(item, "description"))
        if not title:
            continue
        coords = _extract_xml_coords(item)
        geo = _resolve_geo(f"{title} {desc}", allow_country_fallback=True)
        if not coords and not geo:
            continue
        lat, lon = coords if coords else (geo[0], geo[1])
        country = geo[2] if geo else "Europe"
        severity = _map_meteoalarm_severity("", f"{title} {desc}")
        if "fog" in title.lower() and severity in {"yellow", "green"}:
            continue
        subcategory = _map_meteoalarm_subcategory(f"{title} {desc}")
        dedup_key = (country, round(lat, 2), round(lon, 2), subcategory, severity)
        if dedup_key in seen_keys:
            continue
        seen_keys.add(dedup_key)
        guid = _child_text(item, "guid") or f"{country}|{title}"
        digest = hashlib.sha256(guid.encode("utf-8")).hexdigest()[:14]
        events.append(
            _make_event(
                event_id=f"meteo-{digest}",
                domain="natural",
                subcategory=subcategory,
                title=title,
                summary=desc or title,
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=60.0,
                magnitude_or_metric=f"MeteoAlarm {severity.upper()}",
                population_exposed=0,
                country=country,
                region="Europe",
                source_name="MeteoAlarm",
                source_type="official_hazard",
                source_url=_extract_link(item) or "https://meteoalarm.org/",
                published_at=_child_text(item, "pubDate"),
                feed_id="meteoalarm",
            )
        )

    # Branch 2: CAP Atom <entry>
    for node in root:
        if _local_name(node.tag) != "entry":
            continue
        title = _child_text(node, "title")
        cap_event = _child_text(node, "event")
        cap_sev = _child_text(node, "severity")
        area_desc = _child_text(node, "areaDesc")
        country_hint = ""
        for child in node:
            if _local_name(child.tag) == "link" and child.attrib.get("rel") == "related":
                country_hint = child.attrib.get("title", "")
                break

        coords = _extract_xml_coords(node)
        geo = _resolve_geo(f"{area_desc} {title} {country_hint}", allow_country_fallback=True)
        if not coords and not geo:
            continue
        lat, lon = coords if coords else (geo[0], geo[1])
        country = country_hint or (geo[2] if geo else "Europe")
        severity = _map_meteoalarm_severity(cap_sev, title)
        if ("fog" in cap_event.lower() or "fog warning" in title.lower()) and severity in {"yellow", "green"}:
            continue
        subcategory = _map_meteoalarm_subcategory(f"{cap_event} {title}")

        # Collapse district-level duplicates sharing resolved coordinates, event type, and severity.
        dedup_key = (country, round(lat, 2), round(lon, 2), subcategory, severity)
        if dedup_key in seen_keys:
            continue
        seen_keys.add(dedup_key)

        raw_id = _child_text(node, "identifier", "id") or f"{country}|{area_desc}|{cap_event}"
        digest = hashlib.sha256(raw_id.encode("utf-8")).hexdigest()[:14]
        events.append(
            _make_event(
                event_id=f"meteo-{digest}",
                domain="natural",
                subcategory=subcategory,
                title=title or f"{cap_event} - {area_desc}",
                summary=f"{cap_event} warning ({severity.upper()}) for {area_desc or country}.",
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=60.0,
                magnitude_or_metric=cap_event or f"MeteoAlarm {severity.upper()}",
                population_exposed=0,
                country=country,
                region="Europe",
                source_name="MeteoAlarm",
                source_type="official_hazard",
                source_url=_extract_link(node) or "https://meteoalarm.org/",
                published_at=_child_text(node, "sent", "published", "updated"),
                updated_at=_child_text(node, "updated", "sent"),
                feed_id="meteoalarm",
            )
        )
    return events


_GLIDE_SUBCATEGORY_PREFIXES: dict[str, tuple[str, str]] = {
    "EQ": ("natural", "earthquake"),
    "TS": ("natural", "tsunami"),
    "FL": ("natural", "flood"),
    "FF": ("natural", "flood"),
    "TC": ("natural", "cyclone"),
    "VO": ("natural", "volcano"),
    "WF": ("natural", "wildfire"),
    "DR": ("natural", "drought_landslide"),
    "LS": ("natural", "drought_landslide"),
    "CW": ("natural", "heatwave_cold"),
    "HW": ("natural", "heatwave_cold"),
    "ST": ("natural", "tornado_storm"),
    "EP": ("natural", "epidemic_pandemic"),
    "IN": ("natural", "epidemic_pandemic"),
    "CE": ("non_natural", "humanitarian_displacement"),
    "AC": ("non_natural", "armed_conflict"),
    "OT": ("non_natural", "humanitarian_displacement"),
}

_RELIEFWEB_NON_INCIDENT_RE = re.compile(
    r"\b(announces?\s+(?:new\s+)?funding|news\s+release|remarks\s+of|pledges?|funding\s+to\s+strengthen|donor\s+conference|press\s+briefing)\b",
    re.IGNORECASE,
)


def _match_natural_keywords(text: str) -> str | None:
    low = (text or "").lower()
    if "tsunami" in low:
        return "tsunami"
    if any(k in low for k in ("earthquake", "seismic")):
        return "earthquake"
    if any(
        k in low
        for k in (
            "epidemic",
            "pandemic",
            "cholera",
            "ebola",
            "marburg",
            "mpox",
            "dengue",
            "measles",
            "polio",
            "yellow fever",
            "lassa fever",
            "meningitis",
            "disease outbreak",
        )
    ):
        return "epidemic_pandemic"
    if any(k in low for k in ("famine", "food insecurity", "acute malnutrition", "food crisis")):
        return "famine_food_crisis"
    if any(k in low for k in ("dust storm", "sandstorm", "toxic smog", "air quality")):
        return "air_quality_haze"
    if any(k in low for k in ("flood", "flash flood", "inundation")):
        return "flood"
    if any(k in low for k in ("cyclone", "typhoon", "hurricane", "tropical storm")):
        return "cyclone"
    if any(k in low for k in ("volcano", "volcanic", "eruption")):
        return "volcano"
    if any(k in low for k in ("wildfire", "bushfire", "forest fire")):
        return "wildfire"
    if any(k in low for k in ("drought", "landslide", "mudslide", "avalanche")):
        return "drought_landslide"
    if any(k in low for k in ("heatwave", "heat wave", "cold wave")):
        return "heatwave_cold"
    if any(k in low for k in ("tornado", "severe storm")):
        return "tornado_storm"
    if any(k in low for k in ("blizzard", "winter storm", "snow")):
        return "blizzard"
    return None


def _map_reliefweb_category(title: str, summary: str, glide_id: str = "") -> tuple[str, str] | None:
    if _RELIEFWEB_NON_INCIDENT_RE.search(f"{title} {summary}"):
        return None
    if glide_id:
        prefix = glide_id.split("-", 1)[0].upper()
        if prefix in _GLIDE_SUBCATEGORY_PREFIXES:
            return _GLIDE_SUBCATEGORY_PREFIXES[prefix]

    title_nat = _match_natural_keywords(title)
    if title_nat:
        return "natural", title_nat

    # Match non-natural or biological/famine crisis signals when not a funding release.
    cls = classify_crisis_article(title, summary)
    if cls:
        return cls[0], cls[1]

    if glide_id:
        body_nat = _match_natural_keywords(summary)
        if body_nat:
            return "natural", body_nat
    return None


def parse_reliefweb_rss(xml_text: str, *, feed_id: str = "reliefweb") -> list[HazardEvent]:
    """Normalize ReliefWeb UN OCHA RSS disasters/updates into HazardEvents."""
    root = _parse_xml_safe(xml_text)
    events: list[HazardEvent] = []
    for item in root.findall("./channel/item"):
        title = _child_text(item, "title")
        raw_desc = _child_text(item, "description")
        if not title:
            continue

        country_match = re.search(
            r"(?:Affected\s+countr(?:y|ies)|Countr(?:y|ies)):\s*([^<;\n]+)",
            raw_desc,
            re.I,
        )
        glide_match = re.search(r"Glide:\s*([A-Z0-9-]+)", raw_desc, re.I)
        country_tag = country_match.group(1).split(",")[0].strip() if country_match else ""
        glide_id = glide_match.group(1).strip() if glide_match else ""
        clean_desc = _strip_html(raw_desc) or title

        mapped = _map_reliefweb_category(title, clean_desc, glide_id=glide_id)
        if not mapped:
            continue
        domain, subcategory = mapped

        title_geo = _resolve_geo(title, allow_country_fallback=True)
        geo = title_geo or _resolve_geo(f"{country_tag} {clean_desc}", allow_country_fallback=True)
        if not geo:
            continue
        lat, lon, resolved_country, region = geo
        country = resolved_country if title_geo else (country_tag or resolved_country)

        severity = (
            "orange"
            if any(
                k in f"{title} {clean_desc}".lower()
                for k in ("severe", "emergency", "flash flood", "cyclone", "earthquake")
            )
            else "yellow"
        )
        guid = _child_text(item, "guid") or title
        digest = hashlib.sha256(guid.encode("utf-8")).hexdigest()[:14]

        events.append(
            _make_event(
                event_id=f"rw-{digest}",
                domain=domain,
                subcategory=subcategory,
                title=title,
                summary=clean_desc,
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=80.0,
                magnitude_or_metric=glide_id or "UN OCHA ReliefWeb",
                population_exposed=0,
                country=country,
                region=region,
                source_name="ReliefWeb UN OCHA",
                source_type="news_rss",
                source_url=_extract_link(item) or guid,
                glide_id=glide_id,
                published_at=_child_text(item, "pubDate"),
                feed_id=feed_id,
            )
        )
    return events


def parse_cyber_feeds(
    cloudflare_data: dict[str, Any] | None = None,
    cisa_kev_data: dict[str, Any] | None = None,
    *,
    kev_limit: int = 10,
) -> list[HazardEvent]:
    """Normalize Cloudflare Status incidents and CISA KEV advisories."""
    events: list[HazardEvent] = []
    cutoff = datetime.now(timezone.utc) - timedelta(days=7)

    if cloudflare_data:
        incidents = list(cloudflare_data.get("incidents") or [])
        impact_map = {"critical": "red", "major": "orange", "minor": "yellow", "none": "green"}
        for inc in incidents:
            resolved_at = inc.get("resolved_at")
            updated_iso = _parse_datetime_iso(inc.get("updated_at") or inc.get("created_at"))
            try:
                upd_dt = datetime.fromisoformat(updated_iso.replace("Z", "+00:00"))
            except ValueError:
                upd_dt = datetime.now(timezone.utc)
            if resolved_at is not None and upd_dt < cutoff:
                continue

            name = str(inc.get("name") or "Cloudflare Service Incident").strip()
            impact = str(inc.get("impact") or "minor").strip().lower()
            severity = impact_map.get(impact, "yellow")
            geo = _resolve_geo(name, allow_country_fallback=True)
            lat, lon, country, region = geo if geo else (37.7749, -122.4194, "United States", "Global")
            updates = inc.get("incident_updates") or []
            body = str(updates[0].get("body") if updates else name).strip()

            events.append(
                _make_event(
                    event_id=f"cf-{inc.get('id') or hashlib.sha256(name.encode()).hexdigest()[:12]}",
                    domain="non_natural",
                    subcategory="cyber_telecom",
                    title=f"Cloudflare: {name}",
                    summary=body,
                    lat=lat,
                    lon=lon,
                    severity=severity,
                    severity_score=_SEVERITY_BASE_SCORE[severity],
                    radius_km=50.0,
                    magnitude_or_metric=f"Impact: {impact.title()} ({inc.get('status', 'active')})",
                    population_exposed=0,
                    country=country,
                    region=region,
                    source_name="Cloudflare Status",
                    source_type="cyber_advisory",
                    source_url=str(inc.get("shortlink") or CLOUDFLARE_STATUS_URL),
                    published_at=inc.get("created_at") or updated_iso,
                    updated_at=updated_iso,
                    feed_id="cloudflare_status",
                )
            )

    if cisa_kev_data:
        vulns = list(cisa_kev_data.get("vulnerabilities") or [])
        vulns.sort(key=lambda v: str(v.get("dateAdded") or ""), reverse=True)
        for vuln in vulns[:kev_limit]:
            cve = str(vuln.get("cveID") or "").strip()
            if not cve:
                continue
            vendor = str(vuln.get("vendorProject") or "").strip()
            product = str(vuln.get("product") or "").strip()
            vname = str(vuln.get("vulnerabilityName") or f"{vendor} {product} Vulnerability").strip()
            desc = str(vuln.get("shortDescription") or vname).strip()
            ransomware = str(vuln.get("knownRansomwareCampaignUse") or "").strip().lower()
            severity = "orange" if ransomware == "known" else "yellow"
            events.append(
                _make_event(
                    event_id=f"cisa-{cve}",
                    domain="non_natural",
                    subcategory="cyber_telecom",
                    title=f"CISA KEV {cve}: {vname}",
                    summary=desc,
                    lat=38.9072,
                    lon=-77.0369,
                    severity=severity,
                    severity_score=_SEVERITY_BASE_SCORE[severity],
                    radius_km=40.0,
                    magnitude_or_metric=f"{cve} • {vendor} {product}".strip(),
                    population_exposed=0,
                    country="United States",
                    region="North America",
                    source_name="CISA KEV",
                    source_type="cyber_advisory",
                    source_url="https://www.cisa.gov/known-exploited-vulnerabilities-catalog",
                    published_at=vuln.get("dateAdded"),
                    feed_id="cisa_kev",
                )
            )
    return events


def _news_dedup_hash(title: str) -> str:
    normalized = _NON_ALNUM_RE.sub(" ", (title or "").lower()).strip()
    return hashlib.sha256(normalized.encode("utf-8")).hexdigest()


def parse_news_rss(
    xml_text: str,
    *,
    source_name: str = "Global News RSS",
    feed_id: str = "news_rss",
    seen_hashes: set[str] | None = None,
) -> list[HazardEvent]:
    """Filter global news RSS items into verified, geolocated, non-siren Non-Natural events."""
    root = _parse_xml_safe(xml_text)
    events: list[HazardEvent] = []
    local_seen = seen_hashes if seen_hashes is not None else set()

    items = list(root.findall("./channel/item"))
    if not items:
        items = [node for node in root if _local_name(node.tag) == "entry"]

    for item in items:
        title = _child_text(item, "title")
        raw_desc = _child_text(item, "description", "summary")
        summary = _strip_html(raw_desc) or title
        if not title:
            continue

        classification = classify_crisis_article(title, summary)
        if classification is None:
            continue
        domain, subcategory, severity = classification

        geo = _resolve_geo(f"{title} {summary}", allow_country_fallback=True)
        if not geo:
            continue
        lat, lon, country, region = geo

        title_hash = _news_dedup_hash(title)
        pub_iso = _parse_datetime_iso(_child_text(item, "pubDate", "updated", "published"))
        semantic_key = hashlib.sha256(
            f"{subcategory}|{country}|{round(lat, 2)}|{round(lon, 2)}|{pub_iso[:10]}".encode("utf-8")
        ).hexdigest()

        if title_hash in local_seen or semantic_key in local_seen:
            continue
        local_seen.add(title_hash)
        local_seen.add(semantic_key)

        events.append(
            _make_event(
                event_id=f"news-{title_hash[:16]}",
                domain=domain,
                subcategory=subcategory,
                title=title,
                summary=summary,
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=45.0,
                magnitude_or_metric=f"{source_name} Report",
                population_exposed=0,
                country=country,
                region=region,
                source_name=source_name,
                source_type="news_rss",
                source_url=_extract_link(item),
                published_at=pub_iso,
                feed_id=feed_id,
            )
        )
    return events


def parse_who_don_json(data: dict[str, Any]) -> list[HazardEvent]:
    """Normalize WHO Disease Outbreak News JSON API items into epidemic/pandemic HazardEvents."""
    events: list[HazardEvent] = []
    seen_ids: set[str] = set()
    for item in data.get("value") or []:
        title = str(item.get("Title") or "").strip()
        if not title:
            continue
        raw_url_name = str(item.get("UrlName") or "").strip()
        url_name = raw_url_name or str(item.get("Id") or title).strip()
        summary = _strip_html(str(item.get("Overview") or item.get("Summary") or title)) or title
        pub_at = str(item.get("PublicationDate") or item.get("LastModified") or "")
        upd_at = str(item.get("LastModified") or pub_at)

        geo = _resolve_geo(title, allow_country_fallback=True)
        if geo:
            lat, lon, country, region = geo
        elif "global" in title.lower() or "multi-country" in title.lower():
            lat, lon, country, region = 46.2044, 6.1432, "Global", "Global"
        else:
            continue

        low = f"{title} {summary}".lower()
        if any(
            k in low
            for k in ("pandemic", "pheic", "ebola", "marburg", "h5n1", "lassa", "plague", "nipah", "cholera")
        ):
            severity = "red"
        else:
            severity = "orange"

        digest = hashlib.sha256(url_name.encode("utf-8")).hexdigest()[:14]
        eid = f"who-don-{digest}"
        if eid in seen_ids:
            continue
        seen_ids.add(eid)

        source_url = (
            f"https://www.who.int/emergencies/disease-outbreak-news/item/{raw_url_name}"
            if raw_url_name and not raw_url_name.startswith("http")
            else "https://www.who.int/emergencies/disease-outbreak-news"
        )

        events.append(
            _make_event(
                event_id=eid,
                domain="natural",
                subcategory="epidemic_pandemic",
                title=title,
                summary=summary[:420],
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=120.0,
                magnitude_or_metric="WHO Outbreak Alert",
                population_exposed=0,
                country=country,
                region=region,
                source_name="WHO Disease Outbreak News",
                source_type="health_advisory",
                source_url=source_url,
                published_at=pub_at,
                updated_at=upd_at,
                feed_id="who_don",
            )
        )
    return events


def parse_cdc_travel_health_rss(xml_text: str) -> list[HazardEvent]:
    """Normalize CDC Travel Health Notices RSS into epidemic/pandemic HazardEvents."""
    root = _parse_xml_safe(xml_text)
    events: list[HazardEvent] = []
    seen_ids: set[str] = set()
    for item in root.findall("./channel/item"):
        title = _child_text(item, "title")
        if not title:
            continue
        desc = _strip_html(_child_text(item, "description")) or title
        low = title.lower()
        if "level 4" in low or "level 3" in low:
            severity = "red"
            level_label = "CDC Level 3-4 Outbreak"
        elif "level 2" in low:
            severity = "orange"
            level_label = "CDC Level 2 Alert"
        else:
            severity = "yellow"
            level_label = "CDC Level 1 Watch"

        geo = _resolve_geo(f"{title} {desc}", allow_country_fallback=True)
        if not geo:
            if "global" in low:
                lat, lon, country, region = 33.7490, -84.3880, "Global", "Global"
            else:
                continue
        else:
            lat, lon, country, region = geo

        link = _extract_link(item) or "https://wwwnc.cdc.gov/travel/notices"
        digest = hashlib.sha256(f"{title}|{link}".encode("utf-8")).hexdigest()[:14]
        eid = f"cdc-thn-{digest}"
        if eid in seen_ids:
            continue
        seen_ids.add(eid)

        events.append(
            _make_event(
                event_id=eid,
                domain="natural",
                subcategory="epidemic_pandemic",
                title=title,
                summary=desc[:420],
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=100.0,
                magnitude_or_metric=level_label,
                population_exposed=0,
                country=country,
                region=region,
                source_name="CDC Travel Health",
                source_type="health_advisory",
                source_url=link,
                published_at=_child_text(item, "pubDate"),
                feed_id="cdc_travel_health",
            )
        )
    return events


def parse_state_dept_advisories_rss(xml_text: str) -> list[HazardEvent]:
    """Normalize US Dept of State Level 3 & Level 4 Travel Advisories into security/conflict HazardEvents."""
    root = _parse_xml_safe(xml_text)
    events: list[HazardEvent] = []
    seen_ids: set[str] = set()
    for item in root.findall("./channel/item"):
        title = _child_text(item, "title")
        if not title:
            continue
        if "Level 4" in title:
            severity = "red"
            level_label = "Level 4: Do Not Travel"
        elif "Level 3" in title:
            severity = "orange"
            level_label = "Level 3: Reconsider Travel"
        else:
            continue

        desc = _strip_html(_child_text(item, "description")) or title
        country_part = title.split(" - Level", 1)[0].strip()
        geo = _resolve_geo(country_part, allow_country_fallback=True)
        if not geo:
            continue
        lat, lon, country, region = geo

        low = f"{title} {desc}".lower()
        if any(k in low for k in ("civil war", "coup", "insurg", "militia", "internal conflict")):
            subcategory = "civil_war"
        elif any(k in low for k in ("armed conflict", "war", "invasion", "missile", "airstrike", "artillery", "landmine")):
            subcategory = "armed_conflict"
        elif any(k in low for k in ("terrorism", "terrorist", "kidnapping", "hostage", "wrongful detention")):
            subcategory = "terrorism_security"
        else:
            subcategory = "civil_unrest"

        link = _extract_link(item) or "https://travel.state.gov/"
        digest = hashlib.sha256(f"{country_part}|{level_label}".encode("utf-8")).hexdigest()[:14]
        eid = f"state-ta-{digest}"
        if eid in seen_ids:
            continue
        seen_ids.add(eid)

        events.append(
            _make_event(
                event_id=eid,
                domain="non_natural",
                subcategory=subcategory,
                title=title,
                summary=desc[:420],
                lat=lat,
                lon=lon,
                severity=severity,
                severity_score=_SEVERITY_BASE_SCORE[severity],
                radius_km=150.0 if severity == "red" else 100.0,
                magnitude_or_metric=level_label,
                population_exposed=0,
                country=country,
                region=region,
                source_name="US State Dept",
                source_type="security_advisory",
                source_url=link,
                published_at=_child_text(item, "pubDate"),
                feed_id="state_dept_advisories",
            )
        )
    return events


async def _run_feed(
    feed_id: str,
    name: str,
    source_type: str,
    url: str,
    fetcher: Any,
) -> tuple[list[HazardEvent], FeedStatus]:
    started = time.perf_counter()
    now_iso = _utc_now_iso()
    try:
        events: list[HazardEvent] = await fetcher()
        latency_ms = (time.perf_counter() - started) * 1000.0
        return (
            events,
            FeedStatus(
                feed_id=feed_id,
                name=name,
                source_type=source_type,
                url=url,
                status="OK",
                event_count=len(events),
                cached_count=0,
                latency_ms=latency_ms,
                last_sync=now_iso,
                last_success=now_iso,
                error="",
            ),
        )
    except Exception as exc:
        latency_ms = (time.perf_counter() - started) * 1000.0
        return (
            [],
            FeedStatus(
                feed_id=feed_id,
                name=name,
                source_type=source_type,
                url=url,
                status="ERROR",
                event_count=0,
                cached_count=0,
                latency_ms=latency_ms,
                last_sync=now_iso,
                last_success="",
                error=f"{type(exc).__name__}: {exc}"[:300],
            ),
        )


async def sync_all_feeds(
    client: httpx.AsyncClient | None = None,
    *,
    store: HazardStore | None = None,
) -> tuple[list[HazardEvent], list[FeedStatus]]:
    """Concurrently poll all 23 verified commercial-safe feeds with resilient isolation."""
    owns_client = client is None
    if client is None:
        client = httpx.AsyncClient(headers=DEFAULT_HEADERS, timeout=20.0, follow_redirects=True)

    async def _get_json(url: str) -> Any:
        resp = await client.get(url, headers=DEFAULT_HEADERS)
        resp.raise_for_status()
        return resp.json()

    async def _get_text(url: str) -> str:
        resp = await client.get(url, headers=DEFAULT_HEADERS)
        resp.raise_for_status()
        return resp.text

    async def fetch_usgs() -> list[HazardEvent]:
        day_data = await _get_json(USGS_DAY_URL)
        merged: dict[str, HazardEvent] = {ev.id: ev for ev in parse_usgs_geojson(day_data)}
        try:
            sig_data = await _get_json(USGS_SIG_URL)
            for ev in parse_usgs_geojson(sig_data):
                merged[ev.id] = ev
        except Exception:
            pass
        return list(merged.values())

    async def fetch_gdacs() -> list[HazardEvent]:
        geo_events: list[HazardEvent] = []
        rss_events: list[HazardEvent] = []
        geo_err: Exception | None = None
        rss_err: Exception | None = None

        async def _load_geo() -> None:
            nonlocal geo_events, geo_err
            try:
                geo_events = parse_gdacs_geojson(await _get_json(GDACS_API_URL))
            except Exception as exc:
                geo_err = exc

        async def _load_rss() -> None:
            nonlocal rss_events, rss_err
            try:
                rss_events = parse_gdacs_rss(await _get_text(GDACS_RSS_URL))
            except Exception as exc:
                rss_err = exc

        await asyncio.gather(_load_geo(), _load_rss())
        if not geo_events and not rss_events:
            if geo_err is not None:
                raise geo_err
            if rss_err is not None:
                raise rss_err
        return merge_gdacs_events(geo_events, rss_events)

    async def fetch_eonet() -> list[HazardEvent]:
        primary_data = await _get_json(NASA_EONET_URL)
        merged: dict[str, HazardEvent] = {}
        try:
            priority_data = await _get_json(NASA_EONET_PRIORITY_URL)
            for ev in parse_eonet_json(priority_data):
                merged[ev.id] = ev
        except Exception:
            pass
        for ev in parse_eonet_json(primary_data):
            merged.setdefault(ev.id, ev)
        return list(merged.values())

    async def fetch_nws() -> list[HazardEvent]:
        return parse_noaa_nws_geojson(await _get_json(NOAA_NWS_URL))

    async def fetch_nhc() -> list[HazardEvent]:
        return parse_noaa_nhc_json(await _get_json(NOAA_NHC_URL))

    async def fetch_tsunami() -> list[HazardEvent]:
        return parse_noaa_tsunami_atom(await _get_text(NOAA_TSUNAMI_URL))

    async def fetch_swpc() -> list[HazardEvent]:
        return parse_noaa_swpc_json(await _get_json(NOAA_SWPC_URL))

    async def fetch_gvp() -> list[HazardEvent]:
        return parse_volcano_rss(await _get_text(SMITHSONIAN_GVP_URL))

    async def fetch_meteoalarm() -> list[HazardEvent]:
        base_text = await _get_text(METEOALARM_RSS_URL)
        events = parse_meteoalarm_rss(base_text)
        if not events and "deprecated" in base_text.lower():
            # MeteoAlarm retired the legacy combined RSS in favor of per-country Atom feeds.
            country_results = await asyncio.gather(
                *(_get_text(u) for u in METEOALARM_COUNTRY_ATOM_URLS),
                return_exceptions=True,
            )
            seen_ids: set[str] = set()
            succeeded_feeds = 0
            last_error: BaseException | None = None
            for res in country_results:
                if isinstance(res, BaseException):
                    last_error = res
                    continue
                try:
                    parsed = parse_meteoalarm_rss(res)
                except Exception as exc:
                    last_error = exc
                    continue
                succeeded_feeds += 1
                for ev in parsed:
                    if ev.id not in seen_ids:
                        seen_ids.add(ev.id)
                        events.append(ev)
            if succeeded_feeds == 0:
                raise RuntimeError(
                    f"All MeteoAlarm country Atom feeds failed (last error: {last_error})"
                )
        return events

    async def fetch_reliefweb() -> list[HazardEvent]:
        dis_text = await _get_text(RELIEFWEB_DISASTERS_URL)
        merged: dict[str, HazardEvent] = {
            ev.id: ev for ev in parse_reliefweb_rss(dis_text, feed_id="reliefweb")
        }
        try:
            upd_text = await _get_text(RELIEFWEB_UPDATES_URL)
            for ev in parse_reliefweb_rss(upd_text, feed_id="reliefweb"):
                merged.setdefault(ev.id, ev)
        except Exception:
            pass
        return list(merged.values())

    async def fetch_cloudflare() -> list[HazardEvent]:
        return parse_cyber_feeds(cloudflare_data=await _get_json(CLOUDFLARE_STATUS_URL))

    async def fetch_cisa_kev() -> list[HazardEvent]:
        return parse_cyber_feeds(cisa_kev_data=await _get_json(CISA_KEV_URL))

    async def fetch_who_don() -> list[HazardEvent]:
        return parse_who_don_json(await _get_json(WHO_DON_API_URL))

    async def fetch_cdc_travel() -> list[HazardEvent]:
        return parse_cdc_travel_health_rss(await _get_text(CDC_TRAVEL_HEALTH_RSS_URL))

    async def fetch_state_dept() -> list[HazardEvent]:
        return parse_state_dept_advisories_rss(await _get_text(STATE_DEPT_ADVISORIES_RSS_URL))

    async def fetch_news(feed_id: str, name: str, url: str) -> list[HazardEvent]:
        return parse_news_rss(await _get_text(url), source_name=name, feed_id=feed_id)

    news_dedup_feeds = {
        "bbc_world",
        "bbc_business",
        "al_jazeera",
        "sky_news",
        "sky_business",
        "cnbc_economy",
        "un_peace_security",
        "un_health",
    }

    try:
        tasks = [
            _run_feed("usgs", "USGS Earthquakes", "official_hazard", USGS_DAY_URL, fetch_usgs),
            _run_feed("gdacs", "GDACS Multi-Hazard", "official_hazard", GDACS_API_URL, fetch_gdacs),
            _run_feed("nasa_eonet", "NASA EONET v3", "official_hazard", NASA_EONET_URL, fetch_eonet),
            _run_feed("noaa_nws", "NOAA NWS Active Alerts", "official_hazard", NOAA_NWS_URL, fetch_nws),
            _run_feed("noaa_nhc", "NOAA NHC Cyclones", "official_hazard", NOAA_NHC_URL, fetch_nhc),
            _run_feed("noaa_tsunami", "NOAA Tsunami Center", "official_hazard", NOAA_TSUNAMI_URL, fetch_tsunami),
            _run_feed("noaa_swpc", "NOAA Space Weather", "official_hazard", NOAA_SWPC_URL, fetch_swpc),
            _run_feed("volcano_gvp", "Smithsonian GVP Volcanoes", "official_hazard", SMITHSONIAN_GVP_URL, fetch_gvp),
            _run_feed("meteoalarm", "MeteoAlarm Europe", "official_hazard", METEOALARM_RSS_URL, fetch_meteoalarm),
            _run_feed("who_don", "WHO Disease Outbreak News", "health_advisory", WHO_DON_API_URL, fetch_who_don),
            _run_feed("cdc_travel_health", "CDC Travel Health Notices", "health_advisory", CDC_TRAVEL_HEALTH_RSS_URL, fetch_cdc_travel),
            _run_feed("state_dept_advisories", "US State Dept Advisories", "security_advisory", STATE_DEPT_ADVISORIES_RSS_URL, fetch_state_dept),
            _run_feed("reliefweb", "ReliefWeb UN OCHA", "news_rss", RELIEFWEB_DISASTERS_URL, fetch_reliefweb),
            _run_feed("cloudflare_status", "Cloudflare Status", "cyber_advisory", CLOUDFLARE_STATUS_URL, fetch_cloudflare),
            _run_feed("cisa_kev", "CISA KEV Advisories", "cyber_advisory", CISA_KEV_URL, fetch_cisa_kev),
            _run_feed(
                "un_peace_security",
                "UN Peace & Security",
                "news_rss",
                UN_PEACE_SECURITY_RSS_URL,
                lambda: fetch_news("un_peace_security", "UN Peace & Security", UN_PEACE_SECURITY_RSS_URL),
            ),
            _run_feed(
                "un_health",
                "UN Health",
                "news_rss",
                UN_HEALTH_RSS_URL,
                lambda: fetch_news("un_health", "UN Health", UN_HEALTH_RSS_URL),
            ),
            _run_feed(
                "bbc_world",
                "BBC World",
                "news_rss",
                BBC_WORLD_RSS_URL,
                lambda: fetch_news("bbc_world", "BBC World", BBC_WORLD_RSS_URL),
            ),
            _run_feed(
                "bbc_business",
                "BBC Business",
                "news_rss",
                BBC_BUSINESS_RSS_URL,
                lambda: fetch_news("bbc_business", "BBC Business", BBC_BUSINESS_RSS_URL),
            ),
            _run_feed(
                "al_jazeera",
                "Al Jazeera",
                "news_rss",
                AL_JAZEERA_RSS_URL,
                lambda: fetch_news("al_jazeera", "Al Jazeera", AL_JAZEERA_RSS_URL),
            ),
            _run_feed(
                "sky_news",
                "Sky News",
                "news_rss",
                SKY_NEWS_RSS_URL,
                lambda: fetch_news("sky_news", "Sky News", SKY_NEWS_RSS_URL),
            ),
            _run_feed(
                "sky_business",
                "Sky Business",
                "news_rss",
                SKY_BUSINESS_RSS_URL,
                lambda: fetch_news("sky_business", "Sky Business", SKY_BUSINESS_RSS_URL),
            ),
            _run_feed(
                "cnbc_economy",
                "CNBC Economy",
                "news_rss",
                CNBC_ECONOMY_RSS_URL,
                lambda: fetch_news("cnbc_economy", "CNBC Economy", CNBC_ECONOMY_RSS_URL),
            ),
        ]
        results = await asyncio.gather(*tasks)

        all_events: list[HazardEvent] = []
        statuses: list[FeedStatus] = []
        news_seen: set[str] = set()
        for feed_events, status in results:
            if status.feed_id in news_dedup_feeds and status.status == "OK":
                deduped: list[HazardEvent] = []
                for ev in feed_events:
                    t_hash = _news_dedup_hash(ev.title)
                    sem_key = hashlib.sha256(
                        f"{ev.subcategory}|{ev.country}|{round(ev.lat, 2)}|{round(ev.lon, 2)}|{ev.published_at[:10]}".encode(
                            "utf-8"
                        )
                    ).hexdigest()
                    if t_hash in news_seen or sem_key in news_seen:
                        continue
                    news_seen.add(t_hash)
                    news_seen.add(sem_key)
                    deduped.append(ev)
                status.event_count = len(deduped)
                all_events.extend(deduped)
            else:
                all_events.extend(feed_events)
            statuses.append(status)

        all_events = reconcile_glide_cross_references(all_events)

        if store is not None:
            store.upsert_events(all_events, statuses)

        return all_events, statuses
    finally:
        if owns_client:
            await client.aclose()
