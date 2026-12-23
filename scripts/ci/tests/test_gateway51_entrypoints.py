"""Private 5.1 entry-point contract; the trust engine, native controls and state projection have separate JVM tests."""
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET

ROOT=Path(__file__).resolve().parents[3]
MAIN=ROOT/"apps/mobile/app/src/main"
K=MAIN/"java/com/cyclone/mobile"
G=K/"gateway"
def read(path):return path.read_text(encoding="utf-8")

class Gateway51EntryPoints(unittest.TestCase):
    def test_only_the_native_gateway_is_a_decision_surface(self):
        names="{http://schemas.android.com/apk/res/android}"
        rows=ET.parse(MAIN/"AndroidManifest.xml").findall("application/activity")
        entries=[r for r in rows if r.get(names+"name","").endswith("GatewaySettingsActivity")]
        self.assertEqual(len(entries),1)
        self.assertEqual(entries[0].get(names+"exported"),"false")
        home,settings=read(K/"ui/v32/CycloneV32App.kt"),read(K/"ui/v32/CycloneSettings426.kt")
        note,view=read(G/"GatewayTrustPrompt.kt"),read(G/"GatewaySettingsActivity.kt")
        self.assertIn("GatewaySettingsActivity.reviewIntent",home);self.assertIn("GatewaySettingsActivity::class.java",settings)
        self.assertIn("GatewaySettingsActivity.reviewIntent",note)
        self.assertNotIn(".addAction(",note)
        self.assertIn("Open Cyclone on your phone to review.",note)
        for presentation in (home,settings,note):
            self.assertNotIn(".decideTrust(",presentation);self.assertNotIn(".decideQrForUser(",presentation)
        self.assertIn("GatewayV33TrustManager.decideTrust(activity, native.challengeId, allow)",view)

    def test_opening_a_qr_only_stages_a_local_comparison(self):
        main=read(K/"MainActivity.kt"); handler=main.split("private fun handlePairingIntent",1)[1].split("private fun ",1)[0]
        self.assertIn("value.data = null",handler);self.assertIn("offerQrPayload",handler)
        self.assertIn("expectedQr = offer",handler);self.assertNotIn("approve",handler.lower())
        runtime=read(G/"GatewayDesktopRuntime.kt"); stage=runtime.split("fun offerQrPayload(",1)[1].split("@Synchronized",1)[0]
        self.assertIn("engine.reviewQr(",stage);self.assertNotIn("engine.approveQr(",stage)
        view=read(G/"GatewaySettingsActivity.kt")
        for marker in ("it.first == qrGeneration", "current?.challengeId == native.challengeId", "hasWindowFocus()", "Lifecycle.State.RESUMED", "isDeviceLocked"):
            self.assertIn(marker,view)
        ui=read(G/"GatewayComponents51.kt")
        self.assertIn("scroll.scrollTo(0)",ui);self.assertIn('GatewayDecision51("Allow"',ui);self.assertIn('GatewayDecision51("Deny"',ui)

    def test_the_switches_the_pc_waits_for_are_not_behind_a_closed_section(self):
        view=read(G/"GatewaySettingsActivity.kt")
        card=view.split('GatewayCard51("Without the cable") {',1)[1].split('GatewayFold51("Connection settings"',1)[0]
        for switch in ('GatewayToggle51("Stay linked over Wi-Fi"','GatewayToggle51("Keep full run records"'):
            self.assertEqual(view.count(switch),1);self.assertIn(switch,card)

if __name__=="__main__":unittest.main()
