# vision (Android side)

`ScreenReader.kt` reads a draft-screen image fully on the phone:
- **Text** (phase title, hero-name banners, "Your Turn To Pick", "Proceed to: Exp Lane") via Google ML Kit's
  bundled, offline text recognizer.
- **Pixels** (ban icons, lane icons, your yellow name) via the pure-Kotlin readers in
  `app/core/.../vision/` (unit-tested on a PC against `/test-data`).
- `HeroIconStore` downloads the official hero icons once into private app storage (used to recognise bans).

Screen positions and thresholds: `app/core/src/main/resources/vision/layout_config.json`.
Lane symbol templates: `app/core/src/main/resources/vision/lane_glyphs.json`.
