# MLBB Draft Coach — Project Brief for Claude Code

Personal-use Android app that watches the Mobile Legends: Bang Bang (MLBB) draft screen on the
same phone and suggests the owner's best hero pick for his role — plus emblem, battle spell and
item build — like asking an AI coach. Owner: Dean (single user, not for distribution).

## Non-negotiable guardrails (ban safety)

The app must NEVER interact with the MLBB game. Specifically:
- No overlay windows (`SYSTEM_ALERT_WINDOW` is not used).
- No AccessibilityService, no auto-tapping, no input injection.
- No reading or modifying game memory, files, or network traffic.
- Only passive screen capture via Android's standard MediaProjection API (same as the built-in
  screen recorder) or reading screenshots the user takes himself.
- Full frames never leave the phone. Recognition runs on-device.

If any feature request conflicts with these rules, stop and flag it instead of implementing it.

## Fixed product decisions

| Topic | Decision |
|---|---|
| Platform | Android only, same phone as the game. Kotlin + Jetpack Compose. minSdk 29, targetSdk 35 |
| Main capture mode | **Recording mode**: MediaProjection in a foreground service (`foregroundServiceType="mediaProjection"`) |
| Fallback mode | **Screenshot mode**: user takes a screenshot; app reads the latest image from MediaStore (or via Share intent) |
| Output | Heads-up notification + optional Text-to-Speech voice + full detail screen inside the app |
| Meta bracket | **Owner picks his rank** in the app: Epic, Legend, Mythic, Mythical Honor or Mythical Glory+ (default Glory+). Stats, counters and team-ups come from that rank. Never use All-Ranks data |
| Role | Detect the owner's role from the draft screen; recommend ONLY heroes in that role's pool |
| Data | Daily refreshed JSON produced by a separate Python pipeline; app caches and scores offline |

## Architecture

```
[MediaProjection 1 fps, draft only]  or  [latest screenshot]
        │
        ▼
DraftScreenDetector ── is this the draft screen? (template match on fixed UI anchors)
        │ yes
        ▼
SlotCropper ── crops 10 ban slots, 10 pick slots, role icons, "your turn" indicator
        │        (normalized coordinates from layout_config.json, per aspect ratio)
        ▼
HeroRecognizer ── on-device icon matching (MVP: OpenCV template/ORB; later: TFLite embeddings)
        │
        ▼
DraftStateMachine ── bans, ally picks, enemy picks, my slot, my role, pick order; debounced
        │ (fires only when the state actually changes)
        ▼
Recommender ── scores role-pool heroes still available
        │
        ▼
OutputManager ── notification + TTS + in-app screen (top 3 picks per lane, ban suggestions,
                 counters per enemy hero, whole-draft team report)
```

### Recommender scoring (v1, weights in a config file)

For each candidate in the detected role pool that is not banned or picked:

```
score = 0.35 * meta        (Glory+ win rate, shrunk toward 50% by sample size; small boost for high ban rate)
      + 0.30 * counter     (avg matchup win-rate delta vs revealed enemy picks)
      + 0.15 * synergy     (pair win-rate delta with revealed ally picks)
      + 0.15 * comp_fit    (fills team gaps: magic/physical balance, frontline, crowd control)
      + 0.05 * comfort     (owner's personal hero list, optional)
```

Output per suggestion: hero, score, a one-line reason ("counters Ling and Fanny, team lacks magic
damage"), recommended emblem + talents, battle spell, and core item build (from builds data).
Also adapt one or two items to the enemy comp (e.g., anti-heal vs sustain heroes).

### Recording-mode behaviour
- User taps **Start** in the app → Android's "Start recording?" prompt → service runs.
- Sample at 1 fps only. If the draft screen isn't seen for 3 minutes, or the loading/match screen
  is detected, stop capture automatically and release MediaProjection.
- Minimize CPU: downscale frames, crop before matching, skip frames identical to the last one.
- Ask the user to exempt the app from battery optimization (Xiaomi/Oppo/Vivo kill background apps).

## Data pipeline (`data-pipeline/`, Python 3.11)

Runs daily on GitHub Actions (cron), commits JSON to the repo (served raw or via GitHub Pages).
The app downloads on launch and caches; it works offline with the last good copy.

Sources (in priority order; respect robots.txt and keep request rates low):
1. Official: https://www.mobilelegends.com/rank — page is script-rendered; use Playwright
   (headless) or the JSON endpoint it calls. Filter to the Mythical Glory+ bracket.
2. Fallback: mlbbhub.com statistics / matchups / builds (has a Mythical Glory rank filter).
3. Avoid relying on mlbb.io (listed for sale and may shut down).

Output files (versioned schema, validated with pydantic before commit):
- `heroes.json` — id, name, roles, lanes, damage type, tags (frontline, cc, sustain), icon URL
- `stats_glory.json` — win/pick/ban rate + sample size per hero, patch, fetched_at (Mythical Glory+)
- `ranks.json` — same stats + matchups + synergy for Epic, Legend, Mythic, Mythical Honor (official
  `bigrank` 5/6/7/8; Glory+ = 9; 101 = All-Ranks, never used)
- `matchups.json` — hero-vs-hero win-rate deltas
- `synergy.json` — ally pair deltas (if available; otherwise omit and weight = 0)
- `builds.json` — emblem, talents, spell, core items per hero
- `role_pools.json` — role/lane → hero list (generated, but user can override in the app)

If a fetch fails or data looks wrong (e.g., hero count drops a lot), keep the previous files and
open a GitHub issue instead of committing bad data.

## Repository layout

```
/app                Android app (Gradle, Kotlin, Compose)
  /capture          MediaProjection service, screenshot reader
  /vision           detector, cropper, recognizer, layout_config.json
  /draft            state machine
  /recommend        scoring engine + weights.json
  /output           notifications, TTS, UI
  /data             JSON download, cache, models
/data-pipeline      Python scrapers, schema, GitHub Action
/test-data          real draft screenshots + expected labels (for recognition tests)
```

## Build phases (do in order; each ends with tests passing)

1. **Phase 0 — Data pipeline.** Fetch + validate + write the JSON files; GitHub Action cron.
2. **Phase 1 — Manual MVP.** App screen where the owner taps heroes into ban/pick slots and
   chooses his role → recommender returns top 3 with builds. Unit tests for scoring.
3. **Phase 2 — Screenshot mode.** Recognition on saved screenshots. Target ≥95% slot accuracy on
   `/test-data`.
4. **Phase 3 — Recording mode.** Foreground service, auto-detect draft, debounced updates,
   notification + TTS, auto-stop.
5. **Phase 4 — Polish.** Personal hero pool, match history, weight tuning, Tagalog/English voice
   option.

## Acceptance targets
- Recognition: ≥95% correct hero per slot, ≥98% correct role detection on test screenshots.
- Latency: under 2 s from a draft change to the notification on a mid-range phone.
- No measurable game FPS drop in a normal match (capture stops before the match starts).
- App works offline with cached data.

## Inputs needed from Dean
- 20–30 draft-phase screenshots from his own phone (different sides, pick orders, roles) for
  `/test-data` and `layout_config.json` calibration.
- Phone model / screen resolution. → **POCO F8 Ultra** (Xiaomi HyperOS), screenshots are **2608×1200** landscape (aspect 2.173).
- Optional: his comfort heroes per role.

## Working conventions
- Explain steps plainly; Dean is an engineer but not an Android developer.
- Keep tunable numbers (weights, crop coordinates, thresholds) in config files, not code.
- MLBB UI changes after patches: recalibrating `layout_config.json` must not need a code change.
- Every new APK: send it with SendUserFile AND publish it as a GitHub release (`gh release create vX.Y.Z <apk>`), then give Dean the download link to share. Always-latest page: https://github.com/bbalcarse01/mlbb-coach/releases/latest
