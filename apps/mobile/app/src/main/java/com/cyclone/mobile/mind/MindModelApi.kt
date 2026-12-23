package com.cyclone.mobile.mind

import org.json.JSONArray

data class MindUsage(val promptTokens: Int = 0, val completionTokens: Int = 0, val costUsd: Double = 0.0,
    /** Of the prompt: read back from the provider's cache. Of the answer: spent on thinking. */
    val cachedTokens: Int = 0, val reasoningTokens: Int = 0) {
    operator fun plus(other: MindUsage) = MindUsage(promptTokens + other.promptTokens,
        completionTokens + other.completionTokens, costUsd + other.costUsd,
        cachedTokens + other.cachedTokens, reasoningTokens + other.reasoningTokens)
}

data class MindModelReply(
    val text: String,
    val toolCalls: List<MindToolCall>,
    val reasoningDetails: JSONArray? = null,
    val usage: MindUsage = MindUsage(),
    val latencyMs: Long = 0,
    /** Why the model stopped writing, in the provider's word ("stop", "length", "tool_calls"); empty when it didn't say. */
    val finish: String = "",
) {
    /** The answer ran into its length limit, so what is there may be half of it, or nothing after a long thought. */
    val cutOff: Boolean get() = finish == "length"
}

data class MindModelRequest(
    val messages: JSONArray,
    val tools: List<MindToolSpec>,
    val nativeTools: Boolean,
    val budgetMs: Long,
)

/** Typed failures so the loop can decide: wait and retry, switch to the backup model, or stop honestly. */
sealed class MindModelError(message: String) : Exception(message) {
    class RateLimited(message: String, val retryAfterMs: Long = 2_000) : MindModelError(message)
    class Transient(message: String) : MindModelError(message)
    class Deadline(message: String) : MindModelError(message)
    class Paused : MindModelError("The decision was retired by Pause. Read the current screen before continuing.")
    class Cancelled : MindModelError("The mission was stopped.")
    class ToolsUnsupported(message: String) : MindModelError(message)
    class Fatal(message: String) : MindModelError(message)
}

interface MindModel {
    val id: String
    val label: String
    val vision: Boolean
    fun complete(request: MindModelRequest): MindModelReply
}

/**
 * Plan 69 §6: a model that hands over its text while it writes, so a streamed plan starts acting on its first line.
 * [onText] gets each new piece of text in order; the returned reply is the whole answer.
 */
interface StreamingMindModel : MindModel {
    fun stream(request: MindModelRequest, onText: (String) -> Unit): MindModelReply
}
