package com.xnotes.platform

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * The last few versions of each note, kept beside the app's config as
 * `filesDir/history/<key>/`: a copy of the `.xnote` bundle as it stood at each snapshot, so a bad
 * edit or an accidental erase can be undone past what the in-memory undo stack remembers.
 *
 * A note is keyed by its SAF URI ([keyFor]), so a fork or a copy starts a history of its own rather
 * than inheriting the original's. Snapshots are throttled: autosave fires about once a second while
 * writing, and ten copies of that would cover ten seconds. The newest snapshot therefore has to be
 * [MIN_INTERVAL_MS] old before another is taken, which spans about an hour of work; a save whose
 * bytes are identical to the newest snapshot writes nothing at all.
 *
 * Everything here is IO and best effort; a failed snapshot never fails the save it followed.
 */
class VersionHistory(private val root: File) {

    /** One saved version: [file] holds the note's bytes, [time] is when it was taken. */
    data class Snapshot(
        val file: File,
        val time: Long,
        val title: String,
        val bytes: Long,
        val hash: String,
    )

    /** The snapshots of [key], newest first. Missing files named by a stale index are left out. */
    fun snapshots(key: String): List<Snapshot> {
        val dir = File(root, key)
        val versions = readIndex(dir)
        if (versions.length() == 0) return emptyList()
        val found = ArrayList<Snapshot>(versions.length())
        for (i in 0 until versions.length()) {
            val entry = versions.optJSONObject(i) ?: continue
            val name = entry.optString(KEY_FILE, "")
            if (name.isEmpty()) continue
            val file = File(dir, name)
            if (!file.isFile) continue
            found.add(
                Snapshot(
                    file = file,
                    time = entry.optLong(KEY_TIME, 0L),
                    title = entry.optString(KEY_TITLE, ""),
                    bytes = file.length(),
                    hash = entry.optString(KEY_HASH, ""),
                ),
            )
        }
        return found.sortedByDescending { it.time }
    }

    /** Whether a save now would be worth a snapshot: none yet, or the newest has aged past the gate. */
    fun shouldRecord(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val newest = snapshots(key).firstOrNull() ?: return true
        return now - newest.time >= MIN_INTERVAL_MS
    }

    /**
     * Copy [input] into a new snapshot of [key]. Returns the snapshot, or null when the bytes match
     * the newest one (nothing new to keep) or the copy failed. Prunes the note's oldest versions
     * beyond [MAX_VERSIONS] once the new one is in place.
     */
    fun record(key: String, title: String, input: InputStream): Snapshot? = runCatching {
        val dir = File(root, key).apply { mkdirs() }
        val index = JsonStore(File(dir, INDEX))
        val versions = readIndex(dir)
        val newestHash = versions.optJSONObject(0)?.optString(KEY_HASH, "").orEmpty()

        val pending = File(dir, PENDING)
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        FileOutputStream(pending).use { out ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
                out.write(buffer, 0, read)
                bytes += read
            }
        }
        if (bytes == 0L) {
            pending.delete()
            return@runCatching null
        }
        val hash = hex(digest.digest())
        if (hash == newestHash) {
            pending.delete()
            return@runCatching null
        }

        val now = System.currentTimeMillis()
        val name = "v-$now.xnote"
        val saved = File(dir, name)
        if (!pending.renameTo(saved)) {
            pending.copyTo(saved, overwrite = true)
            pending.delete()
        }
        val entry = JSONObject()
            .put(KEY_FILE, name)
            .put(KEY_TIME, now)
            .put(KEY_TITLE, title)
            .put(KEY_HASH, hash)
        val kept = JSONArray()
        kept.put(entry)
        for (i in 0 until versions.length()) versions.optJSONObject(i)?.let { kept.put(it) }
        // The newest stays whatever it weighs, or a note too big for the cap would never have a
        // version at all; the older ones go, files and index entries together.
        var totalBytes = kept.length()
            .let { count -> (0 until count).sumOf { kept.getJSONObject(it).optString(KEY_FILE).let { name -> File(dir, name).length() } } }
        while (kept.length() > 1 && (kept.length() > MAX_VERSIONS || totalBytes > MAX_TOTAL_BYTES)) {
            val dropped = kept.optJSONObject(kept.length() - 1)
            dropped?.optString(KEY_FILE)?.takeIf { it.isNotEmpty() }?.let { name ->
                val file = File(dir, name)
                totalBytes -= file.length()
                file.delete()
            }
            kept.remove(kept.length() - 1)
        }
        index.write(JSONObject().put("format", FORMAT).put(KEY_VERSIONS, kept))
        Snapshot(saved, now, title, saved.length(), hash)
    }.getOrNull()

    private fun readIndex(dir: File): JSONArray =
        JsonStore(File(dir, INDEX)).read().optJSONArray(KEY_VERSIONS) ?: JSONArray()

    companion object {
        /** Ten versions per note, as much as the panel shows without a scroll of its own. */
        const val MAX_VERSIONS = 10

        /**
         * The shortest gap between snapshots. Autosave debounces to about a second, so without a
         * gate the ten kept versions would cover ten seconds of typing.
         */
        const val MIN_INTERVAL_MS = 5 * 60 * 1000L

        private const val FORMAT = 1
        private const val INDEX = "index.json"
        private const val PENDING = "pending.tmp"
        private const val KEY_VERSIONS = "versions"
        private const val KEY_FILE = "file"
        private const val KEY_TIME = "time"
        private const val KEY_TITLE = "title"
        private const val KEY_HASH = "hash"
        private const val BUFFER = 64 * 1024

        /** Past this much history for one note, the oldest versions go before the ten-version cap. */
        const val MAX_TOTAL_BYTES = 256L * 1024 * 1024

        /** A stable, file-name-safe key for the note at [uri]. */
        fun keyFor(uri: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray(Charsets.UTF_8))
            return hex(digest).take(32)
        }

        private fun hex(bytes: ByteArray): String {
            val text = StringBuilder(bytes.size * 2)
            for (byte in bytes) {
                val value = byte.toInt() and 0xff
                text.append(HEX[value ushr 4]).append(HEX[value and 0x0f])
            }
            return text.toString()
        }

        private const val HEX = "0123456789abcdef"
    }
}
