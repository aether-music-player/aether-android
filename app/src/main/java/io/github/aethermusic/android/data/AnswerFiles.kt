package io.github.aethermusic.android.data

import io.github.aethermusic.opensubsonic.AnswerStore
import java.io.File
import java.security.MessageDigest

/** Server answers as files, so visited pages open without a server. The oldest go when [maxBytes] is reached. */
class AnswerFiles(private val dir: File, private val maxBytes: Long) : AnswerStore {
    private var writes = 0

    override fun put(key: String, json: String) {
        dir.mkdirs()
        // Renamed into place, so a reader never sees half an answer.
        val temp = File.createTempFile("answer", ".tmp", dir)
        temp.writeText(json)
        if (!temp.renameTo(file(key))) temp.delete()
        if (writes++ % TRIM_EVERY == 0) trim()
    }

    override fun get(key: String): String? = file(key).takeIf { it.exists() }?.readText()

    fun clear() {
        dir.deleteRecursively()
    }

    @Synchronized
    private fun trim() {
        val files = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        var total = 0L
        for (f in files) {
            total += f.length()
            if (total > maxBytes) f.delete()
        }
    }

    private fun file(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(dir, hash.joinToString("") { "%02x".format(it) } + ".json")
    }

    private companion object {
        const val TRIM_EVERY = 50
    }
}
