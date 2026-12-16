"""Keep the ordinary Ask path on its single driver, not a Labs or settings arm."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[3]
MIND = ROOT / "apps/mobile/app/src/main/java/com/cyclone/mobile/mind"

class DriverDefault(unittest.TestCase):
    def test_owner_ask_enters_main_driver(self):
        mission = (MIND / "mission/MindMissions.kt").read_text()
        routing = mission[mission.index("val oneMind ="):mission.index("val directTools =")]
        self.assertIn("runOneMind(context, run", routing)
        run = mission[mission.index("private fun runOneMind"):mission.index("/** Every model call")]
        self.assertIn("AndroidMinds.crew(toolbox, key", run)
        self.assertIn("Conductor(run.id, run.mission.goal, profile, crew", run)
        self.assertIn('.put("driver", com.cyclone.mobile.mind.one.Driver84.VERSION)', run)
        self.assertNotIn("driverOpt", run)

    def test_driver_has_no_action_port_or_privileged_route(self):
        code = (MIND / "one/Driver84.kt").read_text()
        crew = (MIND / "one/Crew.kt").read_text()
        self.assertIn("Driver84(", (MIND / "one/StepEngine.kt").read_text())
        self.assertIn("StepEngine(eyes, board, hands, breaker", crew)
        for not_a_reader in ("PhoneToolExecutor", "MindToolbox", "execute(", "send(", "awaitApproval", "Settings"):
            self.assertNotIn(not_a_reader, code)

if __name__ == "__main__":
    unittest.main()
