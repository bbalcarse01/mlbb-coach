"""Loads config.json / overrides.json. All tunable numbers live there, not in code."""
from __future__ import annotations

import json
from pathlib import Path

PIPELINE_DIR = Path(__file__).resolve().parents[2]
REPO_DIR = PIPELINE_DIR.parent
DEFAULT_OUT = REPO_DIR / "data"


def load_json(path: Path) -> dict:
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def load_config(path: Path | None = None) -> dict:
    return load_json(path or PIPELINE_DIR / "config.json")


def load_overrides(path: Path | None = None) -> dict:
    p = path or PIPELINE_DIR / "overrides.json"
    return load_json(p) if p.exists() else {}
