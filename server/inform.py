"""EU DRMKC / UN IASC INFORM Risk Index loader, lookup, priority scoring, and live sync CLI."""

from __future__ import annotations

import argparse
import asyncio
import json
import math
import re
from datetime import datetime, timezone
from functools import lru_cache
from pathlib import Path
from typing import Any
from urllib.parse import quote_plus

import httpx

INFORM_API_BASE = "https://drmkc.jrc.ec.europa.eu/inform-index/API/InformAPI"
INFORM_DEFAULT_WORKFLOW_ID = 515
INFORM_DEFAULT_RELEASE = "INFORM Risk Mid 2026"
INFORM_SOURCE_URL = "https://drmkc.jrc.ec.europa.eu/inform-index/"

_REPO_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_INFORM_PATH = _REPO_ROOT / "data" / "inform_risk.json"
_ATLAS_PATH = _REPO_ROOT / "web" / "js" / "vendor" / "countries-110m.json"

_GLIDE_PATTERN = re.compile(r"^[A-Z]{2}-\d{4}-\d{6}-[A-Z]{3}$")

# Complete ISO-3166-1 alpha-3 -> UN M49 3-digit numeric code table matching Natural Earth / countries-110m.json
ISO3_TO_UN_M49: dict[str, str] = {
    "AFG": "004", "ALB": "008", "DZA": "012", "AND": "020", "AGO": "024", "ATG": "028",
    "ARG": "032", "ARM": "051", "AUS": "036", "AUT": "040", "AZE": "031", "BHS": "044",
    "BHR": "048", "BGD": "050", "BRB": "052", "BLR": "112", "BEL": "056", "BLZ": "084",
    "BEN": "204", "BTN": "064", "BOL": "068", "BIH": "070", "BWA": "072", "BRA": "076",
    "BRN": "096", "BGR": "100", "BFA": "854", "BDI": "108", "CPV": "132", "KHM": "116",
    "CMR": "120", "CAN": "124", "CAF": "140", "TCD": "148", "CHL": "152", "CHN": "156",
    "COL": "170", "COM": "174", "COG": "178", "COD": "180", "CRI": "188", "CIV": "384",
    "HRV": "191", "CUB": "192", "CYP": "196", "CZE": "203", "DNK": "208", "DJI": "262",
    "DMA": "212", "DOM": "214", "ECU": "218", "EGY": "818", "SLV": "222", "GNQ": "226",
    "ERI": "232", "EST": "233", "SWZ": "748", "ETH": "231", "FJI": "242", "FIN": "246",
    "FRA": "250", "GAB": "266", "GMB": "270", "GEO": "268", "DEU": "276", "GHA": "288",
    "GRC": "300", "GRD": "308", "GTM": "320", "GIN": "324", "GNB": "624", "GUY": "328",
    "HTI": "332", "HND": "340", "HUN": "348", "ISL": "352", "IND": "356", "IDN": "360",
    "IRN": "364", "IRQ": "368", "IRL": "372", "ISR": "376", "ITA": "380", "JAM": "388",
    "JPN": "392", "JOR": "400", "KAZ": "398", "KEN": "404", "KIR": "296", "PRK": "408",
    "KOR": "410", "KWT": "414", "KGZ": "417", "LAO": "418", "LVA": "428", "LBN": "422",
    "LSO": "426", "LBR": "430", "LBY": "434", "LIE": "438", "LTU": "440", "LUX": "442",
    "MDG": "450", "MWI": "454", "MYS": "458", "MDV": "462", "MLI": "466", "MLT": "470",
    "MHL": "584", "MRT": "478", "MUS": "480", "MEX": "484", "FSM": "583", "MDA": "498",
    "MCO": "492", "MNG": "496", "MNE": "499", "MAR": "504", "MOZ": "508", "MMR": "104",
    "NAM": "516", "NRU": "520", "NPL": "524", "NLD": "528", "NZL": "554", "NIC": "558",
    "NER": "562", "NGA": "566", "MKD": "807", "NOR": "578", "OMN": "512", "PAK": "586",
    "PLW": "585", "PSE": "275", "PAN": "591", "PNG": "598", "PRY": "600", "PER": "604",
    "PHL": "608", "POL": "616", "PRT": "620", "QAT": "634", "ROU": "642", "RUS": "643",
    "RWA": "646", "KNA": "659", "LCA": "662", "VCT": "670", "WSM": "882", "SMR": "674",
    "STP": "678", "SAU": "682", "SEN": "686", "SRB": "688", "SYC": "690", "SLE": "694",
    "SGP": "702", "SVK": "703", "SVN": "705", "SLB": "090", "SOM": "706", "ZAF": "710",
    "SSD": "728", "ESP": "724", "LKA": "144", "SDN": "729", "SUR": "740", "SWE": "752",
    "CHE": "756", "SYR": "760", "TWN": "158", "TJK": "762", "TZA": "834", "THA": "764",
    "TLS": "626", "TGO": "768", "TON": "776", "TTO": "780", "TUN": "788", "TUR": "792",
    "TKM": "795", "TUV": "798", "UGA": "800", "UKR": "804", "ARE": "784", "GBR": "826",
    "USA": "840", "URY": "858", "UZB": "860", "VUT": "548", "VEN": "862", "VNM": "704",
    "YEM": "887", "ZMB": "894", "ZWE": "716", "GRL": "304", "PRI": "630", "NCL": "540",
}

COUNTRY_ALIASES: dict[str, str] = {
    "united states": "USA",
    "united states of america": "USA",
    "us": "USA",
    "usa": "USA",
    "u.s.": "USA",
    "u.s.a.": "USA",
    "united kingdom": "GBR",
    "uk": "GBR",
    "great britain": "GBR",
    "britain": "GBR",
    "england": "GBR",
    "russia": "RUS",
    "russian federation": "RUS",
    "iran": "IRN",
    "iran (islamic republic of)": "IRN",
    "syria": "SYR",
    "syrian arab republic": "SYR",
    "venezuela": "VEN",
    "venezuela (bolivarian republic of)": "VEN",
    "bolivia": "BOL",
    "bolivia (plurinational state of)": "BOL",
    "tanzania": "TZA",
    "united republic of tanzania": "TZA",
    "vietnam": "VNM",
    "viet nam": "VNM",
    "south korea": "KOR",
    "korea, republic of": "KOR",
    "republic of korea": "KOR",
    "north korea": "PRK",
    "korea, democratic people's republic of": "PRK",
    "democratic people's republic of korea": "PRK",
    "dr congo": "COD",
    "drc": "COD",
    "democratic republic of the congo": "COD",
    "congo, democratic republic of the": "COD",
    "congo, dem. rep.": "COD",
    "republic of the congo": "COG",
    "congo": "COG",
    "ivory coast": "CIV",
    "cote d'ivoire": "CIV",
    "côte d'ivoire": "CIV",
    "laos": "LAO",
    "lao people's democratic republic": "LAO",
    "lao pdr": "LAO",
    "moldova": "MDA",
    "republic of moldova": "MDA",
    "turkey": "TUR",
    "turkiye": "TUR",
    "türkiye": "TUR",
    "czechia": "CZE",
    "czech republic": "CZE",
    "eswatini": "SWZ",
    "swaziland": "SWZ",
    "myanmar": "MMR",
    "burma": "MMR",
    "north macedonia": "MKD",
    "macedonia": "MKD",
    "brunei": "BRN",
    "brunei darussalam": "BRN",
    "cape verde": "CPV",
    "cabo verde": "CPV",
    "timor-leste": "TLS",
    "east timor": "TLS",
    "micronesia": "FSM",
    "micronesia (federated states of)": "FSM",
    "palestine": "PSE",
    "state of palestine": "PSE",
    "occupied palestinian territory": "PSE",
    "uae": "ARE",
    "united arab emirates": "ARE",
    "central african republic": "CAF",
    "south sudan": "SSD",
    "bosnia and herzegovina": "BIH",
    "bosnia & herzegovina": "BIH",
    "dominican republic": "DOM",
    "trinidad and tobago": "TTO",
    "antigua and barbuda": "ATG",
    "saint kitts and nevis": "KNA",
    "saint lucia": "LCA",
    "saint vincent and the grenadines": "VCT",
    "sao tome and principe": "STP",
    "solomon islands": "SLB",
    "papua new guinea": "PNG",
    "marshall islands": "MHL",
    "new zealand": "NZL",
    "saudi arabia": "SAU",
    "south africa": "ZAF",
    "sri lanka": "LKA",
    "costa rica": "CRI",
    "el salvador": "SLV",
    "equatorial guinea": "GNQ",
    "burkina faso": "BFA",
    "sierra leone": "SLE",
    "guinea-bissau": "GNB",
}


def classify_inform_score(score: float | None) -> str:
    """Map an EU DRMKC INFORM 0–10 score to its official 5-tier risk class."""
    if score is None or not math.isfinite(float(score)):
        return "Unrated"
    val = float(score)
    if val >= 6.5:
        return "Very High"
    if val >= 5.0:
        return "High"
    if val >= 3.5:
        return "Medium"
    if val >= 2.0:
        return "Low"
    return "Very Low"


def is_valid_glide_id(glide_id: str | None) -> bool:
    """Return True only for real GLIDE identifiers (rejecting '-', 'N/A', empty)."""
    cleaned = str(glide_id or "").strip().upper()
    if not cleaned or cleaned in {"-", "N/A", "NONE", "NULL"}:
        return False
    return bool(_GLIDE_PATTERN.match(cleaned) or (len(cleaned) >= 8 and "-" in cleaned and any(c.isdigit() for c in cleaned)))


def ocha_glide_url(glide_id: str | None, matched_url: str = "") -> str:
    """Build a verified ReliefWeb / UN OCHA cross-reference URL for a GLIDE identifier."""
    cleaned = str(glide_id or "").strip().upper()
    if not is_valid_glide_id(cleaned):
        return ""
    candidate = str(matched_url or "").strip()
    if candidate.startswith(("https://reliefweb.int/", "http://reliefweb.int/")):
        return candidate
    return f"https://reliefweb.int/disasters?search={quote_plus(cleaned)}"


def compute_risk_weighted_priority(
    severity_score: int | float,
    inform_risk: float | None,
    population_exposed: int = 0,
) -> float:
    """Compute Consultant-only Risk-Weighted Priority score (never modifies Citizen Guard sirens)."""
    sev = max(0.0, min(100.0, float(severity_score or 0)))
    pop = max(0, int(population_exposed or 0))
    exposure_bonus = min(15.0, math.log10(1.0 + pop) * 2.2) if pop > 0 else 0.0
    if inform_risk is not None and math.isfinite(float(inform_risk)):
        multiplier = 0.75 + 0.05 * max(0.0, min(10.0, float(inform_risk)))
        raw = sev * multiplier + exposure_bonus
    else:
        raw = sev + exposure_bonus
    return round(max(0.0, min(130.0, raw)), 1)


@lru_cache(maxsize=4)
def _load_cached_dataset(path_str: str) -> dict[str, Any]:
    path = Path(path_str)
    if not path.is_file():
        return {
            "release": INFORM_DEFAULT_RELEASE,
            "workflow_id": INFORM_DEFAULT_WORKFLOW_ID,
            "source": "EU DRMKC / UN IASC INFORM Risk Index",
            "source_url": INFORM_SOURCE_URL,
            "updated_at": "",
            "countries": {},
        }
    return json.loads(path.read_text(encoding="utf-8"))


def load_inform_dataset(path: Path | str | None = None) -> dict[str, Any]:
    """Load the bundled offline INFORM Risk Index dataset."""
    resolved = Path(path) if path is not None else DEFAULT_INFORM_PATH
    return _load_cached_dataset(str(resolved.resolve()))


def _clean_country_token(text: str) -> str:
    cleaned = re.sub(r"\([^)]*\)", "", str(text or ""))
    cleaned = re.sub(r"\s+", " ", cleaned).strip().lower()
    return cleaned


def _build_name_index(countries: dict[str, dict[str, Any]]) -> dict[str, str]:
    idx: dict[str, str] = {}
    for iso3, entry in countries.items():
        code = str(iso3).upper()
        name = str(entry.get("name") or "")
        if name:
            idx[name.strip().lower()] = code
            cleaned = _clean_country_token(name)
            if cleaned:
                idx[cleaned] = code
    for alias, code in COUNTRY_ALIASES.items():
        if code in countries:
            idx[alias] = code
    return idx


def lookup_inform_country(
    country: str | None,
    iso3: str = "",
    dataset: dict[str, Any] | None = None,
) -> dict[str, Any] | None:
    """Resolve country string (including multi-country GDACS lists) to INFORM risk entry."""
    data = dataset if dataset is not None else load_inform_dataset()
    countries: dict[str, dict[str, Any]] = data.get("countries") or {}
    if not countries:
        return None

    def _enrich(code: str) -> dict[str, Any] | None:
        entry = countries.get(code.upper())
        if not entry:
            return None
        out = dict(entry)
        out["iso3"] = code.upper()
        out.setdefault("class", classify_inform_score(out.get("risk")))
        return out

    if iso3:
        found = _enrich(iso3.strip().upper())
        if found:
            return found

    raw = str(country or "").strip()
    if not raw or raw.lower() in {"global", "world", "international", "unknown", "simulation", "ocean"}:
        return None

    name_index = _build_name_index(countries)

    # Try full string, then split multi-country strings like "Angola, Democratic Republic of the Congo"
    candidates = [raw]
    for part in re.split(r"[,;/|]+|\band\b", raw, flags=re.I):
        p = part.strip()
        if p and p not in candidates:
            candidates.append(p)

    # Return highest-risk matching country for multi-country alerts (most operationally conservative)
    best: dict[str, Any] | None = None
    for cand in candidates:
        upper = cand.upper()
        if len(upper) == 3 and upper in countries:
            hit = _enrich(upper)
        else:
            norm = cand.lower().strip()
            code = name_index.get(norm) or name_index.get(_clean_country_token(cand))
            hit = _enrich(code) if code else None
        if hit and (best is None or float(hit.get("risk", 0)) > float(best.get("risk", 0))):
            best = hit
            if cand == raw:
                return best
    return best


async def fetch_inform_risk_dataset(
    client: httpx.AsyncClient | None = None,
    *,
    workflow_id: int | None = None,
) -> dict[str, Any]:
    """Fetch official EU DRMKC INFORM Risk Index (Composite, HA, VU, CC) via zero-key REST API."""
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=20.0, follow_redirects=True)
    try:
        wf_id = workflow_id
        release_name = INFORM_DEFAULT_RELEASE

        if wf_id is None:
            try:
                g_resp = await http.get(f"{INFORM_API_BASE}/Workflows/WorkflowGroups")
                if g_resp.status_code == 200:
                    groups = [g for g in g_resp.json() if isinstance(g, str) and g.startswith("INFORM20")]
                    if groups:
                        latest_group = groups[-1]
                        w_resp = await http.get(f"{INFORM_API_BASE}/Workflows/GetByWorkflowGroup/{latest_group}")
                        if w_resp.status_code == 200 and w_resp.json():
                            wf_obj = max(w_resp.json(), key=lambda x: int(x.get("WorkflowId") or 0))
                            wf_id = int(wf_obj.get("WorkflowId") or INFORM_DEFAULT_WORKFLOW_ID)
                            release_name = str(wf_obj.get("Name") or latest_group)
            except Exception:
                pass
        if wf_id is None:
            wf_id = INFORM_DEFAULT_WORKFLOW_ID

        async def _fetch_indicator(ind: str) -> dict[str, float]:
            r = await http.get(
                f"{INFORM_API_BASE}/Countries/Scores/",
                params={"WorkflowId": wf_id, "IndicatorId": ind},
            )
            r.raise_for_status()
            out: dict[str, float] = {}
            for row in r.json():
                iso = str(row.get("Iso3") or "").strip().upper()
                val = row.get("IndicatorScore")
                if len(iso) == 3 and iso.isalpha() and val is not None:
                    try:
                        fval = round(float(val), 1)
                        if math.isfinite(fval):
                            out[iso] = fval
                    except (TypeError, ValueError):
                        pass
            return out

        async def _fetch_names() -> dict[str, str]:
            out: dict[str, str] = {}
            try:
                r = await http.get(f"{INFORM_API_BASE}/Countries")
                if r.status_code == 200:
                    for row in r.json():
                        iso = str(row.get("Iso3") or "").strip().upper()
                        name = str(row.get("CountryName") or "").strip().strip('"')
                        if len(iso) == 3 and iso.isalpha() and name:
                            out.setdefault(iso, name)
            except Exception:
                pass
            return out

        risk_map, ha_map, vu_map, cc_map, names_map = await asyncio.gather(
            _fetch_indicator("INFORM"),
            _fetch_indicator("HA"),
            _fetch_indicator("VU"),
            _fetch_indicator("CC"),
            _fetch_names(),
        )

        # Fallback names from local Natural Earth atlas if API country table misses any
        atlas_names_by_num: dict[str, str] = {}
        if _ATLAS_PATH.is_file():
            try:
                atlas = json.loads(_ATLAS_PATH.read_text(encoding="utf-8"))
                for geom in atlas.get("objects", {}).get("countries", {}).get("geometries", []):
                    gid = str(geom.get("id") or "").zfill(3)
                    gname = str((geom.get("properties") or {}).get("name") or "").strip()
                    if gid and gname:
                        atlas_names_by_num[gid] = gname
            except Exception:
                pass

        countries: dict[str, dict[str, Any]] = {}
        for iso3 in sorted(risk_map.keys()):
            risk = risk_map[iso3]
            num = ISO3_TO_UN_M49.get(iso3, "")
            name = names_map.get(iso3) or atlas_names_by_num.get(num) or iso3
            countries[iso3] = {
                "name": name,
                "num": num,
                "risk": risk,
                "hazard": ha_map.get(iso3, risk),
                "vulnerability": vu_map.get(iso3, risk),
                "coping": cc_map.get(iso3, risk),
                "class": classify_inform_score(risk),
            }

        return {
            "release": release_name,
            "workflow_id": wf_id,
            "source": "EU DRMKC / UN IASC INFORM Risk Index",
            "source_url": INFORM_SOURCE_URL,
            "updated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "countries": countries,
        }
    finally:
        if owns_client:
            await http.aclose()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Sync official EU DRMKC INFORM Risk Index JSON dataset.")
    parser.add_argument("--out", default="data/inform_risk.json")
    parser.add_argument("--mirrors", nargs="*", default=["web/data/inform_risk.json", "docs/data/inform_risk.json"])
    args = parser.parse_args(argv)

    dataset = asyncio.run(fetch_inform_risk_dataset())
    serialized = json.dumps(dataset, ensure_ascii=False, separators=(",", ":"))
    targets = [Path(args.out), *(Path(m) for m in (args.mirrors or []))]
    for target in targets:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(serialized + "\n", encoding="utf-8")
    _load_cached_dataset.cache_clear()
    print(
        f"Synced {dataset['release']} (WorkflowId={dataset['workflow_id']}): "
        f"{len(dataset['countries'])} countries ({len(serialized)} bytes) -> {args.out}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
