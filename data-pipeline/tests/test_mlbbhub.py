from mlbb_pipeline import transform as T
from mlbb_pipeline.sources.mlbbhub import grab_json_after, parse_hero_page, parse_robots, robots_allows
from conftest import load

ROBOTS = """User-Agent: *
Allow: /
Allow: /api/stats
Disallow: /api/
Disallow: /builds/new
"""


def test_robots_longest_match():
    rules = parse_robots(ROBOTS)
    assert robots_allows(rules, "/heroes/masha")
    assert robots_allows(rules, "/api/stats")
    assert not robots_allows(rules, "/api/heroes")
    assert not robots_allows(rules, "/builds/new")
    assert robots_allows(rules, "/builds")


def test_robots_ignores_other_agents():
    rules = parse_robots("User-agent: BadBot\nDisallow: /\n\nUser-agent: *\nDisallow: /private\n")
    assert robots_allows(rules, "/heroes")
    assert not robots_allows(rules, "/private/x")


def test_grab_json_handles_brackets_in_strings():
    text = 'xx"builds":[{"a":"has ] and } inside","b":[1,2]}],"after":1'
    assert grab_json_after(text, '"builds":') == [{"a": "has ] and } inside", "b": [1, 2]}]


def test_parse_real_hero_page():
    page = parse_hero_page(load("hub_hero_masha.html"))
    assert page["builds"], "no builds parsed"
    b = page["builds"][0]
    assert b["items"] and b["emblem"]["name"] and b["spell"]["name"]
    assert page["current_patch"] and page["current_patch"].count(".") == 2


def test_builds_from_hub(cfg):
    page = parse_hero_page(load("hub_hero_masha.html"))
    hb = T.builds_from_hub(88, page, cfg)
    assert hb is not None and hb.hero_id == 88
    assert 1 <= len(hb.builds) <= cfg["mlbbhub"]["max_builds_per_hero"]
    b = hb.builds[0]
    assert b.lane == "exp"
    assert len(b.items) == 6 and b.emblem.talents
    assert any("heal" in f.trigger.lower() for bb in hb.builds for f in bb.flex_items)


def test_page_without_builds():
    assert parse_hero_page("<html></html>")["builds"] == []
