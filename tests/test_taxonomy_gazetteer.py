from server.gazetteer import GAZETTEER, haversine_km, resolve_location
from server.taxonomy import (
    NATURAL_CATEGORIES,
    NON_NATURAL_CATEGORIES,
    SURVIVAL_CHECKLISTS,
    classify_crisis_article,
    classify_non_natural_article,
    is_siren_eligible,
)


def test_news_diplomatic_headline_never_siren_eligible():
    assert is_siren_eligible("news_rss", "red") is False
    assert is_siren_eligible("cyber_advisory", "red") is False
    assert is_siren_eligible("health_advisory", "red") is False
    assert is_siren_eligible("security_advisory", "red") is False
    assert is_siren_eligible("official_hazard", "orange") is True
    assert is_siren_eligible("official_hazard", "red") is True
    assert is_siren_eligible("official_hazard", "green") is False


def test_non_natural_negation_ignores_treaty_talks():
    assert (
        classify_non_natural_article(
            "UN discusses nuclear energy treaty in Geneva", "Diplomatic summit"
        )
        is None
    )
    assert (
        classify_non_natural_article(
            "Major chemical plant explosion sparks evacuation in Texas",
            "Hazmat teams respond",
        )
        == ("industrial_chemical", "orange")
    )


def test_gazetteer_and_haversine_distance():
    loc = resolve_location("Port blackout hits Rotterdam terminal")
    assert loc is not None and loc["country"] == "Netherlands"
    dist = haversine_km(30.0444, 31.2357, 31.2001, 29.9187)  # Cairo <-> Alexandria (~178 km)
    assert 170.0 <= dist <= 195.0


def test_taxonomy_categories_and_checklists():
    expected_natural = {
        "earthquake",
        "tsunami",
        "flood",
        "wildfire",
        "heatwave_cold",
        "tornado_storm",
        "cyclone",
        "blizzard",
        "volcano",
        "drought_landslide",
        "space_weather",
        "epidemic_pandemic",
        "air_quality_haze",
        "famine_food_crisis",
    }
    expected_non_natural = {
        "industrial_chemical",
        "nuclear_radiological",
        "oil_maritime",
        "power_grid",
        "cyber_telecom",
        "transport_disaster",
        "armed_conflict",
        "civil_war",
        "civil_unrest",
        "terrorism_security",
        "financial_crisis",
        "supply_chain_energy",
        "humanitarian_displacement",
        "structural_fire",
    }
    assert set(NATURAL_CATEGORIES.keys()) == expected_natural
    assert set(NON_NATURAL_CATEGORIES.keys()) == expected_non_natural

    for cat in expected_natural | expected_non_natural:
        assert cat in SURVIVAL_CHECKLISTS
        assert isinstance(SURVIVAL_CHECKLISTS[cat], list)
        assert len(SURVIVAL_CHECKLISTS[cat]) >= 3


def test_expanded_crisis_classifiers():
    assert classify_crisis_article(
        "WHO confirms Ebola outbreak spreading in eastern Congo",
        "Health emergency declared across three districts",
    ) == ("natural", "epidemic_pandemic", "orange")
    assert classify_crisis_article(
        "Famine declared across northern region after crop collapse",
        "Acute food insecurity reaches IPC Phase 5",
    ) == ("natural", "famine_food_crisis", "red")
    assert classify_crisis_article(
        "Severe dust storm engulfs Baghdad with hazardous air quality",
        "Flights halted as visibility drops to zero",
    ) == ("natural", "air_quality_haze", "orange")
    assert classify_crisis_article(
        "Rebel offensive intensifies as civil war engulfs Khartoum",
        "Paramilitary clashes continue near airport",
    ) == ("non_natural", "civil_war", "orange")
    assert classify_crisis_article(
        "Violent protests and martial law curfew imposed in capital",
        "Police clash with protesters across downtown squares",
    ) == ("non_natural", "civil_unrest", "red")
    assert classify_crisis_article(
        "Bank run and currency collapse trigger capital controls in Beirut",
        "Sovereign default sparks banking crisis",
    ) == ("non_natural", "financial_crisis", "red")
    assert classify_crisis_article(
        "Red Sea shipping attacks force Suez Canal cargo diversions",
        "Maritime chokepoint shipping disruption hits global freight",
    ) == ("non_natural", "supply_chain_energy", "orange")
    assert classify_crisis_article(
        "Refugee crisis overwhelms border camps with millions displaced",
        "Humanitarian emergency escalates along northern frontier",
    ) == ("non_natural", "humanitarian_displacement", "red")
    assert classify_crisis_article(
        "Tech firm stock price falls 3% after quarterly earnings call",
        "Share price valuation adjusted by analysts",
    ) is None
    assert classify_crisis_article(
        "Tech firm stock price falls 3% after quarterly earnings",
        "",
    ) is None
    assert classify_crisis_article(
        "Regional bank collapse triggers bank run as stock price plunges",
        "Depositors queue outside branches in Zurich",
    ) == ("non_natural", "financial_crisis", "red")


def test_non_natural_classifier_edge_cases():
    # Negated / non-incident articles
    assert (
        classify_non_natural_article(
            "NATO conducts annual nuclear defense drill in Europe",
            "Scheduled military exercise",
        )
        is None
    )
    assert (
        classify_non_natural_article(
            "New documentary revisits 1986 Chernobyl disaster",
            "Film review and historical retrospective",
        )
        is None
    )
    assert (
        classify_non_natural_article(
            "Opinion: Why power grid policy needs reform before summer",
            "Editorial commentary on energy legislation",
        )
        is None
    )

    # Positive disaster actions
    res_nuclear = classify_non_natural_article(
        "Radiation leak detected at nuclear facility triggers emergency evacuation",
        "Authorities issue shelter-in-place order",
    )
    assert res_nuclear is not None and res_nuclear[0] == "nuclear_radiological"

    res_oil = classify_non_natural_article(
        "Tanker collision causes massive oil spill off Singapore strait",
        "Coast guard deploys containment booms",
    )
    assert res_oil is not None and res_oil[0] == "oil_maritime"

    res_grid = classify_non_natural_article(
        "Widespread power grid blackout leaves millions without electricity in Kyiv",
        "Substation failure reported",
    )
    assert res_grid is not None and res_grid[0] == "power_grid"

    res_cyber = classify_non_natural_article(
        "Ransomware attack disrupts hospital network and telecom outage spreads",
        "Emergency services switch to manual dispatch",
    )
    assert res_cyber is not None and res_cyber[0] == "cyber_telecom"

    res_transport = classify_non_natural_article(
        "Passenger train derailment leaves dozens injured near Cairo",
        "Rescue crews pull survivors from wreckage",
    )
    assert res_transport is not None and res_transport[0] == "transport_disaster"

    res_conflict = classify_non_natural_article(
        "Missile strike hits residential district in Beirut",
        "Heavy shelling and air raid sirens reported",
    )
    assert res_conflict is not None and res_conflict[0] == "armed_conflict"

    res_fire = classify_non_natural_article(
        "Five-alarm warehouse fire forces evacuations in Houston",
        "Thick toxic smoke billows across industrial corridor",
    )
    assert res_fire is not None and res_fire[0] == "structural_fire"

    # Narrowed negation & bidirectional positive pattern regressions
    assert classify_non_natural_article(
        "Thick smoke column rises from chemical warehouse fire",
        "Emergency crews evacuate nearby blocks",
    ) == ("industrial_chemical", "orange")
    assert classify_non_natural_article(
        "Explosion at nuclear plant in Japan",
        "Emergency perimeter established",
    ) == ("nuclear_radiological", "orange")
    assert classify_non_natural_article(
        "Blackout hits power grid in Berlin",
        "Substation outage affects central districts",
    ) == ("power_grid", "orange")
    assert classify_non_natural_article(
        "Dozens killed in Beirut bombing",
        "Rescue crews search damaged residential blocks",
    ) == ("armed_conflict", "red")
    assert (
        classify_non_natural_article(
            "Explosion near Parliament museum forces building fire evacuation",
            "Firefighters contain blaze near conference center",
        )
        is not None
    )


def test_gazetteer_size_schema_and_key_cities():
    assert len(GAZETTEER) >= 500
    seen = set()
    for entry in GAZETTEER:
        assert {"name", "aliases", "country", "region", "lat", "lon"} <= set(entry.keys())
        assert isinstance(entry["aliases"], list)
        assert -90.0 <= float(entry["lat"]) <= 90.0
        assert -180.0 <= float(entry["lon"]) <= 180.0
        seen.add((entry["name"], entry["country"]))

    required_cities = [
        "Rotterdam",
        "Cairo",
        "Alexandria",
        "Geneva",
        "Tokyo",
        "Houston",
        "Beirut",
        "Kyiv",
        "Port Said",
        "Singapore",
        "Mumbai",
        "Sao Paulo",
        "New York",
        "London",
        "Paris",
        "Berlin",
        "Sydney",
        "Manila",
        "Jakarta",
        "Istanbul",
        "Dubai",
        "Lagos",
        "Nairobi",
        "Karachi",
    ]
    for city in required_cities:
        loc = resolve_location(f"Emergency alert issued in {city} today")
        assert loc is not None, f"Failed to resolve {city}"

    # Alias and boundary checks
    assert resolve_location("Power outage reported in Kiev")["name"] == "Kyiv"
    assert resolve_location("Flooding hits Bombay suburbs")["name"] == "Mumbai"
    assert resolve_location("Flooding in São Paulo disrupts transit")["name"] == "Sao Paulo"
    assert resolve_location("No geographic entity mentioned here at all") is None
    assert resolve_location("Woman speaks from podium") is None
    assert resolve_location("Male workers evacuated from coastal rig") is None
    assert resolve_location("Flooding hits Malé harbor")["country"] == "Maldives"
    assert resolve_location("the port said operations resumed") is None
    assert resolve_location("Port said operations resumed") is None
    port_said = resolve_location("Port Said refinery blast")
    assert port_said is not None and port_said["country"] == "Egypt"
    assert resolve_location("Doctors treat colon injury after blast") is None
    colon = resolve_location("Tanker spill reported off Colon port")
    assert colon is not None and colon["country"] == "Panama"
    assert haversine_km(0.0, 0.0, 0.0, 0.0) == 0.0
