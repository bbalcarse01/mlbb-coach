import json
from pathlib import Path

import pytest

from mlbb_pipeline.config import load_config, load_overrides

FIX = Path(__file__).parent / "fixtures"


def load(name: str):
    text = (FIX / name).read_text(encoding="utf-8")
    return text if name.endswith(".html") else json.loads(text)


@pytest.fixture
def cfg():
    return load_config()


@pytest.fixture
def overrides():
    return load_overrides()


@pytest.fixture
def official():
    return {"heroes": load("official_heroes.json"), "mt0": load("official_mt0.json"), "mt1": load("official_mt1.json")}
