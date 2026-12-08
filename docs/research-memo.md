# Research memo — Meta AI glasses for field estimation (DAT)

> One page. Own findings, not a restatement of the docs. **Draft — expanded as the build surfaces
> real evidence.** Numbers and on-emulator observations get added as they're measured.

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
  timed-command extractor rather than wished away. But the panel also exposes device
  **state** (Power / Donned / Unfolded), **captouch** (Tap / Tap-and-hold), a **camera-source**
  picker (Front camera / Back camera / **Video file** — our deterministic H.265 path), and a
  **"Simulate DAT app update-required error"** button. The MCP "simulate speech" claim stays
  unconfirmed — there is no speech anywhere in the mock UI.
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

**Closest prior art (no OSS equivalent of FieldCapture exists):** the seeit.ai "Ambient Intelligence
on DAT" writeup (same SDK, different purpose); generic smart-glasses OCR/assistive projects
(OpenGlass, Raspberry-Pi blind-assist glasses, Envision) — none target field estimation.

## First hardware change I'd make

- _TBD with evidence._ Leading candidate: a **work light / IR illuminator** co-located with the
  camera — the single biggest limiter in field conditions is low light in cupboards/attics/crawl
  spaces, and the eval's low-light bucket will quantify how much accuracy it costs. (A ToF sensor for
  real depth is the obvious alternative; the size-without-depth stretch will show whether inferred
  size is good enough to not need it.)
