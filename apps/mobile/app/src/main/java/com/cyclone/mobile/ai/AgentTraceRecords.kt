package com.cyclone.mobile.ai

data class AiTraceSession(
    val id: String,
    val goal: String,
    val model: String,
    val status: String,
    val startedAt: Long,
    val endedAt: Long?,
    val result: String?,
    val decisions: Int,
)

data class AiTraceEvent(
    val id: String,
    val sessionId: String,
    val timestampMs: Long,
    val kind: String,
    val displayText: String,
    val code: String?,
    val ok: Boolean?,
    val detail: String?,
)
