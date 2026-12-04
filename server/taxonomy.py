"""Hazard taxonomy (28 categories), offline survival checklists, and strict crisis classifier."""

from __future__ import annotations

import re

NATURAL_CATEGORIES: dict[str, dict] = {
    "earthquake": {
        "id": "earthquake",
        "label": "Earthquake",
        "group": "natural",
        "icon": "activity",
        "color": "#ef4444",
        "description": "Seismic ground shaking, fault rupture, and aftershock hazards.",
    },
    "tsunami": {
        "id": "tsunami",
        "label": "Tsunami",
        "group": "natural",
        "icon": "waves",
        "color": "#0ea5e9",
        "description": "Oceanic displacement waves threatening coastal zones.",
    },
    "flood": {
        "id": "flood",
        "label": "Flood",
        "group": "natural",
        "icon": "droplets",
        "color": "#3b82f6",
        "description": "Riverine overflow, flash flooding, and coastal storm surge.",
    },
    "wildfire": {
        "id": "wildfire",
        "label": "Wildfire",
        "group": "natural",
        "icon": "flame",
        "color": "#f97316",
        "description": "Uncontrolled brush, forest, or wildland-urban interface fires.",
    },
    "heatwave_cold": {
        "id": "heatwave_cold",
        "label": "Extreme Heat / Cold",
        "group": "natural",
        "icon": "thermometer",
        "color": "#eab308",
        "description": "Prolonged extreme temperature anomalies and cold snaps.",
    },
    "tornado_storm": {
        "id": "tornado_storm",
        "label": "Tornado & Severe Storm",
        "group": "natural",
        "icon": "wind",
        "color": "#8b5cf6",
        "description": "Convective supercells, tornadoes, derechos, and hailstorms.",
    },
    "cyclone": {
        "id": "cyclone",
        "label": "Tropical Cyclone",
        "group": "natural",
        "icon": "hurricane",
        "color": "#6366f1",
        "description": "Hurricanes, typhoons, and tropical cyclonic storm systems.",
    },
    "blizzard": {
        "id": "blizzard",
        "label": "Blizzard & Ice Storm",
        "group": "natural",
        "icon": "snowflake",
        "color": "#38bdf8",
        "description": "Heavy snow, whiteout wind conditions, and freezing rain.",
    },
    "volcano": {
        "id": "volcano",
        "label": "Volcanic Activity",
        "group": "natural",
        "icon": "mountain",
        "color": "#dc2626",
        "description": "Volcanic eruptions, ash plumes, pyroclastic flows, and lahars.",
    },
    "drought_landslide": {
        "id": "drought_landslide",
        "label": "Drought & Landslide",
        "group": "natural",
        "icon": "layers",
        "color": "#a16207",
        "description": "Severe hydrological drought, mudslides, and slope failures.",
    },
    "space_weather": {
        "id": "space_weather",
        "label": "Space Weather",
        "group": "natural",
        "icon": "sun",
        "color": "#f59e0b",
        "description": "Geomagnetic storms, solar flares, and radiation belt events.",
    },
    "epidemic_pandemic": {
        "id": "epidemic_pandemic",
        "label": "Epidemic & Pandemic",
        "group": "natural",
        "icon": "biohazard",
        "color": "#10b981",
        "description": "Infectious disease outbreaks, WHO PHEIC alerts, epidemics, and pandemics.",
    },
    "air_quality_haze": {
        "id": "air_quality_haze",
        "label": "Air Quality & Dust",
        "group": "natural",
        "icon": "cloud-fog",
        "color": "#94a3b8",
        "description": "Severe dust storms, hazardous PM2.5 smog, and toxic smoke plumes.",
    },
    "famine_food_crisis": {
        "id": "famine_food_crisis",
        "label": "Famine & Food Crisis",
        "group": "natural",
        "icon": "wheat-off",
        "color": "#d97706",
        "description": "IPC Phase 4-5 famine emergencies, acute food insecurity, and water scarcity.",
    },
}

NON_NATURAL_CATEGORIES: dict[str, dict] = {
    "armed_conflict": {
        "id": "armed_conflict",
        "label": "Wars & Armed Conflict",
        "group": "non_natural",
        "icon": "shield-alert",
        "color": "#dc2626",
        "description": "Interstate wars, airstrikes, missile barrages, shelling, and military invasions.",
    },
    "civil_war": {
        "id": "civil_war",
        "label": "Civil War & Insurgency",
        "group": "non_natural",
        "icon": "swords",
        "color": "#b91c1c",
        "description": "Internal armed conflicts, coups d'état, rebel offensives, and militia clashes.",
    },
    "civil_unrest": {
        "id": "civil_unrest",
        "label": "Civil Unrest & Riots",
        "group": "non_natural",
        "icon": "megaphone",
        "color": "#f43f5e",
        "description": "Violent protests, mass riots, martial law, curfews, and state-of-emergency crackdowns.",
    },
    "terrorism_security": {
        "id": "terrorism_security",
        "label": "Terrorism & Security",
        "group": "non_natural",
        "icon": "alert-octagon",
        "color": "#991b1b",
        "description": "Terrorist attacks, bombings, hostage crises, and extreme security travel advisories.",
    },
    "financial_crisis": {
        "id": "financial_crisis",
        "label": "Financial & Currency Crisis",
        "group": "non_natural",
        "icon": "trending-down",
        "color": "#fbbf24",
        "description": "Bank runs, sovereign debt defaults, hyperinflation, currency crashes, and systemic market shocks.",
    },
    "supply_chain_energy": {
        "id": "supply_chain_energy",
        "label": "Supply Chain & Energy",
        "group": "non_natural",
        "icon": "ship",
        "color": "#06b6d4",
        "description": "Maritime chokepoint blockades, fuel rationing, pipeline cutoffs, and airspace closures.",
    },
    "humanitarian_displacement": {
        "id": "humanitarian_displacement",
        "label": "Mass Displacement",
        "group": "non_natural",
        "icon": "users",
        "color": "#e11d48",
        "description": "Refugee emergencies, mass evacuations, border closures, and humanitarian corridor collapses.",
    },
    "industrial_chemical": {
        "id": "industrial_chemical",
        "label": "Industrial & Chemical",
        "group": "non_natural",
        "icon": "flask",
        "color": "#f97316",
        "description": "Chemical releases, plant explosions, and hazmat incidents.",
    },
    "nuclear_radiological": {
        "id": "nuclear_radiological",
        "label": "Nuclear & Radiological",
        "group": "non_natural",
        "icon": "radiation",
        "color": "#eab308",
        "description": "Reactor emergencies, radiation leaks, and radiological dispersal.",
    },
    "oil_maritime": {
        "id": "oil_maritime",
        "label": "Oil & Maritime",
        "group": "non_natural",
        "icon": "anchor",
        "color": "#0284c7",
        "description": "Marine oil spills, vessel collisions, and port disasters.",
    },
    "power_grid": {
        "id": "power_grid",
        "label": "Power Grid Failure",
        "group": "non_natural",
        "icon": "zap-off",
        "color": "#facc15",
        "description": "Widespread blackouts, substation failures, and grid collapse.",
    },
    "cyber_telecom": {
        "id": "cyber_telecom",
        "label": "Cyber & Telecom Outage",
        "group": "non_natural",
        "icon": "wifi-off",
        "color": "#a855f7",
        "description": "Critical infrastructure cyberattacks and telecom disruptions.",
    },
    "transport_disaster": {
        "id": "transport_disaster",
        "label": "Transport Disaster",
        "group": "non_natural",
        "icon": "train",
        "color": "#ec4899",
        "description": "Major aviation crashes, rail derailments, and bridge collapses.",
    },
    "structural_fire": {
        "id": "structural_fire",
        "label": "Major Structural Fire",
        "group": "non_natural",
        "icon": "flame-kindling",
        "color": "#ea580c",
        "description": "Large-scale urban, warehouse, or high-rise conflagrations.",
    },
}

SURVIVAL_CHECKLISTS: dict[str, list[str]] = {
    "earthquake": [
        "Drop, cover under sturdy furniture, and hold on until shaking stops.",
        "Stay away from glass, exterior walls, and heavy unsecured shelving.",
        "If outdoors, move to an open area clear of buildings, trees, and power lines.",
        "Expect aftershocks and inspect gas/water lines before re-entering structures.",
    ],
    "tsunami": [
        "Move immediately to high ground or inland at least 30 meters above sea level.",
        "Never wait for an official siren if you feel strong coastal shaking.",
        "Stay away from beaches, harbors, and river mouths for several hours.",
        "Wait for official all-clear; subsequent waves can be larger than the first.",
    ],
    "flood": [
        "Move to higher floors or elevated terrain before water blocks exit routes.",
        "Never walk, swim, or drive through moving floodwaters ('Turn Around, Don't Drown').",
        "Shut off main electrical breakers if water approaches outlets and it is safe.",
        "Boil or disinfect tap water until local authorities confirm supply safety.",
    ],
    "wildfire": [
        "Evacuate immediately if ordered; pre-pack N95 masks, medications, and documents.",
        "Close all windows, vents, and doors to block embers and smoke infiltration.",
        "Keep vehicle headlights on and follow designated evacuation corridors.",
        "Monitor air quality (PM2.5) and create a clean-air room if sheltering in place.",
    ],
    "heatwave_cold": [
        "Hydrate regularly with water and electrolytes; avoid strenuous midday activity.",
        "Use cooling centers or shaded, ventilated spaces; check vulnerable neighbors.",
        "During extreme cold, layer dry insulated clothing and prevent pipe freezing.",
        "Never run fuel generators or charcoal grills indoors due to carbon monoxide risk.",
    ],
    "tornado_storm": [
        "Seek shelter in a basement, storm cellar, or interior windowless room on the lowest floor.",
        "Protect head and neck with heavy blankets, pillows, or a helmet.",
        "Avoid mobile homes, auditoriums, and highway overpasses.",
        "Watch for downed power lines and structural debris after the storm passes.",
    ],
    "cyclone": [
        "Board windows, secure outdoor objects, and evacuate storm-surge zones early.",
        "Stock at least 72 hours of drinking water, non-perishable food, and backup power.",
        "Do not go outside during the calm eye of the storm; winds reverse violently.",
        "Avoid flooded roads and downed lines once the cyclone moves inland.",
    ],
    "blizzard": [
        "Stay indoors and avoid all non-essential road travel during whiteout warnings.",
        "Keep emergency blankets, flashlights, and battery radio accessible.",
        "If stranded in a vehicle, stay inside, clear the exhaust pipe, and run heat intermittently.",
        "Use safe indoor heating practices and watch for frostbite and hypothermia.",
    ],
    "volcano": [
        "Follow exclusion-zone and lahar-valley evacuation orders immediately.",
        "Wear N95 respirators and goggles to protect lungs and eyes from volcanic ash.",
        "Close windows, doors, and HVAC intakes; seal gaps with damp towels.",
        "Clear heavy ash accumulation from flat roofs safely to prevent collapse.",
    ],
    "drought_landslide": [
        "Evacuate steep slopes immediately if cracking ground, tilting trees, or rumbling occurs.",
        "Conserve potable water and store emergency reserves in sealed food-grade containers.",
        "Avoid river canyons and debris-flow channels during intense rainfall after drought.",
        "Report broken water mains or hillside seepage to local civil protection.",
    ],
    "space_weather": [
        "Unplug sensitive electronics and use surge protectors during severe geomagnetic alerts.",
        "Expect GPS, HF radio, and satellite internet degradation; keep offline maps ready.",
        "Maintain local cash and backup battery banks in case of regional power fluctuations.",
        "Monitor official aviation and grid operator advisories for restoration timelines.",
    ],
    "epidemic_pandemic": [
        "Follow WHO, CDC, and national Ministry of Health guidance for transmission mode (respiratory, vector, or waterborne).",
        "Stock a 14-day supply of essential medications, oral rehydration salts, thermometer, soap, and N95/FFP2 masks.",
        "Avoid crowded enclosed spaces, unsafe water/food sources, or mosquito vectors depending on the pathogen.",
        "Isolate early if symptomatic and contact medical hotlines before visiting clinics to avoid spreading infection.",
    ],
    "air_quality_haze": [
        "Stay indoors with windows and doors sealed; run HEPA air purifiers or recirculating AC filters.",
        "Wear a properly fitted N95/KN95/FFP2 respirator if outdoor travel is unavoidable.",
        "Avoid outdoor exercise, especially for children, seniors, and anyone with asthma or cardiac conditions.",
        "Pull over safely with lights off during zero-visibility dust storms ('Pull Aside, Stay Alive').",
    ],
    "famine_food_crisis": [
        "Prioritize safe drinking water (boil, filter, or chlorine-treat) and calorie-dense non-perishable staples.",
        "Verify official humanitarian food distribution sites and community nutrition clinics via UN/local agencies.",
        "Protect vulnerable infants, pregnant women, and elderly members with micronutrient and hydration support.",
        "Coordinate with local mutual-aid networks and avoid hoarding rumors that destabilize local markets.",
    ],
    "armed_conflict": [
        "Move to an interior reinforced room, stairwell, or designated shelter away from glass ('two-wall rule').",
        "Keep away from windows during sirens or explosions; lie flat and cover your head.",
        "Prepare a grab bag with passports/IDs, trauma kit, water, power bank, cash, and essential meds.",
        "Avoid military convoys, radar/energy sites, unexploded ordnance, and active frontlines.",
    ],
    "civil_war": [
        "Monitor checkpoint locations, faction control lines, and verified humanitarian evacuation corridors.",
        "Keep physical copies of identity documents, offline maps, backup power, and multi-currency cash.",
        "Avoid political symbols, photographing armed checkpoints, and night travel outside safe zones.",
        "Register with your embassy or humanitarian coordination desk and establish family check-in times.",
    ],
    "civil_unrest": [
        "Avoid protest zones, government plazas, transit hubs, and police barricades; monitor curfew hours.",
        "If caught near tear gas, move upwind immediately, do not rub eyes, and flush face with clean water.",
        "Keep a charged phone, offline maps, and alternative walking routes home in case transit shuts down.",
        "Maintain a 72-hour household buffer of water, food, cash, and medications during prolonged strikes.",
    ],
    "terrorism_security": [
        "Follow 'Run, Hide, Tell': evacuate immediately if safe, hide behind solid cover out of sight, silence phone.",
        "Avoid secondary explosions by clearing the perimeter rapidly and staying away from unattended packages.",
        "Follow emergency responder commands with hands visible and report verified details only.",
        "Monitor official embassy and local police advisories before resuming transit through affected districts.",
    ],
    "financial_crisis": [
        "Keep a diversified emergency buffer in small-denomination physical cash for 1-2 weeks of essentials.",
        "Maintain access to at least two independent financial institutions/payment rails in case of bank holidays.",
        "Avoid panic-driven fraudulent recovery schemes, fake currency exchanges, or unverified transfer apps.",
        "Review official central bank deposit-insurance notices, capital-control rules, and essential supply budgets.",
    ],
    "supply_chain_energy": [
        "Keep vehicle fuel tanks above half during energy disruptions and store safe backup lighting/power banks.",
        "Refill critical prescription medications early before distribution delays affect local pharmacies.",
        "For consultants/operations: activate dual-source suppliers, alternate ports/routes, and buffer inventory.",
        "Avoid unsafe indoor fuel storage or unvented generators during rationing or heating shortages.",
    ],
    "humanitarian_displacement": [
        "Pack lightweight grab-bags: waterproof ID/civil docs, meds, water purification tablets, cash, and phone chargers.",
        "Verify border crossing status, visa/asylum rules, and official UNHCR/Red Cross reception points before departing.",
        "Travel in daylight on verified routes and share live checkpoints with trusted family contacts.",
        "Protect children with written emergency contact cards and guard against trafficking or unofficial brokers.",
    ],
    "industrial_chemical": [
        "Shelter in place immediately unless ordered to evacuate upwind of the plume.",
        "Shut off HVAC, fans, and vents; seal window and door gaps with plastic and tape.",
        "Move to an upper interior room for dense gases; avoid low-lying basements.",
        "If exposed, remove outer clothing, seal it in a bag, and wash skin with soap and water.",
    ],
    "nuclear_radiological": [
        "Get inside the nearest sturdy concrete or brick building immediately; stay inside.",
        "Move to a basement or center room away from exterior walls and roofs.",
        "Remove contaminated clothing and shower gently without scrubbing or conditioner.",
        "Take potassium iodide (KI) only if explicitly instructed by public health authorities.",
    ],
    "oil_maritime": [
        "Keep clear of affected shorelines, harbors, and slick zones.",
        "Avoid contact with crude oil, dispersants, and contaminated seafood or water.",
        "Close coastal building ventilation intakes if hydrocarbon fumes blow onshore.",
        "Follow port authority and coast guard exclusion perimeters.",
    ],
    "power_grid": [
        "Switch off major appliances to prevent surge damage when power returns.",
        "Keep refrigerator and freezer doors closed to preserve food temperature.",
        "Place generators outdoors at least 6 meters from windows and doors.",
        "Conserve phone battery by enabling low-power mode and using text/SMS.",
    ],
    "cyber_telecom": [
        "Use offline-capable maps, emergency radio broadcasts, and printed contact lists.",
        "Carry small denominations of physical cash in case payment networks are offline.",
        "Verify emergency instructions through official broadcast channels rather than rumors.",
        "Avoid clicking unverified outage-relief links or sharing credentials during disruptions.",
    ],
    "transport_disaster": [
        "Stay clear of crash or derailment corridors to keep access open for rescue teams.",
        "Watch for secondary hazards such as fuel leaks, fires, or hazardous cargo.",
        "Move upwind if smoke or chemical tankers are involved in a rail or road wreck.",
        "Follow official rerouting and passenger reunification hotlines.",
    ],
    "structural_fire": [
        "Evacuate immediately via stairs; never use elevators during a fire alarm.",
        "Stay low beneath toxic smoke layers and test closed doors for heat before opening.",
        "If trapped, seal door gaps with wet cloth and signal responders from a window.",
        "Keep clear of falling facade debris and upwind of heavy industrial smoke plumes.",
    ],
}

OFFICIAL_SIREN_SOURCES: frozenset[str] = frozenset(
    {
        "official_hazard",
        "cap_alert",
        "usgs",
        "gdacs",
        "noaa",
        "nws",
        "ptwc",
        "vaac",
        "swpc",
        "eonet",
    }
)
SIREN_BLOCKED_SOURCES: frozenset[str] = frozenset(
    {"news_rss", "cyber_advisory", "health_advisory", "security_advisory", "rss", "news"}
)
SIREN_SEVERITIES: frozenset[str] = frozenset({"red", "orange"})


def is_siren_eligible(source_type: str, severity: str) -> bool:
    """Return True only when an official physical hazard source reaches red or orange severity."""
    norm_source = (source_type or "").strip().lower()
    norm_severity = (severity or "").strip().lower()
    if norm_source in SIREN_BLOCKED_SOURCES:
        return False
    if norm_source not in OFFICIAL_SIREN_SOURCES:
        return False
    return norm_severity in SIREN_SEVERITIES


_NEGATION_PATTERNS: tuple[re.Pattern[str], ...] = tuple(
    re.compile(pat, re.IGNORECASE)
    for pat in (
        r"\b(treaty|summit|diplomatic|negotiations?|accord|pact|legislation|policy\s+reform)\b",
        r"\b(peace\s+talks|nuclear\s+talks|trade\s+talks|climate\s+talks|bilateral\s+talks|talks\s+(?:over|on|resume|continue|held))\b",
        r"\b(parliament|senate)\b.*\b(debates?|votes?|passes?|legislation|bill|policy|discusses?)\b",
        r"\b(debates?|votes?\s+on|legislation\s+in)\b.*\b(parliament|senate)\b",
        r"\b(press\s+conference|annual\s+conference|international\s+conference|forum\s+on|policy\s+debate)\b",
        r"\bdiscusses?\b.*\b(treaty|agreement|policy|framework|standards|cooperation|summit)\b",
        r"\b(tabletop|wargame|rehearsal|mock\s+drill|training\s+exercise|military\s+exercise|defense\s+drill|evacuation\s+drill|scheduled\s+(?:drill|exercise)|annual\s+(?:drill|exercise)|simulation)\b",
        r"\b(documentary|movie|cinema|netflix|trailer|novel|book\s+review|box\s+office|museum\s+exhibition|art\s+exhibition|film\s+(?:review|festival|release|adaptation))\b",
        r"\b(anniversary|retrospective|memorial\s+service|years\s+ago|revisits)\b",
        r"\b(opinion:|editorial|op-ed|commentary|opinion\s+column|weekly\s+column|newspaper\s+column|podcast)\b",
    )
)

_ROUTINE_MARKET_NEGATION = re.compile(
    r"\b(stock\s+price|quarterly\s+earnings|share\s+price|ipo|valuation)\b",
    re.IGNORECASE,
)
_HIGH_CONFIDENCE_FINANCIAL_CRISIS = re.compile(
    r"\b(bank\s+collapse|bank\s+run|sovereign\s+(?:debt\s+)?default|financial\s+crisis|banking\s+crisis|currency\s+collapse)\b",
    re.IGNORECASE,
)


def _is_negated(combined: str) -> bool:
    if any(neg_pattern.search(combined) for neg_pattern in _NEGATION_PATTERNS):
        return True
    if _ROUTINE_MARKET_NEGATION.search(combined) and not _HIGH_CONFIDENCE_FINANCIAL_CRISIS.search(combined):
        return True
    return False

# Natural / biological crisis patterns extracted from UN / health / world news feeds.
_NATURAL_CRISIS_PATTERNS: tuple[tuple[str, tuple[re.Pattern[str], ...]], ...] = (
    (
        "epidemic_pandemic",
        (
            re.compile(
                r"\b(pandemic|epidemic|disease\s+outbreak|cholera\s+outbreak|ebola\s+outbreak|marburg\s+outbreak|mpox\s+outbreak|dengue\s+outbreak|measles\s+outbreak|polio\s+outbreak|avian\s+flu|bird\s+flu|h5n1|lassa\s+fever|yellow\s+fever|diphtheria\s+outbreak|meningitis\s+outbreak)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(outbreak|cases\s+surge|health\s+emergency|quarantine|pheic)\b.*\b(virus|pathogen|cholera|ebola|marburg|mpox|dengue|malaria|typhoid|measles|polio|influenza|fever)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(virus|pathogen|cholera|ebola|marburg|mpox|dengue|malaria|typhoid|measles|polio|influenza)\b.*\b(outbreak|epidemic|pandemic|deaths|cases\s+surge|health\s+emergency|quarantine)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "famine_food_crisis",
        (
            re.compile(
                r"\b(famine\s+declared|catastrophic\s+hunger|acute\s+food\s+insecurity|food\s+crisis|starvation\s+crisis|ipc\s+phase\s*5|severe\s+malnutrition\s+crisis|water\s+crisis)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(famine|starvation|severe\s+hunger|acute\s+malnutrition)\b.*\b(threatens|emergency|millions|declared|deaths|worsens|crisis)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "air_quality_haze",
        (
            re.compile(
                r"\b(severe\s+dust\s+storm|toxic\s+smog|hazardous\s+air\s+quality|extreme\s+air\s+pollution|sandstorm\s+emergency|aqi\s+(?:hits|exceeds|above)\s*[3-9]\d\d)\b",
                re.IGNORECASE,
            ),
        ),
    ),
)

# Each non-natural category maps to bidirectional regex patterns requiring an active crisis/incident signal.
_POSITIVE_CATEGORY_PATTERNS: tuple[tuple[str, tuple[re.Pattern[str], ...]], ...] = (
    (
        "nuclear_radiological",
        (
            re.compile(
                r"\b(nuclear|reactor|radiological|radiation|radioactive)\b.*\b(leak|meltdown|explosion|blast|fire|spill|contamination|evacuation|emergency|scram|breach|release|incident)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(leak|meltdown|explosion|blast|fire|spill|contamination|evacuation|emergency|scram|breach|release)\b.*\b(nuclear|reactor|radiological|radiation|radioactive)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(radiation\s+leak|nuclear\s+meltdown|radiological\s+emergency|radioactive\s+plume)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "industrial_chemical",
        (
            re.compile(
                r"\b(chemical|hazmat|toxic\s+(?:gas|cloud|plume|spill|leak|release|fumes)|ammonia|chlorine|refinery|petrochemical|factory|industrial\s+plant)\b.*\b(explosion|blast|leak|spill|fire|evacuation|rupture|release|toxic\s+cloud|plume)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(explosion|blast|leak|spill|fire|evacuation|rupture|release|smoke\s+column)\b.*\b(chemical|hazmat|toxic\s+(?:gas|cloud|plume|spill|leak|release|fumes)|ammonia|chlorine|refinery|petrochemical|factory|industrial\s+plant)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(hazmat\s+teams?|toxic\s+gas\s+leak|chemical\s+spill|plant\s+explosion)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "oil_maritime",
        (
            re.compile(
                r"\b(oil\s+spill|crude\s+spill|pipeline\s+rupture|tanker\s+(?:collision|fire|sinking|grounded|explosion)|cargo\s+ship\s+(?:sinking|collision|fire|capsized))\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(oil\s+tanker|crude\s+tanker|pipeline|maritime|vessel|ferry|cargo\s+ship)\b.*\b(spill|sank|sinking|capsized|collision|explosion|ablaze|rupture|grounded)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(spill|sank|sinking|capsized|collision|explosion|ablaze|rupture)\b.*\b(oil\s+tanker|crude\s+tanker|oil\s+pipeline|cargo\s+ship|vessel|ferry)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "power_grid",
        (
            re.compile(
                r"\b(power\s+grid|electrical\s+grid|substation|power\s+plant|power\s+lines?)\b.*\b(blackout|outage|failure|collapse|fire|explosion|offline|without\s+(?:power|electricity))\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(blackout|outage|failure|collapse|fire|explosion)\b.*\b(power\s+grid|electrical\s+grid|substation|power\s+plant)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(widespread\s+blackout|grid\s+collapse|massive\s+power\s+outage|port\s+blackout)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "cyber_telecom",
        (
            re.compile(
                r"\b(ransomware|cyberattack|cyber\s+attack|ddos|telecom\s+outage|network\s+outage|submarine\s+cable\s+cut|internet\s+shutdown)\b.*\b(disrupts?|outage|offline|shutdown|emergency|hospital|airport|grid|banking|spreads?)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(disrupts?|outage|offline|shutdown|emergency|paralyses?|paralyzes?)\b.*\b(ransomware|cyberattack|cyber\s+attack|ddos|telecom|submarine\s+cable|internet)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(nationwide\s+telecom\s+outage|major\s+ransomware\s+attack|critical\s+infrastructure\s+cyberattack|nationwide\s+internet\s+blackout)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "transport_disaster",
        (
            re.compile(
                r"\b(train\s+derailment|rail\s+crash|plane\s+crash|aircraft\s+crash|bridge\s+collapse|tunnel\s+collapse|pileup|ferry\s+disaster)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(passenger\s+train|freight\s+train|airliner|aircraft|bridge|highway\s+overpass)\b.*\b(derail\w*|crash\w*|collaps\w*|injured|killed|wreckage|rescue)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(derail\w*|crash\w*|collaps\w*|wreckage)\b.*\b(passenger\s+train|freight\s+train|train|airliner|aircraft|bridge|highway\s+overpass)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "civil_war",
        (
            re.compile(
                r"\b(civil\s+war|military\s+coup|coup\s+d['’]?[eé]tat|coup\s+attempt|rebel\s+(?:offensive|forces|capture|advance|seize)|insurgent\s+(?:attack|offensive)|militia\s+clashes|paramilitary\s+(?:siege|attack|clashes)|junta\s+forces)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(rebels|insurgents|militia|paramilitary|separatists)\b.*\b(seize|capture|clashes|battle|killed|offensive|besiege|overrun)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(clashes|fighting|siege|killed|overrun)\b.*\b(civil\s+war|rebels|insurgents|paramilitary|militia|junta)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "terrorism_security",
        (
            re.compile(
                r"\b(terrorist\s+attack|suicide\s+bombing|suicide\s+bomber|car\s+bomb|mass\s+shooting|hostage\s+crisis|militant\s+attack|ied\s+blast|bomb\s+attack)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(terrorists?|extremists?|gunmen)\b.*\b(killed|attack|hostages?|embassy|hotel|market|mosque|church|school)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "armed_conflict",
        (
            re.compile(
                r"\b(missile\s+strike|airstrike|air\s+strike|rocket\s+attack|drone\s+strike|artillery\s+shelling|heavy\s+shelling|bombardment|ground\s+invasion|cross-border\s+(?:strikes?|shelling|clashes)|warplanes?\s+strike|declaration\s+of\s+war)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(air\s+raid\s+sirens|shelling|bombing|explosion|missile|frontline|warfare|invasion)\b.*\b(residential|district|casualties|killed|wounded|evacuation|shelter|city|troops)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(casualties|killed|wounded|dozens\s+killed|hundreds\s+killed|evacuation|shelter)\b.*\b(shelling|bombing|airstrike|air\s+strike|missile\s+strike|drone\s+strike|rocket\s+attack|bombardment|war)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "civil_unrest",
        (
            re.compile(
                r"\b(civil\s+unrest|martial\s+law|state\s+of\s+emergency|violent\s+protests?|anti-government\s+riots?|mass\s+riots?|nationwide\s+curfew|curfew\s+imposed|looting\s+and\s+riots|police\s+clash\s+with\s+protesters)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(protesters|demonstrators|rioters)\b.*\b(tear\s+gas|clashes|killed|curfew|stormed|barricades|crackdown|martial\s+law)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(tear\s+gas|clashes|crackdown|curfew|martial\s+law)\b.*\b(protesters|demonstrators|rioters|unrest)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "financial_crisis",
        (
            re.compile(
                r"\b(financial\s+crisis|banking\s+crisis|bank\s+run|bank\s+collapse|bank\s+failure|sovereign\s+(?:debt\s+)?default|debt\s+default|currency\s+(?:crash|collapse|crisis|freefall)|hyperinflation|capital\s+controls|emergency\s+imf\s+bailout|stock\s+market\s+crash|trading\s+halted|circuit\s+breaker\s+triggered|bond\s+market\s+crash|economic\s+collapse)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(central\s+bank|currency|lender|major\s+bank|sovereign\s+debt|inflation)\b.*\b(collapses?|plunge[sd]?|default[sed]?|insolven\w*|bailout|emergency\s+intervention|freezes?\s+withdrawals?|run\s+on\s+deposits?)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(withdrawals?\s+frozen|deposit\s+freeze|emergency\s+bailout|debt\s+restructuring\s+crisis|runs?\s+out\s+of\s+foreign\s+reserves?)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "supply_chain_energy",
        (
            re.compile(
                r"\b(shipping\s+disruption|port\s+blockade|canal\s+blockage|maritime\s+chokepoint|airspace\s+closed|airspace\s+closure|fuel\s+rationing|energy\s+crisis|gas\s+supply\s+cut|pipeline\s+shutdown|supply\s+chain\s+collapse|red\s+sea\s+shipping\s+attacks?)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(suez\s+canal|panama\s+canal|strait\s+of\s+hormuz|bab\s+el-mandeb|red\s+sea|major\s+port|energy\s+supplies?)\b.*\b(blocked|halted|suspended|diverted|attacked|shortage|rationing|disrupted)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "humanitarian_displacement",
        (
            re.compile(
                r"\b(refugee\s+crisis|mass\s+displacement|humanitarian\s+crisis|humanitarian\s+emergency|hundreds\s+of\s+thousands\s+displaced|millions\s+displaced|border\s+closed\s+to\s+refugees|evacuation\s+corridor)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(displaced|fleeing|refugees|evacuees)\b.*\b(surge|crisis|emergency|camps?\s+overwhelmed|thousands\s+flee|border\s+crisis|aid\s+cut\s+off)\b",
                re.IGNORECASE,
            ),
        ),
    ),
    (
        "structural_fire",
        (
            re.compile(
                r"\b(five-alarm|four-alarm|three-alarm|massive\s+fire|inferno|blaze|conflagration|smoke\s+column)\b.*\b(warehouse|building|tower|high-rise|factory|market|mall|evacuations?|smoke)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(warehouse\s+fire|high-rise\s+fire|skyscraper\s+fire|building\s+fire)\b.*\b(evacuations?|trapped|firefighters|smoke|collapsed|injured|smoke\s+column)\b",
                re.IGNORECASE,
            ),
            re.compile(
                r"\b(smoke\s+column|evacuations?|trapped|firefighters|collapsed)\b.*\b(warehouse\s+fire|high-rise\s+fire|skyscraper\s+fire|building\s+fire)\b",
                re.IGNORECASE,
            ),
        ),
    ),
)

_RED_SEVERITY_PATTERN = re.compile(
    r"\b(catastrophic|meltdown|mass\s+casualty|dozens\s+killed|hundreds\s+(?:killed|dead)|nationwide\s+blackout|level\s*7|pandemic\s+declared|pheic|famine\s+declared|declaration\s+of\s+war|full-scale\s+war|martial\s+law|sovereign\s+default|systemic\s+banking\s+crisis|bank\s+collapse|currency\s+collapse|millions\s+displaced)\b",
    re.IGNORECASE,
)
_YELLOW_SEVERITY_PATTERN = re.compile(
    r"\b(minor|contained|localized|small\s+leak|precautionary|brief\s+outage|level\s*1|watch)\b",
    re.IGNORECASE,
)


def _infer_non_natural_severity(text: str) -> str:
    if _RED_SEVERITY_PATTERN.search(text):
        return "red"
    if _YELLOW_SEVERITY_PATTERN.search(text):
        return "yellow"
    return "orange"


def classify_non_natural_article(title: str, summary: str) -> tuple[str, str] | None:
    """Classify a news/report article into (non_natural_subcategory, severity) or None."""
    combined = f"{title or ''} {summary or ''}".strip()
    if not combined:
        return None

    if _is_negated(combined):
        return None

    for subcategory, patterns in _POSITIVE_CATEGORY_PATTERNS:
        if any(pat.search(combined) for pat in patterns):
            return subcategory, _infer_non_natural_severity(combined)

    return None


def classify_crisis_article(title: str, summary: str) -> tuple[str, str, str] | None:
    """Classify a news/report article into (domain, subcategory, severity) or None."""
    combined = f"{title or ''} {summary or ''}".strip()
    if not combined:
        return None

    if _is_negated(combined):
        return None

    for subcategory, patterns in _POSITIVE_CATEGORY_PATTERNS:
        if any(pat.search(combined) for pat in patterns):
            return "non_natural", subcategory, _infer_non_natural_severity(combined)

    for subcategory, patterns in _NATURAL_CRISIS_PATTERNS:
        if any(pat.search(combined) for pat in patterns):
            return "natural", subcategory, _infer_non_natural_severity(combined)

    return None
