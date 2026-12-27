"""Plan 75 alpha 148 (one proof, two models, meaning): the DONE check asks every usable model; a strong proof that no model
answered must hold on a fresh read; control roles order the choices in both languages; recipes are found by meaning."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
MOBILE = ROOT / "apps/mobile/app/src/main/java/com/cyclone/mobile"


def read(path: str) -> str:
    return (MOBILE / path).read_text(encoding="utf-8")


class Alpha148Guard(unittest.TestCase):
    def test_the_done_check_races_every_usable_model_and_counts_the_careful_yes(self):
        crew = read("mind/one/AndroidCrew.kt")
        done = crew[crew.index("    fun doneBoard("):crew.index("    /** The done check may take a little longer")]
        self.assertIn("DecisionRace(lanes, DONE_DEADLINE_MS)", done)
        self.assertIn("val providers = DecisionProvider.entries.filter { it.usable }", done)
        # Driver 9.5: the lowest reading still counts, and a goal shown to be broken lowers it; half an answer is none.
        board = read("mind/one/FusedBoard.kt")
        read_done = board[board.index("fun doneRead(replies: List<DReply>, readItself: Boolean = false): Double?"):].split("}.minOrNull()")[0]
        self.assertIn('reply.noul("done")?.yes ?: return@mapNotNull null', read_done)
        self.assertIn('reply.noul("broken")?.yes ?: return@mapNotNull null', read_done)
        self.assertIn("minOf(done, 1.0 - broken)", read_done)
        # 5.5: one exception to the lowest, for an answer whose figures the phone read itself, when an answer is all that was asked.
        settled = board[board.index("fun settled("):].split("const val FLOOR")[0]
        self.assertIn("if (!readItself) return false", settled)
        self.assertIn('(it.noul("asks")?.yes ?: 0.0) < CONFIRM }) return false', settled)
        # A warning still stops it. Only a hunch (unlikely in its own eyes, and another sees plainly nothing) is averaged.
        self.assertIn("if ((if (hunch(whole)) broken.average() else broken.max()) > RISK_BAR) return false", settled)
        hunch = board[board.index("private fun hunch("):board.index("fun settled(")]
        self.assertIn("all.size > 1 && all.max() < 0.5 && all.min() <= CLEAR_NO", hunch)
        self.assertIn("private const val CLEAR_NO = 0.15", board)
        self.assertNotIn("hunch", read_done)
        self.assertIn("done.max() >= SURE && done.min() >= FLOOR || done.size > 1 && done.min() >= LEANS", settled)

    def test_no_answer_on_a_strong_proof_needs_a_second_read_that_holds(self):
        conductor = read("mind/one/Conductor.kt")
        finish = conductor[conductor.index("    private fun finish(summary: String?) {"):conductor.index("    /** The end report")]
        self.assertIn("code == Verdict.HELD && predicate?.let(::strong) == true && yes == null && current(g)", finish)
        self.assertIn("val (code, yes, again) = scoped(g)", finish)
        self.assertLess(finish.index("runFence?.confirm(g)"), finish.index("end(RunEnd.DONE"))
        self.assertIn("sleep(DONE_SETTLE_MS)", finish)
        self.assertIn("if (current(g)) runCatching { crew.check(predicate, score) }", finish)
        self.assertIn("yes?.let { it >= FusedBoard.YES } ?: (again == Verdict.HELD)", conductor)

    def test_control_roles_order_the_choices_and_never_pick(self):
        fusedboard = read("mind/one/FusedBoard.kt")
        self.assertIn("ControlRoles.matches(step.target.orEmpty(), c)", fusedboard)
        roles = read("mind/one/ControlRoles.kt")
        self.assertIn('"profile" to listOf("profile", "profiel", "mijn profiel"', roles)
        self.assertNotIn("fun pick", roles)

    def test_a_recipe_is_found_by_its_words_and_an_old_key_still_replays(self):
        recipes = read("mind/one/Recipes.kt")
        self.assertIn("fun key(goal: String): String = Replay.keyOf(goal).split(' ')", recipes)
        store = read("mind/one/OneMindStore.kt")
        self.assertIn("book[com.cyclone.mobile.mind.decide.Replay.keyOf(goal)]", store)


if __name__ == "__main__":
    unittest.main()
