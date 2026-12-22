package com.cyclone.mobile.capture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface

/** The phone's own H.264 encoder, set for the shortest delay. [packet] gets Annex B data, as the USB video does. */
internal class ScreenVideoEncoder(
    screenWidth: Int, screenHeight: Int, longEdge: Int, fps: Int, bitrate: Int,
    begun: (width: Int, height: Int) -> Unit,
    private val packet: (data: ByteArray, ptsUs: Long, config: Boolean, key: Boolean) -> Unit,
    private val broken: () -> Unit,
) {
    private val thread = HandlerThread("cyclone-screen-video").apply { start() }
    private val codec = try { MediaCodec.createEncoderByType(MIME) } catch (error: Exception) { thread.quitSafely(); throw error }
    private var rate = bitrate
    @Volatile private var closed = false
    val width: Int
    val height: Int
    val surface: Surface

    init {
        try {
            val can = codec.codecInfo.getCapabilitiesForType(MIME)
            val sizes = can.videoCapabilities
            val full = if (longEdge > 0) minOf(1.0, longEdge.toDouble() / maxOf(screenWidth, screenHeight)) else 1.0
            fun fit(size: Int, scale: Double, step: Int) = (size * scale).toInt() / maxOf(2, step) * maxOf(2, step)
            val size = generateSequence(full) { it * 0.85 }.take(12)
                .map { fit(screenWidth, it, sizes.widthAlignment) to fit(screenHeight, it, sizes.heightAlignment) }
                .firstOrNull { (w, h) -> w > 0 && h > 0 && sizes.isSizeSupported(w, h) } ?: error("no size this encoder can do")
            width = size.first
            height = size.second
            val format = MediaFormat.createVideoFormat(MIME, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 4)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_LATENCY, 1)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                // A screen that stops moving is sent a few times more, so its last picture becomes sharp.
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
                if (can.encoderCapabilities.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR))
                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            }
            codec.setCallback(object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit
                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
                override fun onError(codec: MediaCodec, error: MediaCodec.CodecException) { if (!closed) broken() }
                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    if (closed) return
                    try {
                        val data = ByteArray(info.size)
                        codec.getOutputBuffer(index)!!.apply { position(info.offset); limit(info.offset + info.size) }.get(data)
                        codec.releaseOutputBuffer(index, false)
                        if (data.isNotEmpty()) packet(data, info.presentationTimeUs,
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                    } catch (_: IllegalStateException) { if (!closed) broken() }
                }
            }, Handler(thread.looper))
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            begun(width, height)
            codec.start()
        } catch (error: Exception) {
            runCatching { codec.release() }
            thread.quitSafely()
            throw error
        }
    }

    @Synchronized
    fun quality(bitrate: Int) {
        if (closed || bitrate == rate) return
        rate = bitrate
        runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrate) }) }
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { surface.release() }
        thread.quitSafely()
    }

    private companion object { const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC }
}
