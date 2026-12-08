# FieldCapture

Hands-free field capture for restoration techs on Meta AI glasses (Meta **Device Access
Toolkit**), prototyped against the **Mock Device Kit** in an Android emulator.

A tech walks a damaged room and speaks:

- **"capture nameplate"** — at the water heater → make / model / serial / mfr date
- **"capture damage, kitchen, north wall"** — at a stain → room / surface / damage type / rough size
- **"note: subfloor soft by the cabinet"** — a spoken note → structured fields

They never touch the phone. When they walk out, the back office has one clean **JSON job record**
with best-frame evidence, extracted fields (each with a confidence score), and a set of draft
**estimate line items**.

![demo](docs/demo-loop.gif)

> *The loop running live on the emulator: mock glasses paired → DAT session streaming the walk-through
> video → spoken command → quality-gated best frames → real Gemini extraction → job record + line items.*

---

## Why this design (the honest version)

Three findings from the DAT docs shape everything — see the one-page
[research memo](docs/research-memo.md) for the full reasoning:

1. **The Mock Device Kit simulates the camera only — not the microphone, audio, or speech.** Its
   camera source is your phone camera (live) or a recorded **H.265** video. So the voice commands run
   on the **phone microphone + speech-to-text**, which the brief explicitly permits — or, hands-free
   and reproducible, on the walk-through clip's **own audio track** transcribed by Deepgram and
   replayed in sync with the video (one clip then drives the whole loop). The tech doesn't have to
   recite a rigid grammar: beyond the explicit `capture …` / `note: …` commands, **ordinary spoken
   narration** ("this sink needs some cleaning") is classified by Gemini and the capture-worthy lines
   become findings on their own (`WalkthroughPlanner` + narration classifier).
2. **DAT's raw-audio and on-device `Speech` APIs are dev/beta-only** ("not for production
   publishing"), so they aren't a shippable voice path even on real glasses today.
3. **A device disconnect is terminal.** `DeviceSession` goes to `STOPPED` with no auto-reconnect, so
   recovery means building a *new* session and re-attaching the camera. The app does exactly that
   (`DatController`, exercised by the **Simulate disconnect** button).

## Architecture (one diagram)

```
     phone mic ──► SpeechRecognizer ──┐
   audio track ──► Deepgram STT ──────┴─► CommandParser / WalkthroughPlanner ─────┐ (intent hint)
                                          (+ Gemini narration classifier)          │
                                                                                  ▼
 Mock Device Kit ──► DAT DeviceSession ──► Camera Stream ──────────────────► gate + select
 (bundled/picked video        │ (lifecycle,            (frames during a command →
  → on-device H.265)          │  disconnect            QualityGate scores each →
                             │  recovery)             BestFrameSelector → top-K,
                             │                         coverage-aware)
                             │                                 │
                             │        online ──► Extractor (real Gemini 2.5 Flash)
                             │                   fields + per-field confidence
                             │                                 │
                             │        offline ──► CaptureQueue (file-backed, durable)
                             │                   drains on reconnect ──────┐
                             ▼                                             ▼
                      findings screen                      JobRecord + LineItemMapper
                      (Compose UI)                                        │
                                                 one JSON job record per walk ◄──┘
```

**Layering.** A thin **`:app`** module (Android / Compose / coroutines) wraps the DAT SDK and the
phone services (camera, mic). *All* the scoring-critical logic lives in a pure-Kotlin **`:domain`**
module and a JVM **`:eval`** harness that run **without** the emulator — so the quality gate,
best-frame selection, command parsing, extraction contract, offline queue, and job-record mapping are
unit-tested on the JDK (**95 tests**) and evaluated against a fixed frame set. Same `CapturePipeline`
runs in the app and in the eval/sample generators.

| Module | What's in it | Tests |
|---|---|---|
| `:domain` | `CapturePipeline`, `QualityGate`, `BestFrameSelector`, `CommandParser`, `WalkthroughPlanner` + `NarrationClassificationJson` + `DeepgramTranscript` (audio→commands/narration), `Extractor` interface, `LineItemMapper` + catalogue, `JobRecord`, `FileCaptureQueue` + `QueueProcessor`, `SizeEstimator` | 78 |
| `:eval` | field-accuracy scoring, gate-threshold calibration, cost model, JVM Gemini extractor, sample-record generator | 17 |
| `:app` | `DatController` (DAT lifecycle + recovery), `HevcVideoTranscoder` (pick-any-video → H.265, on device), `GeminiExtractor`, `GeminiNarrationClassifier`, `VoiceInput` (mic STT), `DeepgramClient` + `AudioTrackExtractor` (audio-track STT), `CaptureViewModel`, Compose findings UI | — |

## Setup (JDK-only path needs no Android SDK)

Prerequisites: **JDK 21**. For the Android app and the real-extraction evals: an **Android SDK** +
an **x86_64 API 35+ emulator**, and **ImageMagick** (only to regenerate the eval fixtures). The
bundled walk-through already ships as H.265; a video **picked in the app is transcoded to H.265
on-device** (`HevcVideoTranscoder`), so no desktop FFmpeg step is needed to feed the mock.

```bash
# 1. Pure-Kotlin domain logic + eval harness — no Android, no network:
./gradlew :domain:test :eval:test        # 95 tests

# 2. Offline eval (gate calibration + projected cost) — no network:
./gradlew :eval:run

# 3. Real eval: live Gemini accuracy, cost & latency (writes docs/eval-report.md):
./gradlew :eval:run -Pgemini

# 4. Regenerate the 3 sample job records from the real pipeline:
./gradlew :eval:samples -Pgemini

# 5. Build + install the Android app on a running emulator:
./gradlew :app:installDebug
```

**API key.** Extraction uses Google **Gemini 2.5 Flash** over REST. Put your key in
`local.properties` (git-ignored, never committed):

```properties
gemini_api_key=YOUR_KEY_HERE
gemini_model=gemini-2.5-flash
deepgram_api_key=YOUR_DEEPGRAM_KEY   # optional — enables audio-track → commands
```

The Deepgram key is only ever sent to `api.deepgram.com`. Without it, the app still runs on the
mic / typed / quick-command paths; the "Walk-through audio → commands" control simply stays hidden.

The key is read via `BuildConfig` (app) and the Gradle `environment` (eval); it is only ever sent to
`generativelanguage.googleapis.com` as the `x-goog-api-key` header.

## What's built

| Area | State |
|------|-------|
| Repo + Gradle + `:domain` / `:eval` / `:app` modules | ✅ building & tested (95 tests) |
| DAT session lifecycle + **disconnect → recovery** (new session, re-add camera) | ✅ `DatController`, live on the emulator |
| Pick **any** video in the app → **on-device H.265 transcode** → mock camera feed (or stream the bundled sample) | ✅ `HevcVideoTranscoder`, verified on the emulator |
| Camera stream (mock H.265 video) → quality gate → coverage-aware best-frame selection, **always surfaces the best available frame (flagged, never dropped)** | ✅ done |
| Three voice commands: phone-mic STT + parser | ✅ `VoiceInput` + `CommandParser` (see caveat) |
| Audio-driven captures: transcribe the walk-through's **own audio track** (Deepgram) → explicit commands **+ Gemini-classified natural narration**, replayed in sync | ✅ `DeepgramClient` → `DeepgramTranscript` → `WalkthroughPlanner` → `GeminiNarrationClassifier`, verified on the emulator |
| Extraction: **real Gemini 2.5 Flash**, generic/open objects, per-field confidence | ✅ done |
| JSON job record + draft line items (14-code catalogue, generic mapper) | ✅ done — [3 samples](docs/sample-records/) |
| Offline capture queue: file-backed, drains on reconnect, survives process death | ✅ done |
| Eval harness + report: per-field accuracy, gate calibration, 5 worst failures, cost & latency | ✅ [eval-report.md](docs/eval-report.md) |
| Stretch: cost & latency ($/job + capture→record) | ✅ measured (eval §5) |
| Stretch: size-without-depth | ✅ `SizeEstimator` (pinhole), tested, with reported error bounds |

**Extraction is deliberately generic:** the VLM finds any number of objects, names each itself, and
fills an open set of scored fields — the app code has no nameplate/damage/note types; the spoken
command is only an intent hint. On-device OCR and SAM2 (for size) were researched and deferred;
VLM-only for now, behind a pluggable `Extractor` interface with the same contract in app and eval.

## Headline eval numbers

Full method and tables in **[docs/eval-report.md](docs/eval-report.md)** (regenerate with
`./gradlew :eval:run -Pgemini`).

- **Gate:** calibrated thresholds separate 20 usable / 22 unusable frames at **100%** balanced accuracy.
- **Extraction accuracy (real Gemini):** **100%** per-field on the frames the gate keeps (normal +
  low-light, 32 fields); **31%** on degraded frames (motion blur / glare) — which the gate rejects
  *before* extraction. That gap is the measured payoff of gating.
- **Confidence is not a guarantee:** the one wrong-but-returned field came back at 85% confidence, so
  a score alone can't auto-accept — unreadable fields are omitted rather than guessed (the safer failure).
- **Cost:** **$0.0019 / capture**, **~$0.015 / 8-capture job** (Gemini 2.5 Flash, $0.30/$2.50 per 1M).
- **Latency:** capture→record mean **~2.0s**, p90 ~2.4s (emulator + network; a real device differs).
- **Halving the cost:** frames dominate input tokens — sending the single best frame instead of 3
  cuts input tokens ~67% and most fields survive. Output is already small.

## Honest caveats

- **Live voice can't be shown on a bare/headless emulator.** The adapter (`VoiceInput` over Android
  `SpeechRecognizer`), the mic UI, availability detection, and the runtime `RECORD_AUDIO` request are
  all built and wired, and the pipeline a recognized transcript drives is identical to the typed/tapped
  one. But a headless emulator has no microphone audio source, so no transcript can be produced there —
  the documented reason the **injectable transcript** path (text field + quick-command chips, also what
  the eval uses) is the reproducible one. Live mic capture needs a real device or an emulator with mic
  passthrough.
- **Audio-driven captures transcribe the clip's *audio track*, not the glasses mic.** The app
  extracts the walk-through video's audio on-device, sends it to **Deepgram** (the cloud-STT adapter
  the design anticipated), then `WalkthroughPlanner` turns explicit commands **and** Gemini-classified
  natural narration into captures replayed in sync with the stream — verified end-to-end on the
  emulator with real Deepgram + Gemini calls. Two honest limits: (1) it is still **not** the glasses
  microphone — DAT's mock has no audio path, so this is the video's own narration; (2) replay
  alignment is a **wall clock** anchored at replay start, so for content-accurate capture the
  walk-through should be triggered as it begins streaming. Real STT is messy, and handling it drove
  tested robustness fixes: the parser tolerates "capture **damaged**" (what STT hears for "damage"),
  the planner re-joins a note that STT splits across utterances, and a malformed classifier reply
  keeps nothing rather than crashing the replay. The bundled sample is a **real field clip** (its own
  spoken narration drives the findings).
- **Picked-video transcode is slow on the emulator.** The emulator has no hardware H.265 encoder, so
  `HevcVideoTranscoder` runs the software `c2.android.hevc.encoder` — a ~27s clip takes ~40s to
  transcode the first time (decimated to 24fps to match what the mock streams). On real hardware the
  encoder is near-instant; the on-device path is kept because the DAT mock on Android **only streams
  H.265** (an H.264 pick produces zero streamed frames — see the research memo).
- **The quality gate flags, it doesn't drop.** A capture always surfaces the best frame available in
  its window; if none clears the bar, that frame is shown with an honest **"best available — low
  quality frame"** caution rather than discarding the tech's only evidence. The gate's pass/fail is
  still what the eval uses to measure gate separation.
- **Latency is measured on an emulator**, not on glasses — reported as such.
- **Eval fixtures are synthetic** (seeded ImageMagick renders with known ground truth), so accuracy is
  measured against labels we control, not a field photo set. They're deterministic and regenerable;
  the extraction calls are real.
- **Size-without-depth is a cross-check, not a tape measure.** `SizeEstimator` (pinhole model:
  known-FOV + assumed working distance) estimates a damage region's area in ft² from one frame's
  subject coverage. Its dominant error is the *assumed* distance, and area scales with distance
  **squared** — a 20% distance error is a ~44% area error — so the estimator reports that factor
  (`distanceErrorFactor`) rather than hiding it. It's a sanity check on the VLM's `rough_size`; a
  trustworthy number needs a depth/IMU hint or a reference object of known size in frame.

## What I'd do with two more weeks

1. **Field-photo eval set.** Replace synthetic fixtures with real nameplate/damage photos across
   lighting and angles; re-calibrate the gate and re-measure accuracy — the current 100% reflects
   clean synthetic frames and will (honestly) drop.
2. **Live voice on a device.** Validate STT end-to-end on real hardware, add partial-result barge-in
   and a confirmation read-back, and measure STT word-error on the three command grammars.
3. **Best-frame → cost.** Act on the eval's finding: send the single best frame by default, fall back
   to top-K only when confidence is low — roughly halving $/job with little accuracy loss.
4. **Ground the size estimate.** Feed `SizeEstimator` a real distance (IMU/depth hint or an in-frame
   reference object) instead of a constant, and validate its error against tape-measured areas.
5. **Schema hardening.** Publish `job-record.schema.json`, validate every emitted record in CI, and
   version the line-item catalogue.

## AI tools used

- **Claude Code** (this build): architecture, TDD of the `:domain`/`:eval` logic, the DAT mock
  integration, the Gemini extractor, the Compose UI, the eval harness, and this documentation.
- **Context7 / web search**: Gemini REST API shape and pricing, DAT SDK specifics, Android
  `SpeechRecognizer` details, Deepgram `/v1/listen` (utterances), and Android `MediaCodec` buffer-mode
  H.265 transcoding.
- The three sample records in `docs/sample-records/` and `docs/eval-report.md` are **generated by the
  real pipeline**, not hand-written.
