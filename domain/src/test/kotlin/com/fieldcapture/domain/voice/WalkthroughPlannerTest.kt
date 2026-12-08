package com.fieldcapture.domain.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Turns a transcribed walk-through into the timed captures to replay against the synced stream.
 *
 * Two sources feed one plan, in spoken order:
 *  - the explicit command grammar ("capture …", "note: …"), parsed deterministically (the fast
 *    path — no LLM); and
 *  - ordinary narration ("this sink needs cleaning"), which an external classifier keeps or skips;
 *    the kept ones become captures whose transcript is the spoken words themselves.
 *
 * [narrationCandidates] exposes exactly the narration the classifier should judge; [plan] folds its
 * verdict (kept indices into that candidate list) back in with the explicit commands.
 */
class WalkthroughPlannerTest {

    private val planner = WalkthroughPlanner()

    @Test
    fun `canonical transcript round-trips each command to the grammar`() {
        assertEquals("capture nameplate", VoiceCommand.CaptureNameplate.canonicalTranscript())
        assertEquals(
            "capture damage, kitchen, north wall",
            VoiceCommand.CaptureDamage(room = "kitchen", surface = "north wall").canonicalTranscript(),
        )
        assertEquals("capture damage", VoiceCommand.CaptureDamage(room = null, surface = null).canonicalTranscript())
        assertEquals("note: subfloor is soft", VoiceCommand.Note("subfloor is soft").canonicalTranscript())
    }

    @Test
    fun `narration candidates are the utterances that are not explicit commands`() {
        val utterances = listOf(
            TranscriptUtterance("capture nameplate", 3.2),
            TranscriptUtterance("this sink needs some cleaning", 11.68),
            TranscriptUtterance("windows are fine", 25.36),
        )
        assertEquals(
            listOf(
                TranscriptUtterance("this sink needs some cleaning", 11.68),
                TranscriptUtterance("windows are fine", 25.36),
            ),
            planner.narrationCandidates(utterances),
        )
    }

    @Test
    fun `plan folds kept narration in with explicit commands, in spoken order`() {
        val utterances = listOf(
            TranscriptUtterance("capture nameplate", 3.2),        // explicit -> always kept
            TranscriptUtterance("this sink needs some cleaning", 11.68), // narration index 0 -> kept
            TranscriptUtterance("windows are fine", 25.36),        // narration index 1 -> skipped
        )
        // Classifier kept candidate 0 ("sink"), skipped candidate 1 ("windows").
        val plan = planner.plan(utterances, keptNarration = setOf(0))
        assertEquals(
            listOf(
                TimedCapture(3_200L, "capture nameplate"),
                TimedCapture(11_680L, "this sink needs some cleaning"),
            ),
            plan,
        )
    }

    @Test
    fun `with no narration kept, the plan is the explicit commands only`() {
        val utterances = listOf(
            TranscriptUtterance("okay let's take a look", 0.5),
            TranscriptUtterance("capture nameplate", 3.2),
            TranscriptUtterance("capture damage kitchen north wall", 8.4),
        )
        assertEquals(
            listOf(
                TimedCapture(3_200L, "capture nameplate"),
                TimedCapture(8_400L, "capture damage, kitchen, north wall"),
            ),
            planner.plan(utterances, keptNarration = emptySet()),
        )
    }

    @Test
    fun `a note that STT split across two utterances is rejoined and is not a narration candidate`() {
        // Deepgram really splits "Note: subfloor is soft by the cabinet" like this.
        val utterances = listOf(
            TranscriptUtterance("Note,", 11.28),
            TranscriptUtterance("subfloor is soft by the cabinet.", 12.08),
        )
        // The body utterance is absorbed into the note, so it is NOT offered as narration.
        assertEquals(emptyList<TranscriptUtterance>(), planner.narrationCandidates(utterances))
        assertEquals(
            listOf(TimedCapture(11_280L, "note: subfloor is soft by the cabinet.")),
            planner.plan(utterances, keptNarration = emptySet()),
        )
    }

    @Test
    fun `an empty-body note with nothing to complete it is dropped`() {
        assertEquals(
            emptyList<TimedCapture>(),
            planner.plan(listOf(TranscriptUtterance("note", 5.0)), keptNarration = emptySet()),
        )
    }

    @Test
    fun `empty input yields an empty plan and no candidates`() {
        assertEquals(emptyList<TranscriptUtterance>(), planner.narrationCandidates(emptyList()))
        assertEquals(emptyList<TimedCapture>(), planner.plan(emptyList(), keptNarration = emptySet()))
    }
}
