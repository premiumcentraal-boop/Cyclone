package com.cyclone.mobile.capture

import android.graphics.Bitmap
import java.io.File

/**
 * How a picture of the screen is written. A page full of photos takes a phone one to two seconds as a PNG and less than a
 * tenth of a second as a JPEG. A model that waits for the picture gets the quick one; the run record and every other
 * reader keep the exact PNG.
 */
internal object ShotFile {
    const val QUICK_QUALITY = 90

    fun extension(quick: Boolean): String = if (quick) "jpg" else "png"

    fun write(bitmap: Bitmap, file: File, quick: Boolean, pngQuality: Int = 100) = file.outputStream().use { out ->
        check(if (quick) bitmap.compress(Bitmap.CompressFormat.JPEG, QUICK_QUALITY, out) else bitmap.compress(Bitmap.CompressFormat.PNG, pngQuality, out)) {
            "The picture could not be written"
        }
    }

    /** What the first bytes say, whatever the file is called. */
    fun mime(bytes: ByteArray?): String =
        if (bytes != null && bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) "image/jpeg" else "image/png"

    /** The same for base64 text: "/9j" is how a JPEG starts. */
    fun mimeOfBase64(text: String): String = if (text.startsWith("/9j")) "image/jpeg" else "image/png"
}
