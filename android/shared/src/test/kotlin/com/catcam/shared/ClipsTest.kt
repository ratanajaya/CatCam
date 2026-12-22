package com.catcam.shared

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class ClipsTest {
    @get:Rule val temp = TemporaryFolder()
    private val store get() = ClipStore(temp.root)
    private val reader = object : ClipReader {
        override fun fetch(action: FileAction, name: String, offset: Long) =
            store.respond(FileRequest(1, action, name, offset)) { true }
    }

    private fun create() = temp.newFile("${UUID.randomUUID()}-${UUID.randomUUID()}.mp4").apply {
        writeBytes(ByteArray(2 * RANGE + 17) { it.toByte() })
    }

    @Test fun finalizedAndExactOnly() {
        temp.newFile("unrelated.mp4").writeText("untouched")
        temp.newFile("${UUID.randomUUID()}-${UUID.randomUUID()}.mp4.part").writeText("busy")
        assertTrue(reader.page(0).isEmpty())
        val file = create()
        val clip = reader.page(0).single()
        val second = create()
        assertEquals(2, reader.page(0).size)
        assertThrows(IllegalArgumentException::class.java) { reader.fetch(FileAction.READ, "../" + clip.name, 0) }
        assertThrows(IllegalArgumentException::class.java) { reader.fetch(FileAction.READ, clip.name, clip.bytes) }
        assertThrows(IllegalArgumentException::class.java) { store.delete(UUID.randomUUID().toString(), clip.clipId) }
        assertThrows(IllegalStateException::class.java) {
            store.respond(FileRequest(1, FileAction.READ, clip.name, 0)) { false }
        }
        store.delete(clip.recordingId, clip.clipId)
        assertFalse(file.exists())
        assertTrue(second.exists())
        assertEquals(3, temp.root.listFiles()!!.size)
        assertThrows(IllegalArgumentException::class.java) { store.delete(clip.recordingId, clip.clipId) }
    }

    @Test fun onlyInterruptedStationFilesFromStartupAreOfferedForDiscard() {
        val saved = create()
        val old = temp.newFile("${UUID.randomUUID()}-${UUID.randomUUID()}.mp4.part")
        val unrelated = temp.newFile("other.mp4.part")
        val startup = store.interrupted()
        val active = temp.newFile("${UUID.randomUUID()}-${UUID.randomUUID()}.mp4.part")
        assertEquals(listOf(old.name), startup)
        assertFalse(store.discardInterrupted("../" + old.name))
        assertFalse(store.discardInterrupted(saved.name))
        assertFalse(store.discardInterrupted(unrelated.name))
        assertTrue(store.discardInterrupted(startup.single()))
        assertFalse(old.exists())
        assertTrue(saved.exists() && unrelated.exists() && active.exists())
        assertEquals(listOf(saved.name), reader.page(0).map { it.name })
    }

    @Test fun resumeAcrossSessions() {
        val original = create()
        val clip = reader.page(0).single()
        val dir = temp.newFolder()
        val first = Download(dir, clip)
        assertThrows(NoSpace::class.java) { first.copy(reader, { clip.bytes }, { true }) {} }
        assertEquals(0L, first.received)
        var go = true
        assertThrows(IllegalStateException::class.java) {
            first.copy(reader, active = { go }) { go = false }
        }
        assertEquals(RANGE.toLong(), first.received)
        assertFalse(first.saved.exists())
        val next = Download(dir, clip)
        val progress = mutableListOf<Long>()
        next.copy(reader, active = { true }) { progress.add(it) }
        assertEquals(listOf(RANGE * 2L, clip.bytes), progress)
        assertArrayEquals(original.readBytes(), next.saved.readBytes())
        assertEquals(0L, next.received)
    }

    @Test fun corruptPrefixNeverPublished() {
        create()
        val clip = reader.page(0).single()
        val dir = temp.newFolder()
        File(dir, clip.name + ".part").writeText("bad prefix")
        val task = Download(dir, clip)
        assertThrows(IntegrityFailure::class.java) { task.copy(reader, active = { true }) {} }
        assertFalse(task.saved.exists())
        assertEquals(0L, task.received)
        assertThrows(IllegalArgumentException::class.java) {
            Json.decodeFromString<SavedClip>("""{"name":"../x","bytes":1,"modified":0}""")
        }
    }
}
