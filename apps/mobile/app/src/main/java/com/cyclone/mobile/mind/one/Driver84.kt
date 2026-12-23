package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.modes.InstantGrammar
import com.cyclone.mobile.runtime.session.ObservationIdentity

/**
 * Driver 8.4: verification of a planned control reveal, not a second action engine.
 * This owner-session state is transient; it never learns a target or grants action authority.
 * The crew calls the original toolbox once. This class can only ask for a read or a different plan.
 */
internal class Driver84(
    private val now: () -> Long,
    private val active: () -> Boolean,
    private val pause: () -> Unit,
) {
    companion object {
        /** The driver as a whole (looking, waiting, pressing, thinking), written into every run record. 9.2 keeps 8.4's checks in this file. */
        const val VERSION = "9.2"
        private const val MAX_OBSERVATIONS = 3
        private const val LEASE_MS = 1_000L
        private const val READBACK_LIMIT_MS = 6_500L

        private val MENU = Regex("^(?:menu|options|more(?: options| actions)?|actions|context menu|(?:show|open|view) (?:[a-z ]{0,30} )?(?:menu|options|actions))$")
        /** A tap on an ordinary control may have committed an effect. Only check explicitly identified reveal tools. */
        fun target(step: Step, tool: String, control: StepControl): Expect.Control? {
            if (step.risk != Risk.UNDOABLE || control.editable ||
                (tool != "long_press" && (tool != "tap" || !MENU.matches(InstantGrammar.normalize(control.label))))) return null
            return when (val expect = step.expect) {
                is Expect.Control -> expect
                is Expect.All -> expect.parts.filterIsInstance<Expect.Control>().singleOrNull()
                    ?.takeIf { expect.parts.all { p -> p is Expect.Control || p is Expect.Shows || p is Expect.AppIs } }
                else -> null
            }
        }
    }

    data class Source(val packageName: String, val identity: ObservationIdentity, val scene: String) {
        fun sameScope(other: Source): Boolean =
            packageName == other.packageName && identity.sessionId == other.identity.sessionId &&
                identity.displayId == other.identity.displayId && identity.profileId == other.identity.profileId &&
                identity.workspaceId == other.identity.workspaceId && identity.workspaceGeneration == other.identity.workspaceGeneration &&
                identity.executionGeneration == other.identity.executionGeneration && identity.rotation == other.identity.rotation &&
                identity.width == other.identity.width && identity.height == other.identity.height
    }

    data class Proposal(val tool: String, val controlKey: String)
    data class Ticket(val source: Source, val goalVersion: Int, val label: String, val proposal: Proposal, val started: Long)
    enum class Proof { CONFIRMED, UNCHANGED, UNVERIFIED }

    private var stopped = false
    private var failed: Ticket? = null
    private var routing: Ticket? = null
    private var usedAlternate = false

    /** Gates the next planned step, finish and direct wheel while the prior reveal has no postcondition. */
    fun unresolved(): Boolean = routing != null || stopped
    private fun stopped(): Boolean { stopped = true; return false }

    private fun source(screen: StepScreen?, after: Long, forRebind: Boolean = false): Source? {
        screen ?: return null
        val id = screen.observation ?: return null
        val start = id.startedMonotonicMs ?: return null
        val end = id.endedMonotonicMs ?: return null
        val window = id.windowSignature?.takeIf { it.isNotBlank() } ?: return null
        if (!active() || screen.sensitive || screen.weak || id.freshness != "current" || id.captureClock != "uptimeMillis" ||
            id.evidenceId.isBlank() || id.sessionId.isBlank() || id.generation <= 0 ||
            id.displayId < 0 || (id.displayId != 0 && (id.workspaceId == null || id.workspaceGeneration == null)) ||
            screen.packageName.isBlank() || screen.identity.isBlank() ||
            start < after || end - start !in 0L until LEASE_MS ||
            now() - end !in 0L until (if (forRebind) READBACK_LIMIT_MS else LEASE_MS)) return null
        return Source(screen.packageName, id, window + "|" + screen.identity)
    }

    private fun newer(before: Source, after: Source): Boolean =
        before.sameScope(after) && after.identity.generation > before.identity.generation &&
            after.identity.evidenceId != before.identity.evidenceId &&
            after.identity.startedMonotonicMs!! >= before.identity.endedMonotonicMs!!

    private fun matching(s: StepScreen, target: String): List<StepControl> =
        s.controls.filter { InstantGrammar.normalize(it.label) == target }

    fun prepare(step: Step, version: Int, tool: String, selected: StepControl, before: StepScreen): Ticket? {
        val wanted = target(step, tool, selected)?.let { InstantGrammar.normalize(it.label) }?.takeIf(String::isNotBlank) ?: return null
        val old = source(before, 0) ?: return null
        val key = selected.driverKey ?: return null
        val proposal = Proposal(tool, key)
        if (unresolved() || selected.editable || matching(before, wanted).isNotEmpty() ||
            failed?.let { it.source.sameScope(old) && it.source.scene == old.scene && it.proposal == proposal } == true) return null
        return Ticket(old, version, wanted, proposal, now())
    }

    fun shouldRefresh(before: StepScreen): Boolean =
        before.observation?.endedMonotonicMs?.let { now() - it >= LEASE_MS } == true

    /** Same source, stable enabled target, and same visible content; otherwise the leader must reconsider. */
    fun rebind(before: StepScreen, after: StepScreen, selected: StepControl): StepControl? {
        val old = source(before, 0, forRebind = true) ?: return null
        val current = source(after, 0) ?: return null
        val key = selected.driverKey ?: return null
        if (!newer(old, current) || old.scene != current.scene || before.fingerprint != after.fingerprint) return null
        return after.controls.singleOrNull { it.driverKey == key && it.label == selected.label && it.role == selected.role && !it.editable }
    }

    /** At most three local observations, with no tool dispatch and no new provider call. The reader owns capture. */
    fun confirm(ticket: Ticket, read: () -> StepScreen?, holds: (StepScreen) -> Boolean): Pair<Proof, StepScreen?> {
        var sample: StepScreen? = null
        var previous = ticket.source
        var stable: Pair<String, String>? = null
        var empty = 0
        val end = minOf(ticket.started + READBACK_LIMIT_MS, now() + LEASE_MS)
        repeat(MAX_OBSERVATIONS) { i ->
            if (!active() || now() >= end) return Proof.UNVERIFIED to null
            if (i > 0) pause()
            if (!active() || now() >= end) return Proof.UNVERIFIED to null
            // One transient unavailable frame can recover. It is never counted towards either quorum.
            val s = read() ?: return@repeat
            sample = s
            val captured = source(s, ticket.started) ?: return Proof.UNVERIFIED to null
            if (now() >= end || !newer(previous, captured)) return Proof.UNVERIFIED to null
            previous = captured
            val matched = matching(s, ticket.label)
            if (matched.isNotEmpty()) {
                // A label alone is not a trusted control. Do not ignore a competing match, a passive label or a disabled item.
                val proved = matched.singleOrNull()?.takeIf { it.nativeWitness }?.driverKey ?: return Proof.UNVERIFIED to null
                val witness = captured.scene to proved
                if (!holds(s)) return Proof.UNVERIFIED to null
                if (stable == witness) return Proof.CONFIRMED to s
                if (stable != null) return Proof.UNVERIFIED to null
                stable = witness
            } else {
                if (stable != null || captured.scene != ticket.source.scene) return Proof.UNVERIFIED to null
                empty++
            }
        }
        return if (empty == MAX_OBSERVATIONS) Proof.UNCHANGED to sample else Proof.UNVERIFIED to null
    }

    fun wouldRepeat(tool: String, control: StepControl, before: StepScreen): Boolean {
        val t = failed ?: return false
        if (t.proposal != Proposal(tool, control.driverKey ?: return false)) return false
        val current = source(before, 0, forRebind = true) ?: return true
        return t.source.sameScope(current) && t.source.scene == current.scene
    }

    fun failed(ticket: Ticket, proof: Proof): Boolean {
        failed = ticket
        if (proof != Proof.UNCHANGED || usedAlternate || !active()) return stopped()
        routing = ticket
        return true
    }

    /** Only the lead may propose Back, and only from the same verified origin. This function does not send it. */
    fun reserveBack(step: Step, version: Int, before: StepScreen): Source? {
        val t = routing ?: return null
        val s = source(before, t.started)
        if (s == null || stopped || usedAlternate || version != t.goalVersion || step.action != "back" ||
            step.risk != Risk.UNDOABLE || !newer(t.source, s) || t.source.scene != s.scene ||
            matching(before, t.label).isNotEmpty()) { stopped(); return null }
        usedAlternate = true
        return s
    }

    fun finishBack(from: Source, after: StepScreen?, sentAt: Long, ok: Boolean): Boolean {
        val to = source(after, sentAt) ?: return stopped()
        if (!ok || !usedAlternate || !newer(from, to) || from.scene == to.scene) return stopped()
        routing = null
        return true
    }
}
