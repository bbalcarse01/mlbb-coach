# MLBB Draft Coach

Personal Android app that suggests the best hero, emblem, spell and build for your role during the
MLBB draft, using Mythical Glory+ data. See [CLAUDE.md](CLAUDE.md) for the full spec and ban-safety rules.

| Folder | What |
|---|---|
| `app/` | Android app (Kotlin + Jetpack Compose). Open the **repo root** in Android Studio. |
| `app/core/` | Pure-Kotlin module: data models + recommender + `recommend/weights.json`. No Android code. |
| `data-pipeline/` | Python scripts that build the daily data. See its README. |
| `data/` | The generated JSON the app downloads (committed by the daily GitHub Action, also bundled in the APK). |
| `test-data/` | Draft screenshots + labels for recognition tests (Phase 2). |

## Status
- Phase 0 (data pipeline) — done.
- Phase 1 (manual-entry screen + recommender) — done, runs on the phone.
- Phase 2 (screen recognition) — engine done: 100% on the 19 labelled screenshots (bans, your row, lane,
  phase, pick banners, your turn). "Read draft screenshot" button in the app. Picks are read from the
  hero-name banner at lock-in; skinned portraits are not recognised yet.

## Running the recommender tests
Needs only Java 17 (Android Studio's bundled one works):
```bash
./gradlew -PcoreOnly :core:test
```
`-PcoreOnly` skips the Android module so no Android SDK is required.

## Tuning the coach
Edit `app/core/src/main/resources/recommend/weights.json`: component weights, how hard win rates are
pulled toward 50%, team-gap bonuses, reason thresholds, and the item-swap rules (keywords, fallback items,
items that already cover a need). No code change needed.

## Data source for the app
`app/src/main/assets/data_source.json` holds the URL the app downloads fresh data from. Until it points
at your repo, the app uses the copy bundled at build time.
