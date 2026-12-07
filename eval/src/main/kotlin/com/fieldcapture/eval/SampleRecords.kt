package com.fieldcapture.eval

import com.fieldcapture.domain.capture.CaptureOutcome
import com.fieldcapture.domain.capture.CapturePipeline
import com.fieldcapture.domain.capture.RawFrame
import com.fieldcapture.domain.job.Capture
import com.fieldcapture.domain.job.JobRecord
import com.fieldcapture.domain.job.JobRecordJson
import com.fieldcapture.domain.job.LineItem
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * Generates the sample JSON job records shipped in docs/sample-records/ — three real walk-throughs
 * run through the **actual production pipeline** (CapturePipeline → real Gemini extraction →
 * LineItemMapper → JobRecord), not hand-written. Reproducible: regenerate the fixtures with
 * eval/fixtures/generate.sh (seeded) and re-run `./gradlew :eval:samples -Pgemini`.
 */
object SampleRecords {

    /** A capture within a walk: the spoken command + the fixture scene whose frames stand in for the live window. */
    private data class Step(val transcript: String, val sceneId: String)

    /** A walk-through -> one job record. */
    private data class Walk(
        val file: String,
        val jobId: String,
        val createdAt: String,
        val site: String,
        val steps: List<Step>,
    )

    private val WALKS = listOf(
        Walk(
            file = "walk-1-water-heater.json",
            jobId = "job-2026-12-08-anderson",
            createdAt = "2026-12-08T09:14:00Z",
            site = "Anderson residence — 142 Birch Ln, utility closet",
            steps = listOf(Step("capture nameplate", "np-rheem-normal")),
        ),
        Walk(
            file = "walk-2-kitchen-bath-water.json",
            jobId = "job-2026-12-08-delgado",
            createdAt = "2026-12-08T11:40:00Z",
            site = "Delgado residence — 88 Marsh St, supply-line failure",
            steps = listOf(
                Step("capture damage kitchen north wall", "dmg-kitchen-normal"),
                Step("capture damage bathroom ceiling", "dmg-bath-normal"),
            ),
        ),
        Walk(
            file = "walk-3-mixed-inspection.json",
            jobId = "job-2026-12-08-okafor",
            createdAt = "2026-12-08T14:05:00Z",
            site = "Okafor residence — 7 Cedar Ct, basement + mechanical",
            // Second capture is the low-light kitchen scene on purpose: shows confidence dropping on a harder frame.
            steps = listOf(
                Step("capture nameplate", "np-carrier-normal"),
                Step("capture damage kitchen north wall", "dmg-kitchen-low"),
            ),
        ),
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val apiKey = System.getenv("GEMINI_API_KEY")
        if (apiKey.isNullOrBlank()) {
            System.err.println("GEMINI_API_KEY not set — run with `./gradlew :eval:samples -Pgemini` (key in local.properties).")
            return
        }
        val model = System.getenv("GEMINI_MODEL") ?: "gemini-2.5-flash"
        val fixturesDir = File(System.getProperty("fieldcapture.fixtures") ?: "eval/fixtures")
        if (!File(fixturesDir, "manifest.json").exists()) {
            System.err.println("No fixtures at ${fixturesDir.absolutePath}. Run eval/fixtures/generate.sh first.")
            return
        }
        val outDir = File(System.getProperty("fieldcapture.samplesDir") ?: "docs/sample-records").apply { mkdirs() }

        val manifest = Fixtures.load(fixturesDir)
        val scenes = manifest.scenes.associateBy { it.id }
        val pipeline = CapturePipeline(extractor = JvmGeminiExtractor(apiKey = apiKey, model = model))

        runBlocking {
            for (walk in WALKS) {
                val captures = mutableListOf<Capture>()
                val lineItems = mutableListOf<LineItem>()
                for (step in walk.steps) {
                    val scene = scenes[step.sceneId] ?: error("Unknown scene ${step.sceneId}")
                    val frames = scene.frames.mapIndexed { i, fr ->
                        val file = File(fixturesDir, fr.file)
                        RawFrame(
                            id = fr.file.substringAfterLast('/'),
                            timeUs = i * 200_000L,
                            gray = ImageFrames.load(file),
                            image = ImageFrames.bytes(file),
                        )
                    }
                    when (val outcome = pipeline.run(step.transcript, frames)) {
                        is CaptureOutcome.Captured -> {
                            captures += outcome.capture
                            lineItems += outcome.lineItems
                            println("  ${walk.file} <- ${step.sceneId}: ${outcome.capture.objects.size} object(s), ${outcome.lineItems.size} line item(s)")
                        }
                        is CaptureOutcome.Retake ->
                            System.err.println("  ${walk.file} <- ${step.sceneId}: RETAKE (${outcome.reason}) — skipped")
                    }
                }
                val record = JobRecord(
                    jobId = walk.jobId,
                    createdAt = walk.createdAt,
                    site = walk.site,
                    captures = captures,
                    lineItems = lineItems,
                )
                val out = File(outDir, walk.file)
                out.writeText(JobRecordJson.encode(record) + "\n")
                println("Wrote ${out.absolutePath}")
            }
        }
    }
}

fun main(args: Array<String>) = SampleRecords.main(args)
