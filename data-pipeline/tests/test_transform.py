import copy

import pytest
from pydantic import ValidationError

from mlbb_pipeline import schema as S
from mlbb_pipeline import transform as T
from conftest import load


def test_slugify_handles_punctuation():
    assert T.slugify("Yi Sun-shin") == "yi-sun-shin"
    assert T.slugify("Chang'e") == "change"
    assert T.slugify("X.Borg") == "x-borg"
    assert T.slugify("Popol and Kupa") == "popol-and-kupa"


def test_heroes_from_official(official, cfg, overrides):
    heroes, warnings = T.heroes_from_official(official["heroes"], cfg, overrides)
    assert len(heroes) == len(official["heroes"])
    assert not warnings
    miya = next(h for h in heroes if h.name == "Miya")
    assert miya.id == 1 and miya.roles == ["Marksman"] and miya.lanes == ["gold"]
    assert miya.damage_type == "physical"
    assert miya.icon_url.startswith("https://")
    assert [h.id for h in heroes] == sorted(h.id for h in heroes)


def test_damage_and_tags_rules(cfg):
    t = cfg["tags"]
    assert T.damage_type(["Mage"], [], t) == "magic"
    assert T.damage_type(["Fighter"], ["Magic Damage"], t) == "magic"
    assert T.damage_type(["Fighter"], ["Mixed Damage"], t) == "mixed"
    assert T.damage_type(["Marksman"], ["Burst"], t) == "physical"
    assert T.hero_tags(["Tank"], ["Crowd Control", "Regen"], t) == ["frontline", "cc", "sustain"]
    assert T.hero_tags(["Marksman"], ["Burst"], t) == []


def test_override_wins(official, cfg):
    first = official["heroes"][0]["data"]["hero"]["data"]["name"]
    heroes, _ = T.heroes_from_official(official["heroes"], cfg, {"damage_type": {T.slugify(first): "mixed"}})
    assert heroes[0].damage_type == "mixed"


def test_stats_from_official_are_fractions(official, cfg):
    stats, fetched = T.stats_from_official(official["mt0"], cfg)
    assert len(stats) == len(official["mt0"])
    for s in stats:
        assert 0 <= s.win_rate <= 1 and 0 <= s.pick_rate <= 1 and 0 <= s.ban_rate <= 1
    assert fetched.year >= 2024


def test_refuses_non_glory_records(official, cfg):
    bad = copy.deepcopy(official["mt0"])
    bad[0]["data"]["bigrank"] = "101"   # 101 = ALL ranks
    with pytest.raises(ValueError, match="Glory"):
        T.stats_from_official(bad, cfg)
    with pytest.raises(ValueError, match="Glory"):
        T.matchups_from_official(bad, cfg)


def test_matchup_direction_and_symmetry(cfg):
    # Hero 10's record says hero 20 gains +3% when facing hero 10 (20 counters 10),
    # and hero 30 loses 2% when facing hero 10 (10 counters 30).
    recs = [{"data": {"bigrank": "9", "main_heroid": 10,
                      "sub_hero": [{"heroid": 20, "increase_win_rate": 0.03}],
                      "sub_hero_last": [{"heroid": 30, "increase_win_rate": -0.02}]}}]
    m = {(x.hero_id, x.vs_hero_id): x.delta for x in T.matchups_from_official(recs, cfg)}
    assert m[(20, 10)] == pytest.approx(0.03) and m[(10, 20)] == pytest.approx(-0.03)
    assert m[(10, 30)] == pytest.approx(0.02) and m[(30, 10)] == pytest.approx(-0.02)


def test_matchups_average_both_records(cfg):
    recs = [
        {"data": {"bigrank": "9", "main_heroid": 10, "sub_hero": [{"heroid": 20, "increase_win_rate": 0.04}]}},
        {"data": {"bigrank": "9", "main_heroid": 20, "sub_hero_last": [{"heroid": 10, "increase_win_rate": -0.02}]}},
    ]
    m = {(x.hero_id, x.vs_hero_id): x.delta for x in T.matchups_from_official(recs, cfg)}
    # record 1: 20 vs 10 = +0.04 ; record 2: 10 vs 20 = -0.02 -> 20 vs 10 = +0.02 ; average 0.03
    assert m[(20, 10)] == pytest.approx(0.03)


def test_matchups_from_real_fixture(official, cfg):
    ms = T.matchups_from_official(official["mt0"], cfg)
    assert len(ms) >= len(official["mt0"]) * 10   # top 5 + bottom 5, both directions
    assert all(m.hero_id != m.vs_hero_id for m in ms)


def test_synergy_pairs_are_ordered(official, cfg):
    pairs = T.synergy_from_official(official["mt1"], cfg)
    assert pairs and all(p.hero_a < p.hero_b for p in pairs)
    assert len({(p.hero_a, p.hero_b) for p in pairs}) == len(pairs)


def test_stats_from_hub(official, cfg, overrides):
    heroes, _ = T.heroes_from_official(official["heroes"], cfg, overrides)
    payload = load("hub_stats.json")
    slug_to_id = {h.slug: h.id for h in heroes}
    stats, warnings = T.stats_from_hub(payload, slug_to_id)
    assert all(s.win_rate < 1 for s in stats)          # converted from percent
    assert len(stats) + len(warnings) == len(payload["heroes"])


def test_role_pools_union_lanes_and_builds(official, cfg, overrides):
    heroes, _ = T.heroes_from_official(official["heroes"], cfg, overrides)
    h = heroes[0]
    extra = S.HeroBuilds(hero_id=h.id, builds=[S.Build(
        name="x", lane="roam", emblem=S.Emblem(name="E", talents=[]), spell="Flicker",
        items=["Boots"], core_items=[], flex_items=[])])
    lanes, classes = T.role_pools(heroes, [extra])
    assert h.id in lanes["roam"]
    for ln in h.lanes:
        assert h.id in lanes[ln]
    assert h.id in classes[h.roles[0].lower()]


def test_schema_rejects_percent_values():
    with pytest.raises(ValidationError):
        S.HeroStat(hero_id=1, win_rate=53.2, pick_rate=0.01, ban_rate=0.0)
    with pytest.raises(ValidationError):
        S.SynergyPair(hero_a=5, hero_b=2, delta=0.01)
    with pytest.raises(ValidationError):
        S.Matchup(hero_id=3, vs_hero_id=3, delta=0.0)
