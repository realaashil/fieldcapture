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

> **Status:** in active development. This README documents what is built and what is not, section by
> section. Nothing here claims a feature that isn't in the code. See **[Current status](#current-status)**.

---

## Why this design (the honest version)

Three findings from the DAT docs shape everything — see the one-page
[research memo](docs/research-memo.md) for the full reasoning:

1. **The Mock Device Kit simulates the camera only — not the microphone, audio, or speech.** Its
   camera source is your phone camera (live) or a recorded **H.265** video. So the three voice
   commands run on the **phone microphone + speech-to-text**, which the brief explicitly permits.
2. **DAT's raw-audio and on-device `Speech` APIs are dev/beta-only** ("not for production
   publishing"), so they aren't a shippable voice path even on real glasses today.
3. **A device disconnect is terminal.** `DeviceSession` goes to `STOPPED` with no auto-reconnect, so
   recovery means building a *new* session and re-attaching the camera. The app does exactly that.

## Architecture (one diagram)

```
                 phone mic ──► STT ──► CommandParser ──┐
                                                       ▼
 Mock Device Kit ──► DAT DeviceSession ──► Camera Stream ──► CaptureWindow
 (phone cam / H.265 video)   │ (lifecycle,              (ring buffer of frames
                             │  disconnect              during a command)
                             │  recovery)                      │
                             │                        QualityGate scores each
                             │                                 │
                             │                        BestFrameSelector → top-K
                             │                                 │
                             ▼                           Extractor (Gemini Flash)
                     offline CaptureQueue  ◄───────────  fields + confidence
                     (Room, drains on                          │
                      reconnect — WorkManager)         JobRecord + LineItemMapper
                             │                                 │
                             └──────────────► one JSON job record per walk ◄──┘
```

**Layering:** a thin `:app` module wraps the DAT SDK and Android services (camera, mic, Room,
WorkManager, Compose UI). All the scoring-critical logic lives in a pure-Kotlin **`:domain`** module
and a JVM **`:eval`** harness that run **without** the emulator — so quality thresholds, extraction,
parsing, and job-record mapping are unit-tested on the JDK and evaluated against a fixed frame set.

## Setup (target: under 10 minutes on a clean machine)

> Being written as modules land. Current prerequisites: JDK 21, FFmpeg, Android Studio (for the
> emulator + the Android `:app` module).

```bash
# Domain logic + eval harness (no Android SDK needed):
./gradlew :domain:test
# ./gradlew :eval:run        # (eval harness — WIP)
# Android app + mock spike   # (WIP — requires Android Studio / SDK + an x86_64 API 35 AVD)
```

API key for extraction (Gemini Flash) goes in `secrets.properties` (git-ignored) — details once the
extractor module lands.

## Current status

| Area | State |
|------|-------|
| Repo + Gradle + `:domain` module | ✅ building & tested (39 tests) |
| Voice command parser | ✅ done (10 tests) |
| Quality gate + best-frame selection | ✅ done (21 tests) |
| Extraction model (generic, VLM-driven, open objects) | 🟡 model + line-item mapping done; Gemini client pending |
| Job record + line items | 🟡 catalogue + generic mapper done; JSON record pending |
| DAT mock spike (build → stream through emulator) | ✅ validated end-to-end (see memo) |
| DAT session lifecycle + disconnect recovery | 🟡 spike done; our SessionManager pending |
| Offline queue | ⬜ not started |
| Eval harness + report | ⬜ not started |
| Stretch: size-without-depth, cost & latency | ⬜ not started |

**Extraction is deliberately generic:** the VLM finds any number of objects, names each
itself, and fills an open set of scored fields — the app code has no nameplate/damage/note
types. On-device OCR and SAM2 (for size) were researched and deferred; VLM-only for now,
behind a pluggable `Extractor` interface.

## What I'd do with two more weeks

_TBD — filled in at the end with concrete, measured next steps._

## AI tools used

_Recorded here per the brief: which tools, and where._ (Claude Code for the build; Meta's
`mwdat-android` plugin / Wearables MCP for SDK docs — to be confirmed as used.)
