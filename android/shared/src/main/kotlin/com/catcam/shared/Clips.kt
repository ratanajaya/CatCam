package com.catcam.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

private const val UUID_PART = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private val clipName = Regex("$UUID_PART-$UUID_PART[.]mp4")
internal const val RANGE = 48 * 1024
internal const val PAGE = 40

/** Only the recorder's immutable, finalized names cross the file channel. */
@Serializable
internal data class SavedClip(val name: String, val bytes: Long, val modified: Long) {
    init { require(clipName.matches(name) && bytes > 0 && modified >= 0) }
    val recordingId get() = name.take(36)
    val clipId get() = name.substring(37, 73)
}

internal class ClipStore(val directory: File) {
    private fun isPartial(file: File) = file.name.endsWith(".part") &&
        clipName.matches(file.name.removeSuffix(".part")) && file.isFile &&
        file.canonicalFile.parentFile == directory.canonicalFile

    fun interrupted() = directory.listFiles().orEmpty().filter(::isPartial).map { it.name }

    fun discardInterrupted(name: String): Boolean {
        val file = File(directory, name)
        return file.name == name && isPartial(file) && file.delete()
    }

    fun list(): List<SavedClip> {
        if (!directory.exists()) return emptyList()
        return checkNotNull(directory.listFiles()).mapNotNull {
            if (clipName.matches(it.name) && it.isFile && it.length() > 0)
                SavedClip(it.name, it.length(), it.lastModified()) else null
        }.sortedWith(compareByDescending<SavedClip> { it.modified }.thenBy { it.name })
    }

    private fun resolve(name: String): File {
        require(clipName.matches(name))
        val file = File(directory, name)
        require(file.isFile && file.canonicalFile.parentFile == directory.canonicalFile)
        return file
    }

    fun delete(recording: String, clip: String) {
        require(recording.length == 36 && clip.length == 36)
        check(resolve("$recording-$clip.mp4").delete())
    }

    fun respond(request: FileRequest, allowed: () -> Boolean): ByteArray {
        check(allowed())
        if (request.action == FileAction.LIST) {
            require(request.offset in 0..Int.MAX_VALUE.toLong())
            return Json.encodeToString(list().drop(request.offset.toInt()).take(PAGE)).encodeToByteArray()
        }
        val file = resolve(request.name)
        if (request.action == FileAction.HASH) return file.digest(allowed)
        require(request.offset in 0 until file.length())
        return RandomAccessFile(file, "r").use {
            it.seek(request.offset)
            ByteArray(minOf(RANGE.toLong(), it.length() - request.offset).toInt()).also(it::readFully)
        }
    }
}

internal enum class FileAction { LIST, READ, HASH }

@Serializable
internal data class FileRequest(val seq: Long, val action: FileAction, val name: String, val offset: Long)

private fun File.digest(allowed: () -> Boolean): ByteArray {
    val hash = MessageDigest.getInstance("SHA-256")
    inputStream().use {
        val buffer = ByteArray(128 * 1024)
        while (true) {
            check(allowed())
            val count = it.read(buffer)
            if (count < 0) break
            hash.update(buffer, 0, count)
        }
    }
    return hash.digest()
}

internal interface ClipReader {
    fun fetch(action: FileAction, name: String, offset: Long): ByteArray
    fun page(offset: Int) = Json.decodeFromString<List<SavedClip>>(
        fetch(FileAction.LIST, "", offset.toLong()).decodeToString()
    ).also { require(it.size <= PAGE) }

    fun read(clip: SavedClip, offset: Long): ByteArray {
        require(offset in 0 until clip.bytes)
        val data = fetch(FileAction.READ, clip.name, offset)
        check(data.size.toLong() == minOf(RANGE.toLong(), clip.bytes - offset))
        return data
    }
}

internal class NoSpace : IOException()
internal class IntegrityFailure : IOException()

/** A cancelled manual copy can survive a peer replacement or app restart. */
internal class Download(private val directory: File, private val clip: SavedClip) {
    private val partial = File(directory, clip.name + ".part")
    val saved = File(directory, clip.name)
    val received get() = partial.length()

    fun copy(source: ClipReader, available: () -> Long = { directory.usableSpace },
             active: () -> Boolean, progress: (Long) -> Unit) {
        check(directory.isDirectory || directory.mkdirs())
        check(!saved.exists())
        if (received > clip.bytes) check(partial.delete())
        fun checkSpace() {
            if (available() - 32L * 1024 * 1024 < clip.bytes - received) throw NoSpace()
        }
        checkSpace()
        RandomAccessFile(partial, "rw").use { output ->
            output.seek(output.length())
            while (output.filePointer < clip.bytes) {
                check(active())
                checkSpace()
                val bytes = source.read(clip, output.filePointer)
                check(active())
                output.write(bytes)
                progress(output.filePointer)
            }
            output.fd.sync()
        }
        check(active())
        val expected = source.fetch(FileAction.HASH, clip.name, 0)
        if (received != clip.bytes || !MessageDigest.isEqual(expected, partial.digest(active))) {
            check(partial.delete())
            throw IntegrityFailure()
        }
        check(active() && !saved.exists() && partial.renameTo(saved))
        saved.setLastModified(clip.modified)
    }
}
