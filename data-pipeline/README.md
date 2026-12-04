# Data pipeline (Phase 0)

Builds the JSON files the app downloads. Runs daily on GitHub Actions (`.github/workflows/data.yml`)
and writes to `/data` at the repo root.

## Sources (what we found, Nov 2026)

| Data | Source | How |
|---|---|---|
| Hero list, roles, lanes, specialities, icons | mobilelegends.com (official) | API behind `/hero`, source `2756564` |
| Win / pick / ban rate, **Mythical Glory+** | official `/rank` | source `2756569` (7 days), filter `bigrank = "9"` |
| Same + counters + team-ups for Epic / Legend / Mythic / Mythical Honor → `ranks.json` | official `/rank` | `bigrank` 5 / 6 / 7 / 8 (set in `config.json` → `extra_brackets`). A rank whose data looks wrong keeps its previous copy. |
| Counters (matchups) | official | same source, `match_type = 0`: each hero's top-5 and bottom-5 |
| Teammate synergy | official | same source, `match_type = 1` ("Compatibility") |
| Builds: emblem, talents, spell, items, flex items | mlbbhub.com `/heroes/<slug>` | refreshed weekly (`builds_refresh_days`) |
| Stats fallback | mlbbhub.com `/api/stats?rank=mythical_glory` | used only if the official site fails |

The official API signs its requests, so we don't call it from plain Python. We open the real page in
headless Chromium (Playwright), reuse the headers the page itself sends, and make about 15 small
requests a day, with a delay between each. For mlbbhub we follow robots.txt (checked at runtime)
and wait 3 seconds between pages.

**Limitations to know about**
- Neither source publishes match counts, so `sample_size` is `null`. The recommender will use pick
  rate as a stand-in when shrinking win rates toward 50%.
- Matchups and synergy are **sparse**: only each hero's 5 best and 5 worst. Pairs that aren't listed
  count as neutral (0).
- `damage_type` comes from role and tags, plus the hand-written corrections in `overrides.json`.
  If one is wrong, fix it there.

## Files (schema v1, see `src/mlbb_pipeline/schema.py`)

`heroes.json`, `stats_glory.json`, `matchups.json`, `synergy.json`, `builds.json`, `role_pools.json`,
plus `manifest.json` (SHA-256 of each file, plus warnings). All rates are fractions (0.53 = 53%).

## Safety net
Nothing in `/data` changes unless every file passes the pydantic schema **and** the sanity checks in
`checks.py` (hero count, rate ranges, no All-Ranks data, build coverage, lane pool sizes). If a run
fails, the old files stay, and the workflow opens (or comments on) a GitHub issue labelled `data-pipeline`.

## Run it on your PC
```bash
cd data-pipeline
py -3.12 -m venv .venv
.venv/Scripts/python -m pip install -e ".[dev]"
.venv/Scripts/python -m playwright install chromium
.venv/Scripts/python -m pytest -q                 # offline tests
.venv/Scripts/python -m mlbb_pipeline.build       # live run -> ../data
```
Options: `--builds force|skip|auto`, `--no-official` (tries the fallback), `--out <dir>`.

## Tuning
All numbers live in `config.json`: period (1 or 7 days), delays, tag rules, lane names, and check
thresholds. If MLBB changes its site, `tests/record_fixtures.py` re-captures the test fixtures.
