"""Entry point: fetch -> transform -> validate -> check -> write.

    python -m mlbb_pipeline.build                 # normal daily run
    python -m mlbb_pipeline.build --builds force  # also refresh all builds now
    python -m mlbb_pipeline.build --no-official   # test the mlbbhub fallback

Nothing in the output folder changes unless every file validates and passes checks.
Exit code 0 = new data written (or unchanged), 1 = failed (old data kept).
"""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
import tempfile
import traceback
from datetime import datetime, timedelta, timezone
from pathlib import Path

from pydantic import BaseModel, ValidationError

from . import schema as S
from . import transform as T
from .checks import check_rank, run_checks
from .config import DEFAULT_OUT, load_config, load_overrides

FILES = {
    "heroes.json": S.HeroesFile,
    "stats_glory.json": S.StatsFile,
    "matchups.json": S.MatchupsFile,
    "synergy.json": S.SynergyFile,
    "builds.json": S.BuildsFile,
    "role_pools.json": S.RolePoolsFile,
    "ranks.json": S.RanksFile,
}


def log(msg: str) -> None:
    print(msg, flush=True)


def load_previous(out: Path) -> dict[str, BaseModel]:
    prev = {}
    for name, model in FILES.items():
        p = out / name
        if p.exists():
            try:
                prev[name] = model.model_validate_json(p.read_text(encoding="utf-8"))
            except ValidationError as e:
                log(f"  previous {name} does not match schema, ignoring it ({e.error_count()} errors)")
    return prev


def dump(model: BaseModel) -> str:
    return json.dumps(model.model_dump(mode="json"), ensure_ascii=False, indent=1) + "\n"


def content_changed(new: dict[str, str], out: Path) -> bool:
    """Ignore generated_at when comparing, so we don't commit every day for nothing."""
    def strip(text: str) -> object:
        d = json.loads(text)
        d.pop("generated_at", None)
        return d
    for name, text in new.items():
        p = out / name
        if not p.exists() or strip(p.read_text(encoding="utf-8")) != strip(text):
            return True
    return any((out / n).exists() and n not in new for n in FILES)


def fetch_official(cfg: dict) -> dict | None:
    from .sources.official import OfficialClient
    try:
        with OfficialClient(cfg) as c:
            log("  official: heroes")
            heroes = c.heroes()
            log(f"    {len(heroes)} records")
            log("  official: Glory+ counters (match_type 0)")
            mt0 = c.rank_records(0)
            log(f"    {len(mt0)} records")
            log("  official: Glory+ compatibility (match_type 1)")
            mt1 = c.rank_records(1)
            log(f"    {len(mt1)} records")
            extra = {}
            for b in cfg.get("extra_brackets", []):
                try:
                    log(f"  official: {b['name']} counters + compatibility")
                    extra[b["key"]] = (c.rank_records(0, b["official_bigrank"]), c.rank_records(1, b["official_bigrank"]))
                except Exception as e:  # noqa: BLE001 - one rank failing keeps that rank's previous data
                    log(f"    {b['name']} FAILED: {e}")
        return {"heroes": heroes, "mt0": mt0, "mt1": mt1, "extra": extra}
    except Exception as e:  # noqa: BLE001 - any failure means "use fallback"
        log(f"  official source FAILED: {e}")
        traceback.print_exc()
        return None


def builds_due(prev: S.BuildsFile | None, mode: str, cfg: dict, now: datetime) -> bool:
    if mode == "force":
        return True
    if mode == "skip":
        return False
    if prev is None:
        return True
    return now - prev.generated_at >= timedelta(days=cfg["mlbbhub"]["builds_refresh_days"])


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=DEFAULT_OUT)
    ap.add_argument("--builds", choices=["auto", "force", "skip"], default="auto")
    ap.add_argument("--no-official", action="store_true", help="skip the official site (tests fallback)")
    args = ap.parse_args(argv)

    cfg, overrides = load_config(), load_overrides()
    now = datetime.now(timezone.utc).replace(microsecond=0)
    out: Path = args.out
    out.mkdir(parents=True, exist_ok=True)
    prev = load_previous(out)
    warnings: list[str] = []
    sources: set[str] = set()

    try:
        log("1/5 fetching official data")
        off = None if args.no_official else fetch_official(cfg)

        # ---- heroes ----
        log("2/5 heroes + stats")
        if off:
            hero_list, w = T.heroes_from_official(off["heroes"], cfg, overrides)
            warnings += w
            heroes = S.HeroesFile(generated_at=now, source="mobilelegends.com", heroes=hero_list)
        elif "heroes.json" in prev:
            heroes = prev["heroes.json"]
            warnings.append("heroes.json reused from previous run (official source failed)")
        else:
            raise RuntimeError("no hero list: official source failed and no previous heroes.json")
        slug_to_id = {h.slug: h.id for h in heroes.heroes}

        # ---- stats ----
        from .sources.mlbbhub import HubClient
        with HubClient(cfg) as hub:
            if off:
                stat_list, fetched_at = T.stats_from_official(off["mt0"], cfg)
                stats_source = "mobilelegends.com"
            else:
                log("  stats fallback: mlbbhub /api/stats")
                payload = hub.stats()
                stat_list, w = T.stats_from_hub(payload, slug_to_id)
                warnings += w
                fetched_at = datetime.fromisoformat(payload["lastUpdated"].replace("Z", "+00:00"))
                stats_source = "mlbbhub.com"
                warnings.append("stats came from mlbbhub fallback")
            sources.add(stats_source)

            # ---- builds ----
            log("3/5 builds")
            prev_builds: S.BuildsFile | None = prev.get("builds.json")  # type: ignore[assignment]
            if builds_due(prev_builds, args.builds, cfg, now):
                by_id = {b.hero_id: b for b in (prev_builds.heroes if prev_builds else [])}
                current_patch = prev_builds.current_patch if prev_builds else None
                failures = 0
                for i, h in enumerate(heroes.heroes, 1):
                    try:
                        page = hub.hero_page(h.slug)
                        hb = T.builds_from_hub(h.id, page, cfg)
                        current_patch = page.get("current_patch") or current_patch
                        if hb:
                            by_id[h.id] = hb
                        else:
                            warnings.append(f"no builds found on mlbbhub for {h.name}")
                    except Exception as e:  # noqa: BLE001
                        failures += 1
                        warnings.append(f"builds fetch failed for {h.name}: {e}")
                    if i % 20 == 0:
                        log(f"    {i}/{len(heroes.heroes)} hero pages")
                builds = S.BuildsFile(generated_at=now, source="mlbbhub.com", current_patch=current_patch,
                                      heroes=[by_id[k] for k in sorted(by_id) if k in slug_to_id.values()])
                sources.add("mlbbhub.com")
            elif prev_builds:
                builds = prev_builds
                log(f"  reusing builds from {prev_builds.generated_at:%Y-%m-%d}")
            else:
                raise RuntimeError("builds skipped but no previous builds.json exists")

        stats = S.StatsFile(generated_at=now, source=stats_source, bracket=cfg["bracket"]["name"],
                            period_days=cfg["period_days"], patch=builds.current_patch,
                            fetched_at=fetched_at, stats=stat_list)

        # ---- matchups & synergy ----
        log("4/5 matchups + synergy")
        common = dict(generated_at=now, bracket=cfg["bracket"]["name"], period_days=cfg["period_days"])
        synergy: S.SynergyFile | None
        if off:
            matchups = S.MatchupsFile(source="mobilelegends.com", matchups=T.matchups_from_official(off["mt0"], cfg), **common)
            pairs = T.synergy_from_official(off["mt1"], cfg)
            synergy = S.SynergyFile(source="mobilelegends.com", pairs=pairs, **common) if pairs else None
        else:
            if "matchups.json" not in prev:
                raise RuntimeError("no matchups: official source failed and no previous matchups.json")
            matchups = prev["matchups.json"]  # type: ignore[assignment]
            synergy = prev.get("synergy.json")  # type: ignore[assignment]
            warnings.append("matchups/synergy reused from previous run (official source failed)")

        # ---- other rank brackets (Epic .. Mythical Honor) ----
        prev_ranks: S.RanksFile | None = prev.get("ranks.json")  # type: ignore[assignment]
        prev_by_key = {r.key: r for r in (prev_ranks.ranks if prev_ranks else [])}
        ids = {h.id for h in heroes.heroes}
        rank_list: list[S.RankData] = []
        for b in cfg.get("extra_brackets", []):
            got = (off or {}).get("extra", {}).get(b["key"])
            new = None
            if got:
                try:
                    bcfg = {**cfg, "bracket": {**cfg["bracket"], **b}}
                    st, fetched = T.stats_from_official(got[0], bcfg)
                    new = S.RankData(key=b["key"], name=b["name"], fetched_at=fetched, stats=st,
                                     matchups=T.matchups_from_official(got[0], bcfg),
                                     pairs=T.synergy_from_official(got[1], bcfg))
                    errs = check_rank(new, ids, cfg)
                    if errs:
                        warnings.extend(errs)
                        new = None
                except (ValidationError, ValueError) as e:
                    warnings.append(f"{b['name']}: {e}")
                    new = None
            if new is None and b["key"] in prev_by_key:
                warnings.append(f"{b['name']} data reused from previous run")
                new = prev_by_key[b["key"]]
            if new is not None:
                rank_list.append(new)
        ranks = S.RanksFile(generated_at=now, source="mobilelegends.com", period_days=cfg["period_days"],
                            ranks=rank_list) if rank_list else None

        lanes, classes = T.role_pools(heroes.heroes, builds.heroes)
        pools = S.RolePoolsFile(generated_at=now, source="generated", lanes=lanes, classes=classes)

        # ---- checks ----
        log("5/5 checks")
        errors, w = run_checks(heroes, stats, matchups, synergy, builds, pools, cfg, prev.get("heroes.json"))  # type: ignore[arg-type]
        warnings += w
        for x in warnings:
            log(f"  WARN  {x}")
        if errors:
            for x in errors:
                log(f"  ERROR {x}")
            log("FAILED: data looks wrong, previous files kept.")
            return 1

    except (ValidationError, RuntimeError, ValueError) as e:
        log(f"FAILED: {e}")
        traceback.print_exc()
        log("Previous files kept.")
        return 1

    # ---- write atomically: temp dir first, then move into place ----
    texts = {"heroes.json": dump(heroes), "stats_glory.json": dump(stats), "matchups.json": dump(matchups),
             "builds.json": dump(builds), "role_pools.json": dump(pools)}
    if synergy is not None:
        texts["synergy.json"] = dump(synergy)
    if ranks is not None:
        # compact (no indent): ~4x the size of the Glory files otherwise
        texts["ranks.json"] = json.dumps(ranks.model_dump(mode="json"), ensure_ascii=False, separators=(",", ":")) + "\n"

    if not content_changed(texts, out):
        log("No data changes since last run; nothing written.")
        return 0

    manifest = S.Manifest(
        generated_at=now, source=", ".join(sorted(sources)) or "previous",
        files={n: S.FileEntry(sha256=hashlib.sha256(t.encode("utf-8")).hexdigest(), bytes=len(t.encode("utf-8")))
               for n, t in texts.items()},
        warnings=warnings[:50],
    )
    texts["manifest.json"] = dump(manifest)
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        for name, text in texts.items():
            (Path(tmp) / name).write_text(text, encoding="utf-8", newline="\n")
        for name in texts:
            shutil.move(str(Path(tmp) / name), str(out / name))
    if synergy is None and (out / "synergy.json").exists():
        (out / "synergy.json").unlink()
    log(f"OK: wrote {len(texts)} files to {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
