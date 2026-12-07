package com.fieldcapture.domain.queue

import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Test

class FileCaptureQueueTest {

    @Test
    fun `enqueued captures survive a restart`(@TempDir tmp: File) {
        val q = FileCaptureQueue(tmp)
        q.enqueue("capture nameplate", "nameplate", listOf(byteArrayOf(1, 2, 3)))
        q.enqueue("capture damage kitchen", "damage kitchen", listOf(byteArrayOf(4), byteArrayOf(5, 6)))

        // Simulate process death: a brand-new queue over the same directory.
        val reopened = FileCaptureQueue(tmp)
        val pending = reopened.pending()

        assertEquals(2, pending.size)
        assertEquals("capture nameplate", pending[0].transcript) // FIFO order preserved
        assertEquals("capture damage kitchen", pending[1].transcript)
        assertEquals(2, pending[1].frameFiles.size)
    }

    @Test
    fun `frame bytes round-trip exactly`(@TempDir tmp: File) {
        val q = FileCaptureQueue(tmp)
        val bytes = ByteArray(1000) { (it % 256).toByte() }
        val p = q.enqueue("capture nameplate", "nameplate", listOf(bytes))

        val back = FileCaptureQueue(tmp).frames(p)
        assertEquals(1, back.size)
        assertArrayEquals(bytes, back[0])
    }

    @Test
    fun `remove deletes the entry and its frame files`(@TempDir tmp: File) {
        val q = FileCaptureQueue(tmp)
        val a = q.enqueue("a", null, listOf(byteArrayOf(1)))
        q.enqueue("b", null, listOf(byteArrayOf(2)))
        assertEquals(2, q.size())

        q.remove(a.id)

        assertEquals(1, q.size())
        assertEquals("b", FileCaptureQueue(tmp).pending().single().transcript)
        assertTrue(tmp.listFiles()!!.none { it.name.startsWith(a.id) })
    }

    @Test
    fun `an empty directory is an empty queue`(@TempDir tmp: File) {
        assertEquals(0, FileCaptureQueue(tmp).size())
        assertTrue(FileCaptureQueue(tmp).pending().isEmpty())
    }
}
