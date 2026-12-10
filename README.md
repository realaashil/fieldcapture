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
   (`DatController`, exercised by the **Drop** button during a live session).

## Architecture (one diagram)

```
     phone mic ──► SpeechRecognizer ──┐
   audio track ──► Deepgram STT ──────┴─► CommandParser / WalkthroughPlanner ─────┐ (intent hint)
                                          (+ Gemini narration classifier)          │
                                                                                  ▼
 Mock Device Kit ──► DAT DeviceSession ──► Camera Stream ──────────────────► gate + select
 (bundled/picked video        │ (start/pause/          (±1.5s window →
  → on-device H.265)          │  resume/stop +          QualityGate scores each →
                             │  disconnect            BestFrameSelector → top-K)
                             │  recovery)                      │
                             │                                 │
                             │        online ──► parallel:
                             │                   ├─ GeminiExtractor (2.5 Flash) → fields + conf.
                             │                   └─ GeminiDecisionFrameChooser (decision-1) → photo
                             │                                 │
                             │        offline / IOException ──► CaptureQueue (file-backed, durable)
                             │                                  drains on reconnect ──────┐
                             ▼                                                          ▼
                      findings + Job JSON modal                        JobRecord + LineItemMapper
                      (Compose UI + .json file)                        one JSON job record per walk
```

**Layering.** A thin **`:app`** module (Android / Compose / coroutines) wraps the DAT SDK and the
phone services (camera, mic). *All* the scoring-critical logic lives in a pure-Kotlin **`:domain`**
module that runs **without** the emulator — so the quality gate, best-frame selection, command
parsing, extraction contract, offline queue, and job-record mapping are unit-tested on the JDK
(**84 tests**). The same `CapturePipeline` runs in the app and produced the sample record.

| Module | What's in it | Tests |
|---|---|---|
| `:domain` | `CapturePipeline`, `QualityGate`, `BestFrameSelector`, `FrameChooser`, `CommandParser`, `WalkthroughPlanner` + `NarrationClassificationJson` + `DeepgramTranscript` (audio→commands/narration), `Extractor` interface, `LineItemMapper` + catalogue, `JobRecord`, `FileCaptureQueue` + `QueueProcessor`, `SizeEstimator` | 84 |
| `:app` | `DatController` (DAT lifecycle: start/pause/resume/stop + recovery), `HevcVideoTranscoder` (pick-any-video → H.265, on device), `GeminiExtractor`, `GeminiDecisionFrameChooser` (`gemini-decision-1`), `GeminiNarrationClassifier`, `VoiceInput` (mic STT), `DeepgramClient` + `AudioTrackExtractor` (audio-track STT), `CaptureViewModel`, Compose findings + Job JSON UI | — |

## Setup (JDK-only path needs no Android SDK)

Prerequisites: **JDK 21**. For the Android app: an **Android SDK** + an **x86_64 API 35+ emulator**.
The bundled walk-through already ships as H.265; a video **picked in the app is transcoded to H.265
on-device** (`HevcVideoTranscoder`), so no desktop FFmpeg step is needed to feed the mock.

```bash
# 1. Pure-Kotlin domain logic — no Android, no network:
./gradlew :domain:test        # 84 tests

# 2. Build + install the Android app on a running emulator:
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
phone-mic path (`Speak command` when a `SpeechRecognizer` is present).

The key is read via `BuildConfig`; it is only ever sent to `generativelanguage.googleapis.com` as the
`x-goog-api-key` header (both `gemini-2.5-flash` and `gemini-decision-1`).

## What's built

| Area | State |
|------|-------|
| Repo + Gradle + `:domain` / `:app` modules | ✅ building & tested (84 tests) |
| DAT session lifecycle (**start / pause / resume / stop** + **disconnect → recovery**) | ✅ `DatController` + live session controls |
| Pick **any** video in the app → **on-device H.265 transcode** (CFR 24fps) → mock camera feed (or stream the bundled sample) | ✅ `HevcVideoTranscoder`, verified on the emulator |
| Camera stream → quality gate → coverage-aware best-frame selection → **parallel `gemini-decision-1` photo pick** (always surfaces best available, flagged) | ✅ done |
| Three voice commands: phone-mic STT + parser | ✅ `VoiceInput` + `CommandParser` (shown when `SpeechRecognizer` is available) |
| Audio-driven captures: transcribe the walk-through's **own audio track** (Deepgram) → explicit commands **+ Gemini-classified natural narration**, replayed in sync | ✅ `DeepgramClient` → `DeepgramTranscript` → `WalkthroughPlanner` → `GeminiNarrationClassifier`, verified on the emulator |
| Extraction: **real Gemini 2.5 Flash**, generic/open objects, per-field confidence | ✅ done |
| JSON job record + draft line items (14-code catalogue) + in-app **Job JSON** modal & disk export | ✅ done — [sample record](docs/sample-records/walk-demo-room-inspection.json) from the demo walk |
| Offline capture queue: file-backed, auto-detects `ConnectivityManager` / `IOException` + manual toggle, drains on reconnect | ✅ done |
| Eval report, measured on the real demo walk: findings, gate flags, frame-decision, cost & latency | ✅ [eval-report.md](docs/eval-report.md) |
| Stretch: cost & latency ($/finding + capture→record) | ✅ measured (eval §4) |
| Stretch: size-without-depth | ⚠️ `SizeEstimator` pinhole model tested in `:domain`; not yet calibrated against tape-measured field areas |

**Extraction is deliberately generic:** the VLM finds any number of objects, names each itself, and
fills an open set of scored fields — the app code has no nameplate/damage/note types; the spoken
command is only an intent hint. On-device OCR and SAM2 (for size) were researched and deferred;
VLM-only for now, behind a pluggable `Extractor` interface.

## Headline eval numbers

Measured on the real demo walk-through (four findings), full detail in
**[docs/eval-report.md](docs/eval-report.md)**.

- **Findings:** all four objects (Almari, sink, hanger, window) named to match what was said and each
  matched to a frame that shows it, verified by eye. One real clip, four findings — correctness by
  inspection, not a scored accuracy percentage (see §5 for why, and the honest limit).
- **Gate:** the clip is a real handheld walk, so all four captures came in **below the quality bar**
  (scores 0.31–0.36) and were kept as "best available" with the flag, not dropped.
- **Frame decision (`gemini-decision-1`):** picks the frame that shows the named object over a sharper
  neighbour (e.g. the "almari" note: the wardrobe frame at 0.58 over the window frame at 0.24).
- **Cost:** **$0.00165 / finding** (extraction $0.00131 + decision $0.00034), **~$0.0066** for this walk.
- **Latency:** capture→record **~2.4s** per finding (emulator + network; a real device differs).
- **Halving the cost:** image tokens dominate extraction input — running extraction on the single
  decision-picked frame instead of all three cuts its input ~⅔ with little loss.

## Honest caveats

- **Live voice needs a real microphone / recognizer.** The adapter (`VoiceInput` over Android
  `SpeechRecognizer`), runtime `RECORD_AUDIO` + `BLUETOOTH_CONNECT` requests, and the `Speak command`
  button are all built and wired (shown whenever `SpeechRecognizer.isRecognitionAvailable` is true).
  Because a headless emulator has no real mic audio input, the reproducible hands-free path on the
  emulator is the walk-through clip's own audio track transcribed by Deepgram and injected into DAT
  `Speech`.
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
  quality frame"** caution rather than discarding the tech's only evidence. On the demo walk every
  finding came in below the bar and is flagged (eval §2).
- **Latency is measured on an emulator**, not on glasses — reported as such.
- **The eval is one real walk, not a labelled accuracy study.** It reports what the real clip produced
  (findings, gate flags, the frame decision) and measured cost and latency. With four unlabelled
  findings there's no ground-truth set to score a per-field accuracy percentage; a labelled real-photo
  set is the next step.
- **Size-without-depth is a cross-check, not a tape measure.** `SizeEstimator` (pinhole model:
  known-FOV + assumed working distance) estimates a damage region's area in ft² from one frame's
  subject coverage. Its dominant error is the *assumed* distance, and area scales with distance
  **squared** — a 20% distance error is a ~44% area error — so the estimator reports that factor
  (`distanceErrorFactor`) rather than hiding it. It's a sanity check on the VLM's `rough_size`; a
  trustworthy number needs a depth/IMU hint or a reference object of known size in frame.

## What I'd do with two more weeks

1. **Labelled eval set.** Collect real nameplate/damage photos across lighting and angles with
   ground-truth labels, then measure per-field accuracy and re-calibrate the gate against them.
2. **Live voice on a device.** Validate STT end-to-end on real hardware, add partial-result barge-in
   and a confirmation read-back, and measure STT word-error on the three command grammars.
3. **Best-frame → cost.** Act on the eval's finding: send the single best frame by default, fall back
   to top-K only when confidence is low — roughly halving $/job with little accuracy loss.
4. **Ground the size estimate.** Feed `SizeEstimator` a real distance (IMU/depth hint or an in-frame
   reference object) instead of a constant, and validate its error against tape-measured areas.
5. **Schema hardening.** Publish `job-record.schema.json`, validate every emitted record in CI, and
   version the line-item catalogue.

## AI tools used

- **Claude Code** (this build): architecture, TDD of the `:domain` logic, the DAT mock integration,
  the Gemini extractor, the Compose UI, and this documentation.
- **Context7 / web search**: Gemini REST API shape and pricing, DAT SDK specifics, Android
  `SpeechRecognizer` details, Deepgram `/v1/listen` (utterances), and Android `MediaCodec` buffer-mode
  H.265 transcoding.
- The sample record in `docs/sample-records/` and the numbers in `docs/eval-report.md` come from
  **real app runs** on the demo walk, not hand-written or synthetic.
