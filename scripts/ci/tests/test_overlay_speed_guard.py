"""Plan 60 / alpha.134 guard: the overlay's speed work never changes what keeps the agent's view clear, the Glass
mirror visible and the Secrets card protected; and the constant per-frame work stays gone."""
from __future__ import annotations

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
MOBILE = ROOT / "apps/mobile/app/src/main/java/com/cyclone/mobile"
OVERLAY = MOBILE / "ui/overlay"


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


class OverlayLiteKeepsTheWindows(unittest.TestCase):
    def test_lite_changes_no_window_type_flag_or_capture_rule(self):
        lite = read(OVERLAY / "OverlayLite.kt")
        for word in ("FLAG_", "TYPE_", "updateViewLayout", "addView", "LayoutParams"):
            self.assertNotIn(word, lite, word)
        controller = read(MOBILE / "ai/OverlayChromeController.kt")
        # Alpha.30: only the Secrets card is capture-protected (a secure full-width window blacks out the Glass mirror).
        self.assertIn("secretVisible = com.cyclone.mobile.secrets.SecretsCardRuntime.state.value?.visible == true", controller)
        # Every Cyclone window stays an accessibility overlay: that is what the agent's reads filter out.
        self.assertNotIn("TYPE_APPLICATION_OVERLAY", controller)

    def test_strokes_on_the_glass_still_hide_it(self):
        dispatch = read(MOBILE / "HumanGestureDispatch.kt")
        self.assertIn("OverlayGesturePassthrough.withHostStroke(gestureBounds(gesture))", dispatch)
        controller = read(MOBILE / "ai/OverlayChromeController.kt")
        sync = controller[controller.index("fun syncHostGesturePassthrough"):controller.index("private fun recordIdleTap")]
        self.assertIn("Choreographer.getInstance().postFrameCallback", sync)
        self.assertIn("entering && windowsTouched", sync)


class TheConstantWorkStaysGone(unittest.TestCase):
    def test_no_always_on_frame_sources(self):
        plane = read(OVERLAY / "PlanePill.kt")
        symbol = plane[plane.index("internal fun PlaneSymbol"):plane.index("private fun DrawScope.screen")]
        setup, drawing = symbol.split("Canvas(", 1)
        self.assertRegex(setup, r"val\s+lite\s*=\s*OverlayLite\.active")
        self.assertRegex(setup, r"val\s+settled\s*=\s*if\s*\(\s*!lite\s*\)\s*animateFloatAsState\([^\n]+\)\s*else\s+null")
        self.assertRegex(setup, r"(?s)val\s+sweep\s*=\s*if\s*\(\s*!lite\s*&&\s*look\s*==\s*PlanePillLook\.SWITCHING\s*\)\s*"
                                r"rememberInfiniteTransition\([^)]*\)\s*\.animateFloat\(.*?\)\s*else\s+null")
        self.assertEqual(symbol.count("rememberInfiniteTransition("), 1, "no unconditional or duplicate animation clock")
        self.assertEqual(symbol.count("animateFloatAsState("), 1, "no ungated settled animation")
        self.assertNotRegex(setup, r"(?:sweep|settled)\s*\??\.value", "state is read while drawing, not composing")
        self.assertRegex(drawing, r"val\s+light\s*=\s*sweep\?\.value\s*\?:\s*settled\?\.value\s*\?:\s*"
                                  r"if\s*\(look == PlanePillLook\.SWITCHING\)\s*0\.5f\s*else\s*target")
        composer = read(OVERLAY / "OverlayAppleLiquidComposer.kt")
        self.assertIn("while (working && gesture.live(", composer)
        stack = read(OVERLAY / "OverlayGlassStack.kt")
        self.assertIn('if (working && !OverlayLite.active) rememberInfiniteTransition(label = "Island ring")', stack)
        self.assertIn('if (fraction == null && !OverlayLite.active) rememberInfiniteTransition(label = "Progress")', stack)

    def test_updates_that_change_nothing_cost_nothing(self):
        runtime = read(OVERLAY / "OverlayChromeRuntime.kt")
        self.assertIn("if (after != before) controller?.render(after)", runtime)
        notes = read(OVERLAY / "AgentTaskNotificationRuntime.kt")
        self.assertIn("NotificationPacer.Decision.Skip -> Unit", notes)

    def test_lite_drops_the_per_frame_work(self):
        self.assertIn("&& !lite", read(OVERLAY / "glass/GlassBlur.kt"))
        self.assertIn("lite -> TraceFieldMode.OFF", read(OVERLAY / "tracefield/TraceFieldPolicy.kt"))
        tilt = read(OVERLAY / "glass/TiltGlass.kt")
        self.assertIn("val lite = flat ?: com.cyclone.mobile.ui.overlay.OverlayLite.active", tilt)
        self.assertIn("if (dots && !lite", tilt)
        self.assertLess(tilt.index("if (lite) {"), tilt.index("val xs = ArrayList<Float>()"), "Fast returns before any dot is placed")
        self.assertIn("if (OverlayLite.active) {", read(OVERLAY / "VoiceTide.kt"))

    def test_still_dots_are_drawn_once(self):
        tilt = read(OVERLAY / "glass/TiltGlass.kt")
        self.assertIn("still != null && still.holds(theta, power, t, energy)", tilt)
        self.assertRegex(read(OVERLAY / "OverlayMotion.kt"), r"if \(OverlayLite\.active\) snap\(\)")

    def test_the_overlay_moves_quickly(self):
        motion = read(OVERLAY / "OverlayMotion.kt")
        stiffness = float(re.search(r"const val STIFFNESS = ([0-9.]+)f", motion).group(1))
        self.assertGreaterEqual(stiffness, 800, "the overlay's spring settles in about 230 ms or less")
        swap_in = int(re.search(r"SWAP_IN_MS = (\d+)", motion).group(1))
        self.assertLessEqual(swap_in, 120)


class PresetsFollowThePhone(unittest.TestCase):
    def test_three_presets_and_the_overlay_adapts_to_heat_and_battery_saver(self):
        policy = read(MOBILE / "ui/v32/ask/AskQualityPolicy.kt")
        self.assertIn('FULL("Premium"), STANDARD("Standard"), LITE("Lite")', policy)
        controller = read(MOBILE / "ai/OverlayChromeController.kt")
        self.assertIn("OverlayEffectsPolicy.adapt(quality", controller)
        self.assertIn("PhoneLoad.start(service)", controller)
        self.assertIn("PhoneLoad.stop(service)", controller)
        effects = read(OVERLAY / "OverlayEffects.kt")
        # Load is read from Android's own signals only: nothing polls and nothing measures frames.
        self.assertIn("addThermalStatusListener", effects)
        self.assertIn("ACTION_POWER_SAVE_MODE_CHANGED", effects)
        for word in ("FLAG_", "TYPE_", "updateViewLayout", "addView", "LayoutParams"):
            self.assertNotIn(word, effects, word)

    def test_a_live_overlay_that_lost_its_window_comes_back(self):
        controller = read(MOBILE / "ai/OverlayChromeController.kt")
        self.assertIn("live && !hostStroke && (!hasRoot || (wasOnScreen && !attached))", controller)
        self.assertIn("checkHealth()", controller[controller.index("private val lockCheck"):controller.index("private fun watchLockScreen")])


if __name__ == "__main__":
    unittest.main()
