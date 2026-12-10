# FieldCapture — Eval Report

Measured on the real demo walk-through, not on synthetic fixtures. One handheld clip, four spoken
findings, run through the shipped pipeline: DAT mock stream → ring buffer → quality gate → frame
decision (Gemini Decision 1) → extraction (Gemini 2.5 Flash) → line items. The record it produced is
[`docs/sample-records/walk-demo-room-inspection.json`](sample-records/walk-demo-room-inspection.json).

## 1. The walk and what it produced

| Spoken note | Object | Key fields | Photo shows it? |
|---|---|---|---|
| "This is in Almari." | Almari | furniture, surface wood | ✓ the wardrobe |
| "This sink needs some cleaning." | sink | P-ware, bathroom, ceramic, needs cleaning | ✓ the sink |
| "Hanger needs a screw." | Hanger | hardware, wall, needs a screw | ✓ the hanger rack |
| "Windows are fine." | window | glass, damage none | ✓ the window |

All four objects were named to match what was said and matched to a frame that actually shows them,
checked by eye against the kept frames. The correct-frame match is the payoff of the decision step
(§3): before it, "this is in almari" came back as the window beside the wardrobe.

This is one real clip with four findings, so these are correctness-by-inspection results, not a
per-field accuracy percentage over a labelled set. There is no ground-truth label file here to score
against, and inventing one would be the synthetic eval this report replaces. The honest limit is in §5.

## 2. Quality gate on a real handheld clip

All four captures came in **below the quality bar** (frame scores 0.31–0.36) and were kept as best
available with the flag _"poorly framed — move closer to fill the frame."_ The clip is a quick phone
walk-through: motion blur, steep angles, bright backlight. Each finding carries `belowQualityBar: true`
in the JSON and shows the flag on its card. Nothing low-quality is presented as clean.

Keeping the best frame and flagging it, rather than dropping the only evidence, is the designed
behaviour for field light you can't re-shoot.

## 3. Frame decision (Gemini Decision 1)

Inside each note's ±1.5s window the gate narrows to a few candidates, and Decision 1 scores each
against the spoken note and returns the one that shows it, with calibrated probabilities. On the
"almari" note it returned:

```
frame_1  0.58   ← kept (the wardrobe)
frame_0  0.24       (the sharper window frame)
frame_2  0.17
```

It picked the wardrobe over the sharper window frame next to it. The call generates zero output
tokens, so it is cheap (§4) and never writes a label of its own — extraction names the object, the
decision model only chooses which frame proves it.

## 4. Cost and latency (measured on this walk)

Per finding, two model calls run concurrently inside `CapturePipeline.finish`:

| Call | Model | Input tokens | Output tokens | Latency |
|---|---|---|---|---|
| Extraction | `gemini-2.5-flash` | ~3,438 | ~110 | ~2.4 s |
| Frame decision | `gemini-decision-1` | ~3,402 | 0 | ~1.7 s |

Prices: Gemini 2.5 Flash $0.30 / $2.50 per 1M in/out; Gemini Decision 1 $0.10 per 1M in
(aistudio.google.com/docs/pricing, standard tier).

- **$/finding:** extraction $0.00131 + decision $0.00034 = **$0.00165**.
- **$/walk** (this four-finding clip): **~$0.0066**.
- **Capture→record latency:** **~2.4 s** per finding. The two calls overlap, so the slower one sets
  the floor. Measured on the emulator over the network; a real device and network will differ, so this
  is reported as an emulator number, not a device claim.

**How to halve it.** Extraction input is almost all image tokens (three frames). The decision model
already reads those frames and returns the single best one, so extraction could run on that one frame
instead of all three, cutting extraction input by about two-thirds with little loss, since the named
object is usually legible in the chosen frame.

## 5. Honest limits

- **Scope.** One real clip, four findings. This is not a 40-frame labelled accuracy study, and §1 is
  correctness by inspection, not a scored percentage. A labelled real-photo set is the next step
  (README, "two more weeks").
- **All below bar.** The clip is low quality throughout, so every capture is flagged below the quality
  bar. That is the real state of a fast handheld walk; the gate surfaces it rather than hiding it.
- **Emulator numbers.** Cost tokens are exact (read from the APIs' usage), but latency is
  emulator + network and will not match a real device.
