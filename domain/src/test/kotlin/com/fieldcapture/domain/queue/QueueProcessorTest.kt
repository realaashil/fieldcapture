package com.fieldcapture.domain.queue

import com.fieldcapture.domain.capture.CapturePipeline
import com.fieldcapture.domain.extract.CaptureExtraction
import com.fieldcapture.domain.extract.CapturedObject
import com.fieldcapture.domain.extract.Extractor
import com.fieldcapture.domain.extract.ExtractionRequest
import com.fieldcapture.domain.extract.MockExtractor
import com.fieldcapture.domain.extract.Scored
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Test

class QueueProcessorTest {

    private val obj = CapturedObject(name = Scored("water heater", 0.9))

    @Test
    fun `drain extracts queued captures and empties the queue`(@TempDir tmp: File) = runTest {
        val queue = FileCaptureQueue(tmp)
        queue.enqueue("capture nameplate", "nameplate", listOf(byteArrayOf(1)))
        queue.enqueue("capture damage kitchen", "damage kitchen", listOf(byteArrayOf(2)))
        val processor = QueueProcessor(queue, CapturePipeline(extractor = MockExtractor.returning(obj)))

        val delivered = mutableListOf<ByteArray?>()
        val results = processor.drain { _, img -> delivered += img }

        assertEquals(2, results.size)
        assertEquals(0, queue.size())
        assertEquals("nameplate", results[0].capture.intent)
        assertTrue(results[0].capture.objects.isNotEmpty())
        assertEquals(listOf(1.toByte(), 2.toByte()), delivered.map { it?.singleOrNull() })
    }

    @Test
    fun `a below-bar capture keeps its quality flag through the offline queue`(@TempDir tmp: File) = runTest {
        val queue = FileCaptureQueue(tmp)
        queue.enqueue(
            "capture nameplate", "nameplate", listOf(byteArrayOf(1)),
            belowQualityBar = true, qualityNote = "too blurry — hold steady",
        )
        val processor = QueueProcessor(queue, CapturePipeline(extractor = MockExtractor.returning(obj)))

        val results = processor.drain()

        assertEquals(1, results.size)
        assertTrue(results[0].capture.belowQualityBar, "the flag must survive enqueue → drain, losing nothing")
        assertEquals("too blurry — hold steady", results[0].capture.qualityNote)
    }

    @Test
    fun `a failed extraction keeps the capture queued for retry`(@TempDir tmp: File) = runTest {
        val queue = FileCaptureQueue(tmp)
        queue.enqueue("capture nameplate", "nameplate", listOf(byteArrayOf(1)))

        val failing = object : Extractor {
            override suspend fun extract(request: ExtractionRequest): CaptureExtraction =
                throw IOException("offline")
        }
        val results = QueueProcessor(queue, CapturePipeline(extractor = failing)).drain()

        assertTrue(results.isEmpty())
        assertEquals(1, queue.size()) // nothing lost
    }
}
