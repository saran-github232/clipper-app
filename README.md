# Clipper Studio Android (`Kotlin` + `XML`)

**Local-First AI Creative Video Studio for Android** — built natively with **Kotlin + XML Views + ViewBinding + Material 3 Dark Editorial Theme**, **AndroidX Media3**, **Room**, **WorkManager**, **Hilt**, **Android Keystore**, and policy-safe **Google AdMob + UMP Consent + Play Billing**.

> **Owner & Copyright:** **GenZ Labs** · Support & Privacy: `genzlabs2599@gmail.com`  
> **License:** [MIT License](LICENSE) for original Clipper Studio code (third-party libraries retain their own licenses).  
> **Specification Blueprint:** [app.md](app.md) (preserved in this repo for review & iteration)  
> **Companion Web Project (separate repo):** `saran-github232/clipper-tool` *(used for reference only — this Android app is completely independent).*

---

## Key Features

### Creative & Editing Studios
- **Projects Home (`HomeFragment`)** — Hero gradient sequence card, Script-to-Video quick card, 2×2 interactive emerald-ripple studio tiles, live free-storage badge (red alert when `< 512 MB`), **search bar** filtering recent projects stored in Room, and long-press delete confirmation.
- **Batch Clips Studio (`BatchFragment`)** — Supports up to **3-hour** source videos:
  - **Trim ranges**, **Merge clips** (≤ 3 min per range), and exact **`From → To` Auto Split** (`60/90/120/150/180` s) with **`▶ Start`**, **`▶ Last 10s`**, and **`Full video`** controls.
  - Custom **`PrecisionScrubberView`** with full timeline bar + zoomed fine bar (`±30s`, `±2m`, `±5m`) + exact `1s / 5s / 1m` step buttons.
  - Continuous **`Add text`** (`Part 1`, `Part 2`, `Part 3`… / fixed / custom / `{n}` / zero-padding + optional **start number**) placed cleanly above the frame.
  - **13 Platform Targets** (`Instagram Reels`, `Stories`, `Portrait 4:5`, `Square 1:1`, `Landscape`, `YouTube 16:9`, `Shorts`, `Ultrawide 21:9`, etc.) with **Fit (`contain`) vs. Fill (`cover`)** and live over-limit duration warnings.
  - **Precise cuts** (Media3 `Transformer` H.264/AAC, `Original`/`720p`/`1080p`/`4K`) vs. **Original copy** (lossless packet copy via `MediaExtractor`/`MediaMuxer` preserving rotation metadata).
  - **SAF `.srt` file import** (≤ 2 MB) with automatic cue rebasing, **Discard** job button, and full **`ReviewClipDialogFragment`** (scrollable live ExoPlayer preview, `PrecisionScrubberView`, part switcher, `Last 10s`, `Edit clip`, `Save MP4 to Gallery`, `Share ZIP`, `Share SRT`).
- **Overlay & Ratio Editor (`ClipEditorActivity`)** — Up to **20 individual layers** with **start/end seconds timing**, **8 font options**, **Bold / Italic / Dark Box** toggles, **10 color swatches**, **10 aspect-ratio presets** (`Fit`/`Fill`), and a **searchable offline Unicode Emoji 16.0 catalog** (all **3,781** entries from `res/raw/emojis.json`).
- **Multitrack Timeline Editor (`TimelineEditorActivity`)** — Landscape-friendly sequence editor with Media3 playback, pitch-preserved speed (`0.25×`–`4×`), and Pro Tools motion presets (`Video Fade`, `Audio Fade`, `Slide Rise`, `Slow Zoom`).
- **Script to Video Studio (`ScriptToVideoFragment`)** — Paste a script or topic prompt to generate storyboard scenes using **BYOK Gemini (`gemini-2.5-flash`)** or instant **offline heuristic fallback**, then **Assemble Final MP4 + Final SRT (9:16)** directly on device with `G0–G5` QA scoring and Gallery save.
- **Voice Studio (`VoiceStudioFragment`)** — Batch-transform audio across **1–50 videos** using **6 presets** (`Deep Narrator`, `Warm Radio Host`, `Crisp Studio Host`, `Bright Creator`, `Soft Documentary`, `Sci-Fi Synthetic`) + custom pitch slider (`0.65×–1.50×`), **mandatory consent checkbox**, `ai_voice_replaced:true` audit logging, and **Share / Save Batch ZIP**.
- **Motion & Frames Lab (`MotionLabFragment`)** — **7 tap-to-animate visual template cards** using each template's exact palette, deterministic **3-second Opening Hook Scorer (`0–100`)**, and **5 trained sub-agent definitions**.
- **Agents & G0–G5 QA (`AgentsFragment`)** — Dry-run/review-first pipeline running automated **`G0–G5` quality gates** (`Integrity`, `Reels Spec`, `Audio`, `Safe Zone`, `Pacing`, `Captions`) plus **secret-redacted CSV audit log export**.
- **Photo Studio (`PhotoStudioFragment`)** — Brightness, Contrast, Saturation (`0–200%`), Rotate ±90°, Flip Horizontal, Text Overlay, and original-resolution PNG export to Gallery.
- **Settings (`SettingsFragment`)** — Full **Editing & Batch Export Defaults** (`frame`, `fps`, `interval`, `resolution`, `language`, `autoplay`, Save/Reset), encrypted Keystore BYOK keys, storage & temp preview usage stats, cache cleanup, Play Billing `Clipper Pro`, and UMP `Manage Ad Privacy`.
- **Global Navigation Utilities** — **Quick Jump Search Dialog** (mobile `Ctrl+K`) and unified **Job Queue BottomSheet** aggregating Batch Clips, Voice Studio, Script-to-Video, and Agent Pipelines.

---

## Architecture & On-Device Backend

Clipper Studio Android is built as a clean, **offline-first MVVM Android app** with **strictly XML Views + ViewBinding** (no Jetpack Compose):

```text
app/src/main/java/com/genzlabs/clipperstudio/
├── ClipperApp.kt                 # HiltWorkerFactory, notification channels, 12h/24h cache cleanup
├── di/AppModule.kt               # Room database & DAO injection
├── ads/                          # AdConsentManager (UMP) & AdManager (policy-safe AdMob)
├── billing/                      # BillingManager (Google Play Billing 7.1 PendingPurchasesParams)
├── security/                     # KeyVault (Android Keystore AES-256-GCM), SecretRedactor, UrlGuard, AuditLogger
├── data/
│   ├── db/                       # ClipperDatabase (Room), Entities (7 tables), DAOs
│   ├── prefs/                    # UserPreferences (DataStore)
│   └── remote/                   # GeminiClient (BYOK + fallback), CloudIntegrations (Drive/IG SSRF + SHA-256)
├── domain/
│   ├── model/                    # StudioCatalog (10 frames, 13 platforms, 6 voices, 7 templates, 5 agents)
│   └── logic/                    # ClipPlanner, LabelSeries, SrtParser, HookScorer, QaGatekeeper, LocalScriptSplitter
├── media/                        # Media3Engine, MediaProbe, OverlayRenderer, ZipBundler, MediaStoreExporter
├── worker/                       # BatchClipWorker, VoiceBatchWorker, CacheCleanupWorker (WorkManager FGS)
└── ui/                           # Activities, Fragments, ReviewClipDialogFragment, Custom Views
```

### Android Backend Equivalency (from Web v2)
| Web Backend Feature | Android Implementation |
| :--- | :--- |
| Express API + `.clipper-data/` | **Room SQLite DB** (7 tables) + **DataStore Preferences** |
| `ffmpeg-static` / `ffprobe-static` | **AndroidX Media3 `Transformer`** + `MediaExtractor`/`MediaMuxer` + `MediaProbe` *(avoids retired `ffmpeg-kit` artifacts)* |
| Background job pump + 24h expiry | **WorkManager** foreground `CoroutineWorker`s (`dataSync` FGS type) + `CacheCleanupWorker` |
| AES-256-GCM Vault & Audit Log | **Android Keystore AES-256-GCM** (`KeyVault`) + `SecretRedactor` + `AuditLogger` CSV export |
| Optional Gemini / Drive / IG | BYOK **`GeminiClient`** (offline fallback) + **`CloudIntegrations`** (SSRF allowlist + SHA-256 idempotency) |

---

## Edge-to-Edge, Mobile Responsiveness & Play Store Rules

- **Android 15+ Edge-to-Edge:** All Activities (`MainActivity`, `OnboardingActivity`, `ClipEditorActivity`, `TimelineEditorActivity`) call `EdgeToEdgeHelper.enableDarkEdgeToEdge(...)` and apply **`WindowInsetsCompat`** for status bar, navigation bar, display cutouts/notches, and soft keyboard (IME), plus `values-v28/themes.xml` setting `windowLayoutInDisplayCutoutMode="shortEdges"`.
- **Responsive Phone & Tablet Support:** `values-sw600dp/dimens.xml` scales spacing and top bars cleanly on larger devices; scrollable `ReviewClipDialogFragment` fits compact phones cleanly; `TimelineEditorActivity` runs in sensor landscape.
- **Google Play Privacy & Storage Posture:**
  - Uses **Android Photo Picker** (`PickVisualMedia` / `PickMultipleVisualMedia`) — no broad `READ_MEDIA_VIDEO` / `READ_MEDIA_IMAGES` permissions declared.
  - Scoped Storage `MediaStore` writes only occur on explicit user action (**Review-First**).
  - `android:allowBackup="false"` and `android:usesCleartextTraffic="false"`.
- **Policy-Safe AdMob + UMP + Billing:**
  - Runs **Google UMP consent** prior to `MobileAds.initialize()`.
  - **ZERO ads** inside Timeline Editor, Clip Editor, `PrecisionScrubberView`, Onboarding, Settings, or Legal screens.
  - Interstitial capped to **max 1 per 5 minutes** after completing/dismissing Review.
  - Ships with **official Google TEST AdMob IDs** in `app/build.gradle.kts` — **replace with your production IDs before Play Store release**.
  - Optional **Google Play Billing** (`clipper_pro_remove_ads`) disables all ads automatically.

---

## Build & Run

### Prerequisites
- **Android Studio Ladybug / Meerkat+** (or JDK 17+)
- **Android SDK `35`**, Build Tools `35.0.0`, `minSdk 26`

### Commands
```bash
# Open in Android Studio and sync Gradle, OR run via CLI:
gradle testDebugUnitTest         # Run JVM unit tests (DomainLogicTest — 10 test methods)
gradle assembleDebug             # Build debug APK
```

*(Before publishing to Google Play, update `admobAppId` and `ADMOB_*_ID` in `app/build.gradle.kts` with your real AdMob IDs, configure your release signing keystore, and complete the Play Console Data Safety form.)*

---

## Unit Tests Included

`app/src/test/java/com/genzlabs/clipperstudio/domain/logic/DomainLogicTest.kt` covers:
- Windowed Auto Split exact `From → To` math & remainder modes (`keep`, `merge_prev`, `drop`)
- Merge range 3-minute validation
- Continuous `LabelSeries` numbering (`Part 1`, `Part 05`, `Episode`, `{n}`, `fixed`, `custom`)
- SRT parsing, rebasing, and Instagram caption sanitization (≤ 30 hashtags, ≤ 2200 chars)
- Hook Scorer (0–100 rubric & generic intro penalty)
- G0–G5 automated QA gate evaluation
- `SecretRedactor` masking and `UrlGuard` SSRF blocking
- Web v2 catalog parity counts (`10` frames, `13` platforms, `6` voices, `7` templates, `5` agents, `8` fonts, `10` color swatches)
- `computeHeaderLayout` above-frame placement in Fit (`contain`) vs. Fill (`cover`) mode

---

## License & Notices

Original **Clipper Studio Android** source code is copyrighted by **GenZ Labs** under the [MIT License](LICENSE). Unicode Emoji catalog license is included in [UNICODE-LICENSE.txt](UNICODE-LICENSE.txt).
