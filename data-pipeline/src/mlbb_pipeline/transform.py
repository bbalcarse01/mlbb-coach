"""Pure functions: raw source records -> schema models. No network here, so it is easy to test."""
from __future__ import annotations

import re
from collections import defaultdict
from datetime import datetime, timezone

from . import schema as S


def slugify(name: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", name.lower().replace("'", "").replace("’", "")).strip("-")


def _clean(xs) -> list[str]:
    return [str(x).strip() for x in (xs or []) if x and str(x).strip()]


# ---------------- heroes ----------------
def damage_type(roles: list[str], specs: list[str], tag_cfg: dict) -> str:
    if any(s in tag_cfg["mixed_specialities"] for s in specs):
        return "mixed"
    if any(r in tag_cfg["magic_roles"] for r in roles) or any(s in tag_cfg["magic_specialities"] for s in specs):
        return "magic"
    return "physical"


def hero_tags(roles: list[str], specs: list[str], tag_cfg: dict) -> list[str]:
    tags = []
    if any(r in tag_cfg["frontline_roles"] for r in roles):
        tags.append("frontline")
    if any(s in tag_cfg["cc_specialities"] for s in specs):
        tags.append("cc")
    if any(s in tag_cfg["sustain_specialities"] for s in specs):
        tags.append("sustain")
    return tags


def heroes_from_official(records: list[dict], cfg: dict, overrides: dict) -> tuple[list[S.Hero], list[str]]:
    lane_map = cfg["lanes"]["official"]
    dmg_over = overrides.get("damage_type", {})
    extra_lanes = overrides.get("extra_lanes", {})
    heroes, warnings = [], []
    for r in records:
        d = r.get("data", r)
        try:
            hid = int(d["hero_id"])
            hd = d["hero"]["data"]
            name = str(hd["name"]).strip()
        except (KeyError, TypeError, ValueError):
            warnings.append(f"skipped malformed hero record: {str(r)[:120]}")
            continue
        roles = _clean(hd.get("sortlabel"))
        specs = _clean(hd.get("speciality"))
        slug = slugify(name)
        lanes = [lane_map[x] for x in _clean(hd.get("roadsortlabel")) if x in lane_map]
        lanes += [x for x in extra_lanes.get(slug, []) if x not in lanes]
        if not roles:
            warnings.append(f"hero {name} has no role; skipped")
            continue
        heroes.append(S.Hero(
            id=hid, name=name, slug=slug, roles=roles, lanes=lanes,
            damage_type=dmg_over.get(slug) or damage_type(roles, specs, cfg["tags"]),
            tags=hero_tags(roles, specs, cfg["tags"]),
            specialities=specs, icon_url=str(hd.get("head") or ""),
        ))
    heroes.sort(key=lambda h: h.id)
    return heroes, warnings


# ---------------- official rank records ----------------
def _check_bracket(d: dict, cfg: dict) -> None:
    got = str(d.get("bigrank"))
    want = cfg["bracket"]["official_bigrank"]
    if got != want:
        raise ValueError(f"record is bigrank={got}, expected {want} ({cfg['bracket']['name']}). Refusing other-rank data.")


def stats_from_official(records: list[dict], cfg: dict) -> tuple[list[S.HeroStat], datetime]:
    stats, updated = {}, 0
    for r in records:
        d = r["data"]
        _check_bracket(d, cfg)
        hid = int(d["main_heroid"])
        stats[hid] = S.HeroStat(
            hero_id=hid,
            win_rate=round(float(d["main_hero_win_rate"]), 6),
            pick_rate=round(float(d["main_hero_appearance_rate"]), 6),
            ban_rate=round(float(d["main_hero_ban_rate"]), 6),
        )
        updated = max(updated, int(r.get("_updatedAt") or 0))
    fetched = datetime.fromtimestamp(updated / 1000, tz=timezone.utc) if updated else datetime.now(timezone.utc)
    return [stats[k] for k in sorted(stats)], fetched


def _pairs(records: list[dict], cfg: dict):
    """Yield (main_hero, other_hero, increase_win_rate) from top+bottom lists."""
    for r in records:
        d = r["data"]
        _check_bracket(d, cfg)
        main = int(d["main_heroid"])
        for key in ("sub_hero", "sub_hero_last"):
            for s in d.get(key) or []:
                try:
                    other = int(s["heroid"])
                    inc = float(s["increase_win_rate"])
                except (KeyError, TypeError, ValueError):
                    continue
                if other and other != main:
                    yield main, other, inc


def matchups_from_official(records: list[dict], cfg: dict) -> list[S.Matchup]:
    """match_type 0. In hero M's record, entry S with increase d means S's win rate changes by d
    when facing M ("Best Counters" d>0, the heroes M beats d<0). So delta(S vs M) = d, delta(M vs S) = -d.
    The same pair can appear from both heroes' records; we average."""
    acc: dict[tuple[int, int], list[float]] = defaultdict(list)
    for main, other, inc in _pairs(records, cfg):
        acc[(other, main)].append(inc)
        acc[(main, other)].append(-inc)
    # |delta| > 0.5 only happens with a handful of games (low ranks): noise, skipped.
    return [S.Matchup(hero_id=a, vs_hero_id=b, delta=round(sum(v) / len(v), 6))
            for (a, b), v in sorted(acc.items()) if abs(sum(v) / len(v)) <= 0.5]


def synergy_from_official(records: list[dict], cfg: dict) -> list[S.SynergyPair]:
    """match_type 1 (compatibility). Symmetric: average both directions."""
    acc: dict[tuple[int, int], list[float]] = defaultdict(list)
    for main, other, inc in _pairs(records, cfg):
        acc[(min(main, other), max(main, other))].append(inc)
    return [S.SynergyPair(hero_a=a, hero_b=b, delta=round(sum(v) / len(v), 6))
            for (a, b), v in sorted(acc.items()) if abs(sum(v) / len(v)) <= 0.5]


# ---------------- mlbbhub ----------------
def stats_from_hub(payload: dict, slug_to_id: dict[str, int]) -> tuple[list[S.HeroStat], list[str]]:
    out, warnings = [], []
    for h in payload.get("heroes", []):
        hid = slug_to_id.get(h.get("slug"))
        if hid is None:
            warnings.append(f"mlbbhub hero {h.get('slug')!r} not in heroes.json")
            continue
        out.append(S.HeroStat(hero_id=hid, win_rate=round(h["winRate"] / 100, 6),
                              pick_rate=round(h["pickRate"] / 100, 6), ban_rate=round(h["banRate"] / 100, 6)))
    out.sort(key=lambda s: s.hero_id)
    return out, warnings


def _name(x) -> str | None:
    return (x or {}).get("name") if isinstance(x, dict) else None


def builds_from_hub(hero_id: int, page: dict, cfg: dict) -> S.HeroBuilds | None:
    lane_map = cfg["lanes"]["hub"]
    builds = []
    for b in page.get("builds", [])[: cfg["mlbbhub"]["max_builds_per_hero"]]:
        items = [i["name"] for i in b.get("items") or [] if i.get("name")]
        spell = _name(b.get("spell"))
        emblem = b.get("emblem") or {}
        if not items or not spell or not emblem.get("name"):
            continue
        builds.append(S.Build(
            name=b.get("name") or "Build",
            lane=lane_map.get(str(b.get("roleContext") or "").upper()),
            emblem=S.Emblem(name=emblem["name"], talents=[t["name"] for t in emblem.get("talents") or [] if t.get("name")]),
            spell=spell,
            items=items,
            core_items=[i["name"] for i in b.get("coreItems") or [] if i.get("name")],
            flex_items=[S.FlexItem(item=_name(f.get("item")), replaces=_name(f.get("replace")), trigger=f.get("trigger") or "")
                        for f in b.get("flexItems") or [] if _name(f.get("item"))],
        ))
    if not builds:
        return None
    return S.HeroBuilds(hero_id=hero_id, builds=builds, build_patch=page.get("build_patch"), stale=bool(page.get("stale")))


# ---------------- role pools ----------------
def role_pools(heroes: list[S.Hero], builds: list[S.HeroBuilds]) -> tuple[dict, dict]:
    lanes: dict[str, set[int]] = {k: set() for k in ("exp", "gold", "mid", "jungle", "roam")}
    classes: dict[str, set[int]] = defaultdict(set)
    known = {h.id for h in heroes}
    for h in heroes:
        for ln in h.lanes:
            lanes[ln].add(h.id)
        for r in h.roles:
            classes[r.lower()].add(h.id)
    for hb in builds:  # a hero with a dedicated build for a lane is playable there
        if hb.hero_id in known:
            for b in hb.builds:
                if b.lane:
                    lanes[b.lane].add(hb.hero_id)
    return ({k: sorted(v) for k, v in lanes.items()}, {k: sorted(v) for k, v in sorted(classes.items())})
