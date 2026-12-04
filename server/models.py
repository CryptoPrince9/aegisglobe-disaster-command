"""Canonical Pydantic-compatible dataclasses for AegisGlobe hazards and feed telemetry."""

from __future__ import annotations

import math
from dataclasses import asdict, dataclass
from typing import Any

from server.taxonomy import NATURAL_CATEGORIES, NON_NATURAL_CATEGORIES, is_siren_eligible

ALL_SUBCATEGORIES: dict[str, dict] = {**NATURAL_CATEGORIES, **NON_NATURAL_CATEGORIES}
VALID_DOMAINS: frozenset[str] = frozenset({"natural", "non_natural"})
VALID_SEVERITIES: frozenset[str] = frozenset({"red", "orange", "yellow", "green"})
VALID_PROVENANCES: frozenset[str] = frozenset({"LIVE", "CACHED"})
VALID_SOURCE_TYPES: frozenset[str] = frozenset(
    {"official_hazard", "news_rss", "cyber_advisory", "health_advisory", "security_advisory"}
)

_SOURCE_NAME_TO_FEED_ID: dict[str, str] = {
    "usgs": "usgs",
    "gdacs": "gdacs",
    "nasa eonet": "nasa_eonet",
    "eonet": "nasa_eonet",
    "noaa nws": "noaa_nws",
    "nws": "noaa_nws",
    "noaa nhc": "noaa_nhc",
    "nhc": "noaa_nhc",
    "noaa tsunami": "noaa_tsunami",
    "tsunami": "noaa_tsunami",
    "noaa swpc": "noaa_swpc",
    "swpc": "noaa_swpc",
    "smithsonian gvp": "volcano_gvp",
    "gvp": "volcano_gvp",
    "meteoalarm": "meteoalarm",
    "reliefweb": "reliefweb",
    "reliefweb un ocha": "reliefweb",
    "cloudflare status": "cloudflare_status",
    "cloudflare": "cloudflare_status",
    "cisa kev": "cisa_kev",
    "cisa": "cisa_kev",
    "bbc world": "bbc_world",
    "bbc": "bbc_world",
    "bbc business": "bbc_business",
    "al jazeera": "al_jazeera",
    "sky news": "sky_news",
    "sky business": "sky_business",
    "cnbc economy": "cnbc_economy",
    "who don": "who_don",
    "who disease outbreak news": "who_don",
    "cdc travel health": "cdc_travel_health",
    "us state dept": "state_dept_advisories",
    "us state dept travel advisories": "state_dept_advisories",
    "un peace & security": "un_peace_security",
    "un health": "un_health",
}


def infer_feed_id(source_name: str) -> str:
    """Infer a stable feed_id from a human-readable source_name."""
    norm = (source_name or "").strip().lower()
    if norm in _SOURCE_NAME_TO_FEED_ID:
        return _SOURCE_NAME_TO_FEED_ID[norm]
    for prefix, feed_id in _SOURCE_NAME_TO_FEED_ID.items():
        if norm.startswith(prefix):
            return feed_id
    return norm.replace(" ", "_") or "unknown"


def category_label_for(domain: str, subcategory: str) -> str:
    """Return canonical display label for a hazard subcategory."""
    meta = ALL_SUBCATEGORIES.get(subcategory)
    if meta:
        return str(meta["label"])
    return "Natural Hazard" if domain == "natural" else "Non-Natural Hazard"


def _normalize_lon(lon: float) -> float:
    if lon > 180.0 or lon < -180.0:
        lon = ((lon + 180.0) % 360.0) - 180.0
    return round(lon, 5)


@dataclass
class HazardEvent:
    """Canonical multi-feed disaster and critical infrastructure hazard record."""

    id: str
    domain: str
    category: str
    subcategory: str
    title: str
    summary: str
    lat: float
    lon: float
    severity: str
    severity_score: int
    radius_km: float
    magnitude_or_metric: str
    population_exposed: int
    country: str
    region: str
    source_name: str
    source_type: str
    source_url: str
    glide_id: str
    published_at: str
    updated_at: str
    provenance: str = "LIVE"
    siren_eligible: bool | None = None
    feed_id: str = ""

    def __post_init__(self) -> None:
        self.id = str(self.id).strip()
        if not self.id:
            raise ValueError("HazardEvent.id cannot be empty")

        self.subcategory = str(self.subcategory).strip().lower()
        if self.subcategory not in ALL_SUBCATEGORIES:
            raise ValueError(f"Unsupported subcategory: {self.subcategory!r}")

        expected_domain = str(ALL_SUBCATEGORIES[self.subcategory]["group"])
        norm_domain = (self.domain or expected_domain).strip().lower()
        if norm_domain not in VALID_DOMAINS:
            raise ValueError(f"Invalid domain: {self.domain!r}")
        self.domain = norm_domain

        if not self.category:
            self.category = category_label_for(self.domain, self.subcategory)

        self.title = str(self.title or "").strip() or self.category
        self.summary = str(self.summary or "").strip()

        lat_f = float(self.lat)
        lon_f = float(self.lon)
        if not (math.isfinite(lat_f) and math.isfinite(lon_f)):
            raise ValueError(f"Non-finite coordinates: lat={self.lat}, lon={self.lon}")
        self.lat = round(max(-90.0, min(90.0, lat_f)), 5)
        self.lon = _normalize_lon(lon_f)

        norm_sev = str(self.severity or "green").strip().lower()
        self.severity = norm_sev if norm_sev in VALID_SEVERITIES else "green"
        self.severity_score = max(0, min(100, int(self.severity_score)))
        self.radius_km = max(1.0, round(float(self.radius_km or 25.0), 2))
        self.magnitude_or_metric = str(self.magnitude_or_metric or "").strip()
        self.population_exposed = max(0, int(self.population_exposed or 0))
        self.country = str(self.country or "Global").strip()
        self.region = str(self.region or "Global").strip()
        self.source_name = str(self.source_name or "Unknown").strip()
        self.source_type = str(self.source_type or "news_rss").strip().lower()
        self.source_url = str(self.source_url or "").strip()
        self.glide_id = str(self.glide_id or "").strip()
        self.published_at = str(self.published_at or "").strip()
        self.updated_at = str(self.updated_at or self.published_at).strip()

        norm_prov = str(self.provenance or "LIVE").strip().upper()
        self.provenance = norm_prov if norm_prov in VALID_PROVENANCES else "LIVE"

        policy_siren = is_siren_eligible(self.source_type, self.severity)
        if self.siren_eligible is None:
            self.siren_eligible = policy_siren
        else:
            self.siren_eligible = bool(self.siren_eligible) and policy_siren

        self.feed_id = str(self.feed_id or "").strip() or infer_feed_id(self.source_name)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> HazardEvent:
        return cls(
            id=str(data["id"]),
            domain=str(data.get("domain", "")),
            category=str(data.get("category", "")),
            subcategory=str(data["subcategory"]),
            title=str(data.get("title", "")),
            summary=str(data.get("summary", "")),
            lat=float(data["lat"]),
            lon=float(data["lon"]),
            severity=str(data.get("severity", "green")),
            severity_score=int(data.get("severity_score", 25)),
            radius_km=float(data.get("radius_km", 25.0)),
            magnitude_or_metric=str(data.get("magnitude_or_metric", "")),
            population_exposed=int(data.get("population_exposed", 0)),
            country=str(data.get("country", "Global")),
            region=str(data.get("region", "Global")),
            source_name=str(data.get("source_name", "Unknown")),
            source_type=str(data.get("source_type", "news_rss")),
            source_url=str(data.get("source_url", "")),
            glide_id=str(data.get("glide_id", "")),
            published_at=str(data.get("published_at", "")),
            updated_at=str(data.get("updated_at", data.get("published_at", ""))),
            provenance=str(data.get("provenance", "LIVE")),
            siren_eligible=data.get("siren_eligible"),
            feed_id=str(data.get("feed_id", "")),
        )


@dataclass
class FeedStatus:
    """Telemetry status record for an upstream disaster or OSINT feed."""

    feed_id: str
    name: str
    source_type: str
    url: str
    status: str  # "OK" | "ERROR"
    event_count: int = 0
    cached_count: int = 0
    latency_ms: float = 0.0
    last_sync: str = ""
    last_success: str = ""
    error: str = ""

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> FeedStatus:
        return cls(
            feed_id=str(data["feed_id"]),
            name=str(data.get("name", data["feed_id"])),
            source_type=str(data.get("source_type", "official_hazard")),
            url=str(data.get("url", "")),
            status=str(data.get("status", "ERROR")).upper(),
            event_count=int(data.get("event_count", 0)),
            cached_count=int(data.get("cached_count", 0)),
            latency_ms=round(float(data.get("latency_ms", 0.0)), 2),
            last_sync=str(data.get("last_sync", "")),
            last_success=str(data.get("last_success", "")),
            error=str(data.get("error", "")),
        )
