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

- The Mock Device Kit's documented UI covers **camera only** — no mic/audio/speech simulation — yet
  the MockDevice **MCP** tool list mentions "simulate speech." A discrepancy worth pinning down: if
  the MCP path really injects speech, the whole demo could be made reproducible/hands-free.
- On Android the mock needs **manually transcoded H.265** video (iOS auto-converts). `VideoQuality`
  presets don't state which dimension is width vs height.
- **Temple-tap (captouch) is not exposed to apps** (*community*, #142) — the natural hands-free
  start/stop gesture isn't available; we trigger via voice instead.
- The **Android `CameraAccess` sample reportedly fails to start the camera at random** (*community*,
  #142) — a reliability risk for the live demo; the session-recovery path doubles as mitigation.
- Experimental **full-res standalone photo** exists but can't run during streaming, allows one
  capture at a time, and **can fail at startup → documented "wait for STARTED under a timeout, else
  removeCamera/addCamera and retry once"** (#63/#119). Useful pattern even for the stream path.
- Real-device **capture latency ≈ 700–1200 ms** per still (*community*, seeit.ai DAT writeup) — a
  reference point our emulator latency numbers must be read against.

**Closest prior art (no OSS equivalent of FieldCapture exists):** the seeit.ai "Ambient Intelligence
on DAT" writeup (same SDK, different purpose); generic smart-glasses OCR/assistive projects
(OpenGlass, Raspberry-Pi blind-assist glasses, Envision) — none target field estimation.

## First hardware change I'd make

- _TBD with evidence._ Leading candidate: a **work light / IR illuminator** co-located with the
  camera — the single biggest limiter in field conditions is low light in cupboards/attics/crawl
  spaces, and the eval's low-light bucket will quantify how much accuracy it costs. (A ToF sensor for
  real depth is the obvious alternative; the size-without-depth stretch will show whether inferred
  size is good enough to not need it.)
