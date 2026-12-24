package com.cyclone.mobile.mind

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.provider.MediaStore
import com.cyclone.mobile.record.StepClock
import org.json.JSONObject

/**
 * Driver 9.6: how many files the phone itself saw appear since the run began (photos, videos, sound, downloads).
 * "Save exactly one" can't be read from a list that also holds older copies. Android tells every app that a file was added,
 * by kind and number only: no name, no content, and no permission to read it.
 */
class NewFileCount {
    private val added = LinkedHashMap<Long, String>()

    /** One notice from Android. The same file is told once for each shelf it stands on (Images, Downloads, Files). */
    @Synchronized fun notice(ids: List<Long>, inserted: Boolean, deleted: Boolean, shelf: String = "") {
        if (deleted) { ids.forEach(added::remove); return }
        val kind = KINDS[shelf]
        for (id in ids) if (id > 0) {
            if (inserted && id !in added) added[id] = kind ?: "a file"
            // Downloads and Files say only that there is something; Images, Video and Audio also say what.
            else if (kind != null && id in added) added[id] = kind
        }
    }

    @Synchronized fun count(): Int = added.size

    /** Each new file by kind and the phone's own number for it, oldest first. A viewer often shows that number as its title. */
    @Synchronized fun files(): List<String> = added.map { (id, kind) -> "$kind, number $id" }

    companion object {
        /** For the final check and at a finish. Zero is said too: an older copy in a list once passed for a new photo. */
        fun line(files: List<String>): String = "The phone's own count of new files (photos, videos, sound, downloads) since the task began: " +
            if (files.isEmpty()) "0 (an app can also keep what it saves to itself)"
            else "${files.size} (" + files.takeLast(NAMED).joinToString("; ") + (if (files.size > NAMED) "; and ${files.size - NAMED} before" else "") + ")"

        /** For the mind, right after the move that brought it. */
        fun appeared(files: List<String>, before: Int): String = "The phone saw a new file appear in its storage: " +
            files.drop(before).takeLast(NAMED).joinToString("; ") + ". That makes ${files.size} since the task began."

        private const val NAMED = 4
        private val KINDS = mapOf("images" to "a picture", "video" to "a video", "audio" to "a sound file")
    }
}

/** The Android side: listens from [start] to [close]. Every failure only means that there is no count. */
class NewFiles private constructor(private val resolver: ContentResolver) : AutoCloseable {
    private val count = NewFileCount()
    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean, uris: Collection<Uri>, flags: Int) {
            val inserted = flags and ContentResolver.NOTIFY_INSERT != 0
            val deleted = flags and ContentResolver.NOTIFY_DELETE != 0
            val before = count.count()
            // content://media/external/images/media/12: the second part names the shelf.
            uris.groupBy { it.pathSegments.getOrNull(1).orEmpty() }.forEach { (shelf, some) ->
                count.notice(some.mapNotNull { it.lastPathSegment?.toLongOrNull() }, inserted, deleted, shelf)
            }
            if (count.count() != before) StepClock.event("finish") { JSONObject().put("name", "files").put("count", count.count()).put("inserted", inserted) }
        }
    }

    fun files(): List<String> = count.files()
    override fun close() { runCatching { resolver.unregisterContentObserver(observer) } }

    companion object {
        fun start(context: Context): NewFiles? = runCatching {
            NewFiles(context.contentResolver).also {
                context.contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, it.observer)
                context.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, it.observer)
                context.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, it.observer)
                context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, it.observer)
                context.contentResolver.registerContentObserver(MediaStore.Downloads.EXTERNAL_CONTENT_URI, true, it.observer)
            }
        }.getOrNull()
    }
}
