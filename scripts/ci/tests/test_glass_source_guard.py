"""Glass over other apps (GlassSource): the picture of the app below is memory-only and never Cyclone's own window.

The owner decided that Glass may refract other apps. These checks keep the boundaries that make that safe: the picture
is never written, logged or sent; only the app window below is captured (Android 14 window capture, never the display
with Cyclone's own windows on it); looks never spend a screenshot while an agent acts; and a window that refuses
capture falls back to the frosted look.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
MOBILE = ROOT / "apps/mobile/app/src/main/java/com/cyclone/mobile"
SOURCE = MOBILE / "ui/overlay/water/GlassSource.kt"
SERVICE = MOBILE / "CycloneAccessibilityService.kt"
LIVE = MOBILE / "ai/vision/live/LiveVisionRuntime.kt"


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def code(path: Path) -> str:
    """The file without comment lines, so a doc comment can't satisfy or trip a check."""
    return "\n".join(l for l in read(path).splitlines() if not l.strip().startswith(("//", "*", "/*")))


def test_the_picture_is_never_written_logged_or_sent():
    body = code(SOURCE)
    for banned in ("compress(", "FileOutputStream", "File(", "cacheDir", "Log.", "DeviceState.addLog", "Http", "Socket",
                   "AgentTrace", "Diagnostics", "Brain"):
        assert banned not in body, banned


def test_only_the_app_window_below_is_captured_never_cyclone():
    service = read(SERVICE)
    glass = service[service.index("private fun connectGlassSource()"):service.index("override fun onDestroy()")]
    assert "takeScreenshotOfWindow(id, screenshotExecutor, callback)" in glass
    assert "takeScreenshot(Display" not in glass
    assert "if (window.root?.packageName?.toString() == packageName) return@connect false" in glass
    # Events from Cyclone's own windows never ask for a picture (the glass would chase itself).
    assert "GlassSource.watching && event.packageName?.toString() != packageName" in service


def test_looks_never_take_a_screenshot_while_an_agent_acts():
    body = code(SOURCE)
    request = body[body.index("private fun requestCapture()"):body.index("private val callback")]
    assert "if (agentBusy()) return" in request
    assert "MIN_INTERVAL_MS" in request
    service = read(SERVICE)
    assert "DeviceState.controller == DeviceState.Controller.AGENT" in service[service.index("private fun connectGlassSource()"):]
    # The controller is AGENT on a phone at rest too; alone it is not "busy", or the glass never gets its picture.
    assert "injectedRecently()" in service[service.index("private fun connectGlassSource()"):service.index("override fun onDestroy()")]
    # A run's own window observation feeds the glass instead.
    assert "GlassSource.ingest(bitmap, rect.left, rect.top, target.id)" in read(LIVE)


def test_a_window_that_refuses_capture_gets_the_frosted_look():
    body = code(SOURCE)
    assert "ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) refused()" in body
    assert "ERROR_TAKE_SCREENSHOT_SECURE_WINDOW" in read(LIVE)
    refused = body[body.index("fun refused()"):body.index("fun clear()")]
    assert "_frame.value = null" in refused


def test_the_picture_leaves_with_the_glass():
    body = code(SOURCE)
    assert "if (enabled && watchers.decrementAndGet() == 0) clear()" in body
    assert "if (!watching || screen.isRecycled) return" in body


def test_a_hidden_or_locked_overlay_takes_no_picture():
    body = code(SOURCE)
    assert "val watching: Boolean get() = shown && watchers.get() > 0" in body
    controller = read(MOBILE / "ai/OverlayChromeController.kt")
    locked = controller[controller.index("private fun hideLockedWindows()"):]
    assert "GlassSource.overlayShown(false)" in locked[:locked.index("return true")]
    assert "GlassSource.overlayShown(visible)" in controller


def test_a_picture_made_before_the_glass_left_is_never_shown():
    body = code(SOURCE)
    clear = body[body.index("fun clear()"):body.index("private fun publish(")]
    assert "epoch += 1" in clear
    publish = body[body.index("private fun publish("):body.index("private fun requestCapture()")]
    # The hand-over happens on the main thread, in order with clear(), and checks nothing changed meanwhile.
    assert "main.post {" in publish
    assert "if (!watching || made != epoch) { small.recycle(); return@post }" in publish


def test_android_saying_too_soon_retries_a_few_times_only():
    body = code(SOURCE)
    assert "ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && retries < MAX_RETRIES" in body
    assert "private const val MAX_RETRIES = 3" in body
