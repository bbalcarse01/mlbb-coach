# Test data for screen recognition

Real draft screenshots from Dean's POCO F8 Ultra (2608×1200), used by the PC tests in
`app/core/src/test/kotlin/com/dean/mlbbcoach/vision/`.

| File | What |
|---|---|
| `gameNN_shotNN.jpg` | Full-size draft screenshots. |
| `gameNN_video.mp4` | Screen recordings (game 2 is cut and shrunk; game 3 is 800×480). Used for replay checks only. |
| `labels.json` | The correct answers per screenshot: bans, your row, your lane, phase, name banners, your turn. |
| `ocr_windows.json` | Text read from each screenshot by Windows' built-in OCR (`tools/ocr_windows.ps1`). Stands in for the phone's ML Kit text reader in PC tests. |

## Adding screenshots
1. Copy new `.jpg` files here.
2. Re-run the OCR: `powershell -File tools/ocr_windows.ps1 -Paths (Get-ChildItem test-data/*.jpg).FullName > test-data/ocr_windows.json`
   (then wrap it as `{"images": ...}` like the existing file).
3. Add the correct answers to `labels.json`.
4. `./gradlew -PcoreOnly :core:test` prints an accuracy table.

## Replaying a video
Extract 1 frame per second at screen size, OCR them into `ocr.json` in the same folder, then
`./gradlew -PcoreOnly :core:test --tests '*ReplayTest*' -PreplayDir=<folder>` prints what the tracker
saw over time.
