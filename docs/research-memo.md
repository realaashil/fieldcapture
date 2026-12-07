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
- **Audio/Speech is dev/beta-only**, "not for production publishing" — so a shippable hands-free
  trigger can't rely on the glasses mic today.
- **Disconnects are terminal** (`STOPPED`, no auto-reconnect) — robust field use *must* rebuild the
  session, which is easy to get wrong.
- Experimental high-quality photo capture and raw audio can't ship to production channels.

## What the docs leave out (discovered, not documented)

- _TBD as the mock spike runs._ Candidate findings so far: the Mock Device Kit's documented UI covers
  **camera only** (no mic/audio/speech simulation), while the MockDevice **MCP** tool list mentions
  "simulate speech" — a discrepancy worth pinning down. On Android the mock needs **manually
  transcoded H.265** video (iOS auto-converts). `VideoQuality` presets don't state which dimension is
  width vs height.

## First hardware change I'd make

- _TBD with evidence._ Leading candidate: a **work light / IR illuminator** co-located with the
  camera — the single biggest limiter in field conditions is low light in cupboards/attics/crawl
  spaces, and the eval's low-light bucket will quantify how much accuracy it costs. (A ToF sensor for
  real depth is the obvious alternative; the size-without-depth stretch will show whether inferred
  size is good enough to not need it.)
