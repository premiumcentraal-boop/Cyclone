package com.cyclone.mobile.capture

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Android gives one screen share one output. This draws that one picture onto several: Cyclone's own frames and the
 * videos PCs are watching. In use only while a PC watches; otherwise the share goes straight to Cyclone, as before.
 */
internal class ScreenSplitter(private val width: Int, private val height: Int, private val broken: () -> Unit) {
    /** Somewhere to draw. [ready] is asked before each picture; a no is asked again, so the last picture always arrives. */
    class Output(val surface: Surface, val width: Int, val height: Int, val ready: () -> Boolean) {
        internal var egl: EGLSurface? = null
        internal var waiting = false
        internal var lastAt = 0L
    }

    private val thread = HandlerThread("cyclone-screen-split").apply { start() }
    private val handler = Handler(thread.looper)
    private val outputs = mutableListOf<Output>()
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var idle: EGLSurface = EGL14.EGL_NO_SURFACE
    private var picture: SurfaceTexture? = null
    private var program = 0
    private val matrix = FloatArray(16)
    private var drawn = false
    private var closed = false
    private val again: Runnable = Runnable { draw() }

    /** Where the screen share draws. */
    lateinit var input: Surface; private set

    init {
        try { onThread { open() } } catch (error: Throwable) { close(); throw error }
    }

    fun add(output: Output) = onThread {
        val made = EGL14.eglCreateWindowSurface(display, config, output.surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(made != null && made != EGL14.EGL_NO_SURFACE) { "no drawing surface: ${EGL14.eglGetError()}" }
        output.egl = made
        EGL14.eglMakeCurrent(display, made, made, context)
        EGL14.eglSwapInterval(display, 0)
        outputs += output
        output.waiting = drawn
        if (drawn) draw()
    }

    fun remove(output: Output) = onThread {
        if (outputs.remove(output)) release(output)
    }

    fun close() {
        runCatching {
            onThread {
                closed = true
                handler.removeCallbacksAndMessages(null)
                outputs.forEach(::release)
                outputs.clear()
                if (::input.isInitialized) input.release()
                picture?.release()
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (idle != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, idle)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                // Not eglTerminate: the display is shared with everything else in this process that draws.
                EGL14.eglReleaseThread()
            }
        }
        thread.quitSafely()
    }

    private fun open() {
        check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)) { "no EGL" }
        val found = arrayOfNulls<EGLConfig>(1)
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
        check(EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, IntArray(1), 0) && found[0] != null) { "no EGL config" }
        config = found[0]
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "no EGL context" }
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, idle, idle, context)) { "no EGL surface" }
        program = GLES20.glCreateProgram().also { made ->
            GLES20.glAttachShader(made, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
            GLES20.glAttachShader(made, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
            GLES20.glLinkProgram(made)
            val linked = IntArray(1).also { GLES20.glGetProgramiv(made, GLES20.GL_LINK_STATUS, it, 0) }
            check(linked[0] == GLES20.GL_TRUE) { "drawing program: ${GLES20.glGetProgramInfoLog(made)}" }
        }
        GLES20.glUseProgram(program)
        val texture = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        for ((name, value) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE))
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name, value)
        val corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
        val place = GLES20.glGetAttribLocation(program, "place")
        GLES20.glEnableVertexAttribArray(place)
        GLES20.glVertexAttribPointer(place, 2, GLES20.GL_FLOAT, false, 8, corners)
        picture = SurfaceTexture(texture).also { made ->
            made.setDefaultBufferSize(width, height)
            made.setOnFrameAvailableListener({ arrived() }, handler)
            input = Surface(made)
        }
    }

    private fun shader(kind: Int, text: String): Int = GLES20.glCreateShader(kind).also {
        GLES20.glShaderSource(it, text)
        GLES20.glCompileShader(it)
    }

    private fun arrived(): Unit = safely {
        EGL14.eglMakeCurrent(display, idle, idle, context)
        picture!!.updateTexImage()
        picture!!.getTransformMatrix(matrix)
        drawn = true
        outputs.forEach { it.waiting = true }
        draw()
    }

    private fun draw(): Unit = safely {
        handler.removeCallbacks(again)
        for (output in outputs) {
            if (!output.waiting || !output.ready()) continue
            EGL14.eglMakeCurrent(display, output.egl, output.egl, context)
            GLES20.glViewport(0, 0, output.width, output.height)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "turn"), 1, false, matrix, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            // The time the screen was drawn, not the time it was copied; an encoder needs it to keep rising.
            val at = maxOf(picture!!.timestamp, output.lastAt + 1_000)
            output.lastAt = at
            EGLExt.eglPresentationTimeANDROID(display, output.egl, at)
            EGL14.eglSwapBuffers(display, output.egl)
            output.waiting = false
        }
        if (outputs.any { it.waiting }) handler.postDelayed(again, RETRY_MS)
    }

    private fun safely(work: () -> Unit) {
        if (closed) return
        try { work() } catch (_: RuntimeException) { closed = true; broken() }
    }

    private fun release(output: Output) {
        EGL14.eglMakeCurrent(display, idle, idle, context)
        output.egl?.let { EGL14.eglDestroySurface(display, it) }
        output.egl = null
    }

    private fun onThread(work: () -> Unit) {
        var failed: Throwable? = null
        val done = CountDownLatch(1)
        check(handler.post { try { work() } catch (error: Throwable) { failed = error } finally { done.countDown() } }) { "closed" }
        check(done.await(3, TimeUnit.SECONDS)) { "drawing thread is stuck" }
        failed?.let { throw it }
    }

    private companion object {
        const val RETRY_MS = 8L
        const val VERTEX = "attribute vec4 place; uniform mat4 turn; varying vec2 at;" +
            "void main(){ gl_Position = place; at = (turn * vec4(place.xy * 0.5 + 0.5, 0.0, 1.0)).xy; }"
        const val FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 at;" +
            "uniform samplerExternalOES screen; void main(){ gl_FragColor = vec4(texture2D(screen, at).rgb, 1.0); }"
    }
}
