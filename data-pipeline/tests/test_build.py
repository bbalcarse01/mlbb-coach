"""End-to-end run of build.main() with the network replaced by fixtures."""
import json

import pytest

from mlbb_pipeline import build
from mlbb_pipeline.sources import mlbbhub
from conftest import load


@pytest.fixture
def offline(monkeypatch, official, cfg):
    # Relax size checks: fixtures only hold 12 heroes.
    cfg["checks"].update(min_heroes=10, min_matchups=50, min_synergy_pairs=20, min_pool_size=1)
    monkeypatch.setattr(build, "load_config", lambda: cfg)
    # Pretend Mythic (bigrank 7) returned the same records, relabelled.
    import copy
    def relabel(recs, br):
        recs = copy.deepcopy(recs)
        for r in recs:
            r["data"]["bigrank"] = br
        return recs
    official["extra"] = {"mythic": (relabel(official["mt0"], "7"), relabel(official["mt1"], "7"))}
    state = {"official": official}
    monkeypatch.setattr(build, "fetch_official", lambda c: state["official"])
    page = mlbbhub.parse_hero_page(load("hub_hero_masha.html"))
    monkeypatch.setattr(mlbbhub.HubClient, "hero_page", lambda self, slug: page)
    monkeypatch.setattr(mlbbhub.HubClient, "stats", lambda self: load("hub_stats.json"))
    return state


def test_full_run_writes_valid_files(tmp_path, offline):
    assert build.main(["--out", str(tmp_path), "--builds", "force"]) == 0
    names = {p.name for p in tmp_path.iterdir()}
    assert {"heroes.json", "stats_glory.json", "matchups.json", "synergy.json",
            "builds.json", "role_pools.json", "manifest.json"} <= names
    for name, model in build.FILES.items():
        model.model_validate_json((tmp_path / name).read_text(encoding="utf-8"))
    stats = json.loads((tmp_path / "stats_glory.json").read_text(encoding="utf-8"))
    assert stats["bracket"] == "Mythical Glory+"
    manifest = json.loads((tmp_path / "manifest.json").read_text(encoding="utf-8"))
    assert set(manifest["files"]) == names - {"manifest.json"}
    ranks = json.loads((tmp_path / "ranks.json").read_text(encoding="utf-8"))
    assert [r["key"] for r in ranks["ranks"]] == ["mythic"]


def test_bad_rank_data_reuses_previous_rank(tmp_path, offline):
    assert build.main(["--out", str(tmp_path), "--builds", "force"]) == 0
    good = json.loads((tmp_path / "ranks.json").read_text(encoding="utf-8"))["ranks"]
    for r in offline["official"]["extra"]["mythic"][0]:
        r["data"]["bigrank"] = "101"        # All-Ranks sneaks in -> refused, previous Mythic kept
        r["data"]["main_hero_win_rate"] = 0.9
    assert build.main(["--out", str(tmp_path)]) == 0
    assert json.loads((tmp_path / "ranks.json").read_text(encoding="utf-8"))["ranks"] == good


def test_second_run_without_changes_writes_nothing(tmp_path, offline):
    assert build.main(["--out", str(tmp_path), "--builds", "force"]) == 0
    before = (tmp_path / "manifest.json").read_text(encoding="utf-8")
    assert build.main(["--out", str(tmp_path)]) == 0     # builds reused (not due yet)
    assert (tmp_path / "manifest.json").read_text(encoding="utf-8") == before


def test_bad_data_keeps_previous_files(tmp_path, offline):
    assert build.main(["--out", str(tmp_path), "--builds", "force"]) == 0
    good = (tmp_path / "stats_glory.json").read_text(encoding="utf-8")
    # Simulate the source suddenly returning All-Ranks data.
    for r in offline["official"]["mt0"]:
        r["data"]["bigrank"] = "101"
    assert build.main(["--out", str(tmp_path)]) == 1
    assert (tmp_path / "stats_glory.json").read_text(encoding="utf-8") == good


def test_hero_count_drop_is_blocked(tmp_path, offline):
    assert build.main(["--out", str(tmp_path), "--builds", "force"]) == 0
    offline["official"]["heroes"] = offline["official"]["heroes"][:6]
    assert build.main(["--out", str(tmp_path)]) == 1


def test_fallback_when_official_fails(tmp_path, offline, monkeypatch):
    assert build.main(["--out", str(tmp_path), "--builds", "force"]) == 0
    heroes = json.loads((tmp_path / "heroes.json").read_text(encoding="utf-8"))["heroes"]
    # mlbbhub stats for exactly the fixture heroes, in percent like the real API
    payload = {"rank": "mythical_glory", "lastUpdated": "2026-11-14T22:25:23.040Z",
               "heroes": [{"slug": h["slug"], "winRate": 50 + i * 0.5, "pickRate": 0.4, "banRate": 1.0 + i}
                          for i, h in enumerate(heroes)]}
    monkeypatch.setattr(mlbbhub.HubClient, "stats", lambda self: payload)
    offline["official"] = None
    assert build.main(["--out", str(tmp_path)]) == 0
    stats = json.loads((tmp_path / "stats_glory.json").read_text(encoding="utf-8"))
    assert stats["source"] == "mlbbhub.com"
    manifest = json.loads((tmp_path / "manifest.json").read_text(encoding="utf-8"))
    assert any("fallback" in w for w in manifest["warnings"])
    # heroes/matchups were reused from the previous good run
    assert json.loads((tmp_path / "heroes.json").read_text(encoding="utf-8"))["heroes"] == heroes
