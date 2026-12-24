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
 * by number only: no name, no content, and no permission to read it.
 */
class NewFileCount {
    private val added = LinkedHashSet<Long>()

    /** One notice from Android. The same file is told once for each shelf it stands on (Images, Downloads, Files). */
    @Synchronized fun notice(ids: List<Long>, inserted: Boolean, deleted: Boolean) {
        if (deleted) added.removeAll(ids.toSet()) else if (inserted) ids.filterTo(added) { it > 0 }
    }

    @Synchronized fun count(): Int = added.size

    companion object {
        /** For the final check and at a finish. Zero is said too: an older copy in a list once passed for a new photo. */
        fun line(count: Int): String = "The phone's own count of new files (photos, videos, sound, downloads) since the task began: " +
            if (count == 0) "0 (an app can also keep what it saves to itself)" else "$count"

        /** For the mind, right after the move that brought it. */
        fun appeared(count: Int): String = "The phone saw a new file appear in its storage: $count since the task began."
    }
}

/** The Android side: listens from [start] to [close]. Every failure only means that there is no count. */
class NewFiles private constructor(private val resolver: ContentResolver) : AutoCloseable {
    private val count = NewFileCount()
    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean, uris: Collection<Uri>, flags: Int) {
            val ids = uris.mapNotNull { it.lastPathSegment?.toLongOrNull() }
            val inserted = flags and ContentResolver.NOTIFY_INSERT != 0
            val deleted = flags and ContentResolver.NOTIFY_DELETE != 0
            val before = count.count()
            count.notice(ids, inserted, deleted)
            if (count.count() != before) StepClock.event("finish") { JSONObject().put("name", "files").put("count", count.count()).put("inserted", inserted) }
        }
    }

    fun count(): Int = count.count()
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
