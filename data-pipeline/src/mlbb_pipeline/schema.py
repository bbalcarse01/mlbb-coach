"""Versioned schema for every JSON file the app downloads.

Bump SCHEMA_VERSION whenever a field is renamed/removed or its meaning changes.
Adding a new optional field does not need a bump.
All rates are fractions in [0, 1] (0.53 = 53%), never percentages.
"""
from __future__ import annotations

import re
from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

SCHEMA_VERSION = 1

Lane = Literal["exp", "gold", "mid", "jungle", "roam"]
DamageType = Literal["physical", "magic", "mixed"]
Tag = Literal["frontline", "cc", "sustain"]
Rate = Field(ge=0.0, le=1.0)
Delta = Field(ge=-0.5, le=0.5)


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)


class FileHeader(Strict):
    schema_version: Literal[1] = SCHEMA_VERSION
    generated_at: datetime
    source: str


# ---------- heroes.json ----------
class Hero(Strict):
    id: int = Field(gt=0)
    name: str = Field(min_length=1)
    slug: str
    roles: list[str] = Field(min_length=1)          # official classes: Fighter, Mage, ...
    lanes: list[Lane]                                # may be empty for brand-new heroes
    damage_type: DamageType
    tags: list[Tag]
    specialities: list[str]                          # raw official labels (Burst, Regen, ...)
    icon_url: str

    @field_validator("slug")
    @classmethod
    def _slug(cls, v: str) -> str:
        if not re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*", v):
            raise ValueError(f"bad slug {v!r}")
        return v


class HeroesFile(FileHeader):
    heroes: list[Hero] = Field(min_length=1)

    @model_validator(mode="after")
    def _unique(self):
        ids = [h.id for h in self.heroes]
        if len(ids) != len(set(ids)):
            raise ValueError("duplicate hero ids")
        return self


# ---------- stats_glory.json ----------
class HeroStat(Strict):
    hero_id: int
    win_rate: float = Rate
    pick_rate: float = Rate
    ban_rate: float = Rate
    sample_size: int | None = None   # neither source publishes match counts; app uses pick_rate as proxy


class StatsFile(FileHeader):
    bracket: Literal["Mythical Glory+"]
    period_days: int = Field(gt=0)
    patch: str | None = None
    fetched_at: datetime            # when the source last refreshed its numbers
    stats: list[HeroStat] = Field(min_length=1)


# ---------- matchups.json ----------
class Matchup(Strict):
    hero_id: int
    vs_hero_id: int
    delta: float = Delta

    @model_validator(mode="after")
    def _distinct(self):
        if self.hero_id == self.vs_hero_id:
            raise ValueError("hero cannot face itself")
        return self


class MatchupsFile(FileHeader):
    bracket: Literal["Mythical Glory+"]
    period_days: int
    semantics: str = (
        "delta = change in hero_id's win rate when facing vs_hero_id. "
        "Positive = hero_id is favoured (it counters vs_hero_id). Sparse: only each hero's top/bottom 5."
    )
    matchups: list[Matchup]


# ---------- synergy.json ----------
class SynergyPair(Strict):
    hero_a: int
    hero_b: int
    delta: float = Delta

    @model_validator(mode="after")
    def _ordered(self):
        if not self.hero_a < self.hero_b:
            raise ValueError("synergy pairs must have hero_a < hero_b")
        return self


class SynergyFile(FileHeader):
    bracket: Literal["Mythical Glory+"]
    period_days: int
    semantics: str = (
        "delta = win-rate change when hero_a and hero_b are on the same team. Symmetric. "
        "Sparse: only each hero's top/bottom 5 teammates."
    )
    pairs: list[SynergyPair]


# ---------- builds.json ----------
class Emblem(Strict):
    name: str
    talents: list[str]


class FlexItem(Strict):
    item: str
    replaces: str | None
    trigger: str            # plain-English condition, e.g. "Use against healing ..."


class Build(Strict):
    name: str
    lane: Lane | None
    emblem: Emblem
    spell: str
    items: list[str] = Field(min_length=1)
    core_items: list[str]
    flex_items: list[FlexItem]


class HeroBuilds(Strict):
    hero_id: int
    builds: list[Build] = Field(min_length=1)
    build_patch: str | None = None
    stale: bool = False      # source flagged the guide as older than the current patch


class BuildsFile(FileHeader):
    current_patch: str | None = None
    heroes: list[HeroBuilds]


# ---------- role_pools.json ----------
class RolePoolsFile(FileHeader):
    lanes: dict[Lane, list[int]]
    classes: dict[str, list[int]]


# ---------- ranks.json ----------
class RankData(Strict):
    key: str                          # epic, legend, mythic, honor
    name: str                         # as shown on the official site
    fetched_at: datetime
    stats: list[HeroStat] = Field(min_length=1)
    matchups: list[Matchup]
    pairs: list[SynergyPair]


class RanksFile(FileHeader):
    period_days: int
    semantics: str = ("Same meaning as stats_glory.json / matchups.json / synergy.json, one entry per rank bracket. "
                      "Mythical Glory+ stays in those files. Never All-Ranks data.")
    ranks: list[RankData] = Field(min_length=1)


# ---------- manifest.json ----------
class FileEntry(Strict):
    sha256: str
    bytes: int


class Manifest(FileHeader):
    files: dict[str, FileEntry]
    warnings: list[str] = []
