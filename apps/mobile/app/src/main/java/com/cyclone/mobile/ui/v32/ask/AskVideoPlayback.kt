package com.cyclone.mobile.ui.v32.ask

/**
 * MediaPlayer can prepare before or after resume, including after a pause. No playback command
 * is legal until the current surface's player has prepared. All events run on the UI thread.
 */
internal class AskVideoPlayback(private val still: Boolean) {
    enum class Action { START, PAUSE, SHOW_STILL }

    private var resumed = false
    private var prepared = false
    private var playing = false

    fun visible(value: Boolean): Action? {
        resumed = value
        return reconcile()
    }

    fun ready(): Action? {
        if (prepared) return null
        prepared = true
        return if (still) Action.SHOW_STILL else reconcile()
    }

    fun detached() {
        prepared = false
        playing = false
    }

    private fun reconcile(): Action? {
        if (!prepared || still || playing == resumed) return null
        playing = resumed
        return if (playing) Action.START else Action.PAUSE
    }
}
