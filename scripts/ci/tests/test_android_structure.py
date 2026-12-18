"""Boundary tests for Android build ownership, independent of the current release number."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[3]
MOBILE = ROOT / "apps/mobile"
SOURCE = MOBILE / "app/src/main/java/com/cyclone/mobile"


def project_dependencies(module):
    source = (MOBILE / module / "build.gradle.kts").read_text(encoding="utf-8")
    return set(re.findall(r'(\w+)\s*\(\s*project\(\s*"(:[^"]+)"\s*\)\s*\)', source))


class AndroidStructure(unittest.TestCase):
    def test_test_and_connector_modules_stay_out_of_the_phone_runtime(self):
        app = project_dependencies("app")
        self.assertIn(("implementation", ":mobilerun-embedded"), app)
        self.assertEqual({"testImplementation"}, {scope for scope, name in app if name == ":test-android-json"})
        self.assertFalse(any(name.startswith(":connector-") for _, name in app))
        self.assertEqual({("implementation", ":connector-client")}, project_dependencies("connector-sample"))

    def test_model_catalog_is_data_and_not_an_action_entry_point(self):
        catalog = (SOURCE / "mind/MindToolCatalog.kt").read_text(encoding="utf-8")
        self.assertNotRegex(catalog, r"(?m)^import android[.x]")
        self.assertNotRegex(catalog, r"\b(PhoneToolExecutor|CycloneAgentEnvironmentApi|RunWorkFence)\b")
        toolbox = (SOURCE / "mind/PhoneMindToolbox.kt").read_text(encoding="utf-8")
        self.assertRegex(toolbox, r"val SPECS:\s*List<MindToolSpec>\s*=\s*MindToolCatalog\.SPECS")

    def test_trace_db_is_not_a_transport_or_ui_entry_point(self):
        source = (SOURCE / "ai/AgentTraceStore.kt").read_text(encoding="utf-8")
        self.assertNotRegex(source, r"\b(TelepathicWan|CycloneAccessibilityService|AiTraceOverlayV27Runtime)\b")
        presentation = (SOURCE / "ai/TracePresentation.kt").read_text(encoding="utf-8")
        self.assertNotRegex(presentation, r"(?m)^import android[.x]")

    def test_android_setup_has_one_active_map_and_retired_script_is_archived(self):
        readme = (MOBILE / "README.md").read_text(encoding="utf-8")
        self.assertIn("../../release/version.toml", readme)
        self.assertIn("../../docs/architecture/android.md", readme)
        self.assertTrue((ROOT / "docs/architecture/android.md").is_file())
        name = "integrate_v293_teach_sandbox.py"
        self.assertFalse((MOBILE / "tools" / name).exists())
        self.assertTrue((ROOT / "docs/archive/android-tools" / name).is_file())
