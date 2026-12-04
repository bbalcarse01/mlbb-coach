"""Sanity checks run after pydantic validation and before anything is written.

Errors block the commit (old files stay, GitHub issue gets opened).
Warnings are recorded in manifest.json but don't block.
"""
from __future__ import annotations

from . import schema as S


def run_checks(heroes: S.HeroesFile, stats: S.StatsFile, matchups: S.MatchupsFile, synergy: S.SynergyFile | None,
               builds: S.BuildsFile, pools: S.RolePoolsFile, cfg: dict,
               prev_heroes: S.HeroesFile | None) -> tuple[list[str], list[str]]:
    c = cfg["checks"]
    errors: list[str] = []
    warnings: list[str] = []
    ids = {h.id for h in heroes.heroes}

    # Hero count
    n = len(ids)
    if n < c["min_heroes"]:
        errors.append(f"only {n} heroes (minimum {c['min_heroes']})")
    if prev_heroes:
        prev_n = len(prev_heroes.heroes)
        if prev_n and (prev_n - n) / prev_n > c["max_hero_drop_ratio"]:
            errors.append(f"hero count dropped from {prev_n} to {n}")

    # Stats
    lo, hi = c["win_rate_range"]
    stat_ids = {s.hero_id for s in stats.stats}
    unknown = stat_ids - ids
    if unknown:
        errors.append(f"stats reference unknown hero ids: {sorted(unknown)[:10]}")
    missing = ids - stat_ids
    if len(missing) > n * c["max_hero_drop_ratio"]:
        errors.append(f"{len(missing)} heroes have no stats")
    elif missing:
        warnings.append(f"{len(missing)} heroes have no stats: {sorted(missing)[:10]}")
    odd = [s.hero_id for s in stats.stats if not lo <= s.win_rate <= hi]
    if len(odd) > 3:
        errors.append(f"{len(odd)} heroes have win rates outside {lo}-{hi} (data looks wrong)")
    if stats.stats and all(s.win_rate == stats.stats[0].win_rate for s in stats.stats):
        errors.append("all win rates are identical")
    if stats.stats and not any(s.ban_rate > 0 for s in stats.stats):
        errors.append("no hero has a ban rate > 0")

    # Matchups / synergy
    if len(matchups.matchups) < c["min_matchups"]:
        errors.append(f"only {len(matchups.matchups)} matchups (minimum {c['min_matchups']})")
    bad = {m.hero_id for m in matchups.matchups} | {m.vs_hero_id for m in matchups.matchups}
    if bad - ids:
        warnings.append(f"matchups mention unknown hero ids {sorted(bad - ids)[:10]}")
    if synergy is None:
        warnings.append("synergy.json omitted (no source data); app should use weight 0")
    elif len(synergy.pairs) < c["min_synergy_pairs"]:
        errors.append(f"only {len(synergy.pairs)} synergy pairs (minimum {c['min_synergy_pairs']})")

    # Builds
    covered = {b.hero_id for b in builds.heroes} & ids
    coverage = len(covered) / n if n else 0
    if coverage < c["min_build_coverage"]:
        errors.append(f"builds cover only {coverage:.0%} of heroes (minimum {c['min_build_coverage']:.0%})")
    elif coverage < 1:
        warnings.append(f"{n - len(covered)} heroes have no build: {sorted(ids - covered)[:10]}")
    stale = sum(1 for b in builds.heroes if b.stale)
    if stale:
        warnings.append(f"{stale} hero builds are flagged stale by the source (older than current patch)")

    # Role pools
    for lane, members in pools.lanes.items():
        if len(members) < c["min_pool_size"]:
            errors.append(f"lane pool {lane!r} has only {len(members)} heroes")

    return errors, warnings


def check_rank(r: S.RankData, ids: set[int], cfg: dict) -> list[str]:
    """Errors for one extra rank bracket (that bracket is then kept from the previous run)."""
    c = cfg["checks"]
    errors = []
    lo, hi = c["win_rate_range"]
    if len(r.stats) < c["min_heroes"]:
        errors.append(f"{r.name}: only {len(r.stats)} hero stats")
    if sum(1 for s in r.stats if not lo <= s.win_rate <= hi) > 3:
        errors.append(f"{r.name}: win rates out of range")
    if r.stats and all(s.win_rate == r.stats[0].win_rate for s in r.stats):
        errors.append(f"{r.name}: all win rates identical")
    if {s.hero_id for s in r.stats} - ids:
        errors.append(f"{r.name}: unknown hero ids in stats")
    if len(r.matchups) < c["min_matchups"]:
        errors.append(f"{r.name}: only {len(r.matchups)} matchups")
    if len(r.pairs) < c["min_synergy_pairs"]:
        errors.append(f"{r.name}: only {len(r.pairs)} synergy pairs")
    return errors
