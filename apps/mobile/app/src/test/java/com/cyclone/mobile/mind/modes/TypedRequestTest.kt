package com.cyclone.mobile.mind.modes

import com.cyclone.mobile.mind.decide.Decider
import org.junit.Assert.*
import org.junit.Test

/** Words typed into Cyclone's own bar are meant for Cyclone. They get an answer or a run, never silence. */
class TypedRequestTest {
    @Test fun `a model can't throw a typed request away`() {
        val r = ModeRouter.heard(Route(Mode.IGNORE, "every decision model: not meant for Cyclone", by = Decider.DECISIONS), voice = false)
        assertEquals(Mode.FLASH, r.mode)
        assertTrue(r.why, "not meant for Cyclone" in r.why)
    }

    @Test fun `typed small talk and a typed no get a short answer`() {
        for (by in listOf(Decider.GRAMMAR, Decider.RULES)) {
            val r = ModeRouter.heard(Route(Mode.IGNORE, "just chatter, not a task", by = by), voice = false)
            assertEquals(Mode.ANSWER, r.mode)
            assertFalse(r.answer.isNullOrBlank())
        }
    }

    @Test fun `speech that wasn't for Cyclone is still ignored, and other routes don't change`() {
        val ignored = Route(Mode.IGNORE, "not meant for Cyclone", by = Decider.DECISIONS)
        assertSame(ignored, ModeRouter.heard(ignored, voice = true))
        for (mode in listOf(Mode.INSTANT, Mode.FLASH, Mode.MIND, Mode.ANSWER)) {
            val r = Route(mode, "x"); assertSame(r, ModeRouter.heard(r, voice = false))
        }
    }
}
