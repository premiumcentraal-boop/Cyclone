package com.cyclone.mobile.ai

/** Existing immutable sync wire values. An unknown or live state is never represented as Stopped. */
internal object TelepathicRunSummaryState {
    fun fromTrace(status: String): Int? = when (status) {
        "COMPLETED" -> 2
        "FAILED" -> 3
        "CANCELLED", "STOPPED" -> 4
        else -> null
    }
}
