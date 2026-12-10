package com.cyclone.mobile.ai

/** Consumer copy only. An absent/unknown record is never a recorded task failure. */
internal enum class V4TraceOutcomeKind { COMPLETE, ACTIVE, FAILED, STOPPED, UNAVAILABLE }

internal object V4TraceOutcomeCopy {
    fun kind(status: String?): V4TraceOutcomeKind = when (status) {
        "COMPLETED" -> V4TraceOutcomeKind.COMPLETE
        "RUNNING", "SUSPENDED", "HUMAN_OR_GATE" -> V4TraceOutcomeKind.ACTIVE
        "FAILED", "NON_CONVERGENT", "NON_CONVERGENCE" -> V4TraceOutcomeKind.FAILED
        "STOPPED", "CANCELLED" -> V4TraceOutcomeKind.STOPPED
        else -> V4TraceOutcomeKind.UNAVAILABLE
    }

    fun title(status: String?): String = when (status) {
        "COMPLETED" -> "Task completed"
        "RUNNING" -> "Task running"
        "SUSPENDED", "HUMAN_OR_GATE" -> "Waiting for you"
        "CANCELLED" -> "Task cancelled"
        "STOPPED" -> "Task stopped"
        "NON_CONVERGENT", "NON_CONVERGENCE" -> "Task did not converge"
        "FAILED" -> "Task failed"
        null, "" -> "Result unavailable"
        else -> "Status unavailable"
    }

    /** Read-only context for this record; never assign success or a pending action from copy. */
    fun context(status: String?, hasResult: Boolean): String? = when (status) {
        null, "" -> "This task record couldn’t be opened."
        "RUNNING" -> "A final result hasn’t been recorded yet."
        "SUSPENDED", "HUMAN_OR_GATE" -> "Review the request in Cyclone. This page only shows the record."
        "COMPLETED", "FAILED", "STOPPED", "CANCELLED", "NON_CONVERGENT", "NON_CONVERGENCE" ->
            if (hasResult) null else "No result summary was recorded."
        else -> "Cyclone can’t identify the saved status."
    }

    /** RESULT is not itself a check, and the store uses STOPPED for every non-complete terminal event. */
    fun eventHeading(eventKind: String, ok: Boolean?, status: String): String = when (eventKind) {
        "RESULT" -> "Recorded result"
        "VERIFICATION" -> when (ok) {
            true -> "Check passed"
            false -> "Check didn’t pass"
            null -> "Verification"
        }
        "STOPPED" -> when (kind(status)) {
            V4TraceOutcomeKind.FAILED, V4TraceOutcomeKind.STOPPED -> title(status)
            else -> "Run ended"
        }
        else -> eventKind
    }
}
