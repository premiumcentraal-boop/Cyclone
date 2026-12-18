package com.cyclone.mobile.ui.overlay

import com.cyclone.mobile.runtime.background.*
import com.cyclone.mobile.ui.overlay.cy.PocketClaims
import com.cyclone.mobile.ui.overlay.cy.PocketRead
import com.cyclone.mobile.ui.overlay.cy.PocketWitness
import org.junit.Assert.*
import org.junit.Test

class LedgerProofTest {
    private val task = WorkspaceTaskUi(
        taskId = "review", sessionId = "local", displayId = 0, app = "Calendar", packageName = "example",
        goal = "Check my calendar", phase = TaskPhase.WORKING, controlRevision = 8, startedAtMs = 100L,
        workspaceId = "sample", workspaceGeneration = 2,
    )
    private val active = TaskHarnessState.begin(task, "phone.open_app")
    private val done = TaskHarnessState.finish(
        active, TaskOperationEvidence("local", 0, 8, true, true, true, "EXPECTED_PACKAGE", "sample", 2),
    )
    private val vocabulary = LedgerVocabulary(task.app)
    private fun read(t: WorkspaceTaskUi) = LedgerProgress.read(t, false, vocabulary)
    private fun stage(id: Int, status: OutcomeStageStatus, name: String = "Search calendar") =
        OutcomeStage("s$id", id, "example", "Calendar", null, name, status = status)
    private fun next(list: List<OutcomeStage>) =
        read(task.copy(plannedStages = list)).rows.firstOrNull { it.role == LedgerRole.NEXT }

    @Test fun neverSkipOverAProblemToShowAReassuringQueue() {
        val now = stage(0, OutcomeStageStatus.ACTIVE)
        val later = stage(2, OutcomeStageStatus.QUEUED, "Suggest a time")
        for (middle in listOf(OutcomeStageStatus.BLOCKED, OutcomeStageStatus.NEEDS_INPUT,
                OutcomeStageStatus.CANCELLED, OutcomeStageStatus.FAILED)) {
            assertNull(next(listOf(now, stage(1, middle), later)))
        }
        assertNull(next(listOf(now, later.copy(dependsOn = listOf("absent")))))
        assertNull(next(listOf(now, later.copy(id = now.id))))
        assertNull(next(listOf(now, later.copy(order = -1))))
        assertNull(next(listOf(now.copy(objective = "Email account PIN"), later)))
        assertNull(next(listOf(now, later.copy(objective = "Send a password"))))
        assertEquals("Suggest a time", next(listOf(now, later.copy(dependsOn = listOf(now.id))))?.label)
        val previous = stage(0, OutcomeStageStatus.COMPLETED)
        val current = stage(1, OutcomeStageStatus.ACTIVE)
        val dependent = later.copy(dependsOn = listOf(previous.id, current.id))
        assertNotNull(next(listOf(previous, current, dependent)))
        assertNull(next(listOf(previous.copy(status = OutcomeStageStatus.FAILED), current, dependent)))
    }

    @Test fun appChangeNeverBorrowsThePreviousVocabulary() {
        val wrongApp = done.copy(app = "Notes")
        assertFalse(read(wrongApp).rows.any { it.role == LedgerRole.VERIFIED })
        assertTrue(read(wrongApp).proof?.done.isNullOrEmpty())
        val changed = TaskHarnessState.begin(task.copy(app = "Notes"), "phone.open_app")
        assertEquals("Opening Notes", read(changed).rows.single().label)
    }

    @Test fun noAnimationForBackfillStaleEvidenceOrARequestedButUnprovenAction() {
        val proof = checkNotNull(read(active).proof)
        val finish = checkNotNull(read(done).proof)
        assertEquals(1L, proof.active)
        assertEquals(setOf(1L), finish.done)
        fun transition(a: PocketRead?, b: PocketRead?, cut: Long = 1, elapsed: Long = 1) =
            PocketWitness(PocketClaims()).let { witness ->
                assertFalse(witness.observe(a, true, 1, 1000))
                witness.observe(b, true, cut, 1000 + elapsed)
            }
        assertTrue(transition(proof, finish))
        assertFalse(transition(null, finish))
        assertFalse(transition(finish, finish))
        assertFalse(transition(proof, finish, cut = 2))
        assertFalse(transition(proof, finish, elapsed = 20_001))
        val row = done.semanticSteps.single()
        for (candidate in listOf(
            done.copy(controlRevision = 9), done.copy(sessionId = "other"), done.copy(traceSessionId = "new"),
            done.copy(displayId = 1), done.copy(workspaceGeneration = 3), done.copy(startedAtMs = 22),
            done.copy(semanticSteps = listOf(row.copy(evidence = "UNVERIFIED"))),
            done.copy(semanticSteps = listOf(row.copy(state = SemanticStepState.FAILED))),
            done.copy(semanticSteps = listOf(row.copy(label = "Meeting booked"))),
            done.copy(semanticSteps = listOf(row.copy(id = 9))),
            done.copy(semanticSteps = listOf(row, row)), done.copy(workspaceId = null),
            done.copy(loginAutofill = true), done.copy(phase = TaskPhase.PAUSED),
            done.copy(interruption = TaskInterruption("PAUSED", "Waiting")),
        )) assertFalse(transition(proof, read(candidate).proof))
        assertNull(LedgerProgress.read(done, true).proof)
    }

    @Test fun oneCueMatchesTheLastCheckAndCannotSurvivePauseOrReplay() {
        val witness = PocketWitness(PocketClaims())
        val next = TaskHarnessState.begin(done, "phone.scroll")
        fun accept(t: WorkspaceTaskUi, time: Long, allowed: Boolean = true) =
            witness.observe(read(t).proof, allowed, 0, time)
        assertFalse(accept(active, 100))
        assertTrue(accept(next, 200)) // completion and the next action can arrive in one observation
        assertFalse(accept(next, 1005))
        assertFalse(accept(next, 1010, allowed = false))
        val moved = TaskHarnessState.finish(
            next, TaskOperationEvidence("local", 0, 8, true, true, true, "SEMANTIC_PAGE_CHANGED", "sample", 2),
        )
        assertFalse(accept(moved, 2000))
        assertEquals("Page moved", read(moved).rows.first().label)
        assertEquals(setOf(2L), read(moved).proof?.done)
    }
}
