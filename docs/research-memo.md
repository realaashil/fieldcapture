# Research memo — Meta AI glasses for field estimation (DAT)

> One page. First-hand findings from integrating Meta DAT `1.1.0` against Mock Device Kit, paired
> with the eval measurements.

## What today's Meta glasses + DAT can and can't do for field estimation

**Can (from the 1.1.0 API surface):**
- Real-time camera streaming to a paired phone app: `VideoFrame`s as decoded YUV (or HEVC),
  resolution presets HIGH 720×1280 / MED 504×896 / LOW 360×640, 2–30 fps, plus in-stream
  `capturePhoto()` stills. Enough for OCR on a nameplate and for damage framing.
- A clean session/permission model and device-state signals (worn/hinge/battery/thermal).

**Can't / caveats (the parts that bite a field app):**
- **No depth sensor** — area/size must be inferred from a single camera (our size-without-depth
  stretch quantifies the error).
- **Stream stills are capped at 720×1280 (~0.9 MP)** even though the sensor is ~12 MP (confirmed by
  the `VideoQuality` reference + DAT discussions #63/#119). Small serial numbers on a nameplate are
  near that resolution's limit — a real driver of our quality-gate thresholds and of whether we need
  the experimental full-res photo path.
- **The camera link is a glasses↔phone Wi‑Fi peer-to-peer transport** (the glasses raise their own
  AP; community-reported, DAT iOS discussion #297) — implies real bandwidth/latency limits and a
  battery/thermal cost that an emulator can't reproduce.
- **Audio/Speech is dev/beta-only**, "not for production publishing" — so a shippable hands-free
  trigger can't rely on the glasses mic today.
- **Disconnects are terminal** (`STOPPED`, no auto-reconnect) — robust field use *must* rebuild the
  session, which is easy to get wrong.
- Experimental high-quality photo capture and raw audio can't ship to production channels.

## What the docs leave out (discovered, not documented)

Confirmed from docs, plus findings gathered from the DAT GitHub issues/discussions (to be verified
first-hand during the spike; marked *community* where not yet confirmed):

- The Mock Device Kit's UI covers **camera only** for *media* — **no mic/audio/speech** control
  (confirmed on-emulator), so voice stays off the glasses. We run it two ways: the **phone mic**
  (Android `SpeechRecognizer`), and — because the mock camera is fed a *video file* — that clip's
  **own audio track**, transcribed by **Deepgram** (`/v1/listen`, utterance timestamps) and replayed
  as timed commands in sync with the stream. The latter makes one recorded walk-through drive the
  whole loop hands-free and reproducibly. Real STT is messier than the grammar assumes (it hears
  "capture **damaged**"; it splits "note:" off from its body), which is handled in the parser and the
  walk-through planner rather than wished away. Beyond the explicit grammar, ordinary narration is
  classified by Gemini so a tech can just talk. But the panel also exposes device
  **state** (Power / Donned / Unfolded), **captouch** (Tap / Tap-and-hold), a **camera-source**
  picker (Front camera / Back camera / **Video file** — our deterministic H.265 path), and a
  **"Simulate DAT app update-required error"** button. The mock *UI* has no speech control, but DAT's
  dev/beta **Speech** API can inject recognized phrases in-process — usable for tests, yet
  unpublishable, so Deepgram over the clip's audio track stays the reproducible, shippable path.
- On Android the mock needs **manually transcoded H.265** video (iOS auto-converts). `VideoQuality`
  presets don't state which dimension is width vs height.
- **Captouch IS exposed in DAT 1.1.0** (corrects *community* #142): the mock injects **Tap** and
  **Tap-and-hold** events to the app (verified on-emulator). A temple-tap *could* drive hands-free
  start/stop; we still default to voice (it carries room/surface arguments) but tap/tap-hold is a
  viable pause/stop control.
- The **Android `CameraAccess` sample reportedly fails to start the camera at random** (*community*,
  #142) — **did not reproduce** in our spike (session started and streamed on the first try); it was
  a single run, so the session-recovery path still doubles as mitigation.
- Experimental **full-res standalone photo** exists but can't run during streaming, allows one
  capture at a time, and **can fail at startup → documented "wait for STARTED under a timeout, else
  removeCamera/addCamera and retry once"** (#63/#119). Useful pattern even for the stream path.
- Real-device **capture latency ≈ 700–1200 ms** per still (*community*, seeit.ai DAT writeup) — a
  reference point our emulator latency numbers must be read against.

### Spike findings (first-hand, on the emulator — 2026-12-07)

- **End-to-end validated.** Built the `CameraAccess` sample, installed it on an API-37 x86_64
  emulator, enabled MockDeviceKit, paired mock Ray-Ban Meta, and **streamed the camera through a DAT
  `DeviceSession`** (Session: started → Stream: streaming) with **registration auto-completed and no
  Meta AI app**. De-risks the project's single biggest assumption.
- **A session won't start unless the device is "donned" (worn).** With Power on but not donned, the
  SDK returns `START_ERROR_DEVICE_UNAVAILABLE` and logs `Device not worn - donned=false`. The app
  must gate session start on worn+unfolded state and cue the tech to put the glasses on — an
  undocumented but hard requirement.
- **Build needs a real JDK 21.** The box's system Java 21 is a **JRE (no `javac`)** and Android
  Studio's JBR is **JDK 25** (too new for AGP 8.11); a full **JDK 21** is the clean fix — a concrete
  gotcha for the <10-min setup. Placeholder `mwdat_application_id=0` / `client_token=0` build and run
  fine for a mock-only debug build (no app attestation).

**More spike findings (first-hand, on the emulator — 2026-12-08):**

- **The Android mock streams H.265 only — H.264 produces zero frames.** The docs say "transcode to
  H.265" but not what happens otherwise: feeding the mock an H.264 clip yields a `DeviceSession` that
  streams **no video frames** at all (silent failure, no error). So a user-picked phone video (almost
  always H.264/AAC) can't be handed to the mock directly.
- **On-device H.265 transcode works, in buffer mode.** To let a tech pick *any* video and still keep
  the real DAT path, the app transcodes on device with `MediaCodec`. The emulator's
  `c2.android.hevc.encoder` exists but **rejects Surface input** (`findEncoderForFormat` with
  `COLOR_FormatSurface` → null), so the pipeline is decoder → **YUV420 Image copy** → encoder →
  `MediaMuxer`, decimated to 24fps (the rate the mock streams). Decode and encode are both software
  on the emulator, so a ~27s clip takes ~40s; real hardware has a HW HEVC encoder and is near-instant.
- **The quality gate should flag, not drop.** On real handheld footage the frames at the exact spoken
  moment are often motion-blurred and fail the gate — dropping them leaves the tech with *no* evidence
  for something they explicitly called out. The gate now always surfaces the best frame in the window
  and marks it "best available — low quality frame" when nothing clears the bar; the pass/fail signal
  is kept for the eval's gate-separation measurement, but it no longer discards the only evidence.

**Closest prior art (no OSS equivalent of FieldCapture exists):** the seeit.ai "Ambient Intelligence
on DAT" writeup (same SDK, different purpose); generic smart-glasses OCR/assistive projects
(OpenGlass, Raspberry-Pi blind-assist glasses, Envision) — none target field estimation.

## First hardware change I'd make

Add a **narrow-beam LED work light (or short-range IR illuminator)** co-located with the camera, plus a **1D Time-of-Flight (ToF) ranging dot** if budget allows two parts — with the **work light first**:

- **Evidence from the real walk:** Every capture in the demo clip came in **below the quality gate** (frame scores 0.31–0.36, flagged "poorly framed"), on a handheld 720×1280 rolling-shutter sensor in ordinary indoor light (`eval-report.md` §2). In restoration work (under sinks, utility closets, crawlspaces, attics) it is darker still, and techs cannot hold a flashlight in one hand and expect sharp frames; raising ambient illumination lets the sensor run shorter exposures, cutting motion blur and dark misses at once.
- **Why light beats depth as change #1:** Our `SizeEstimator` sensitivity analysis (`distanceErrorFactor = (assumed/actual)^2`) shows monocular area is fragile to distance error (~44% area error from a 20% distance miss), so ToF ranging is the clear #2 addition. But bad exposure/blur breaks *every* capture (including nameplates and notes where size doesn't matter), whereas lighting improves every downstream model call at once.
