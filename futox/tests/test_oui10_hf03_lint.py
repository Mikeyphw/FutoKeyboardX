"""HF03 regression: API guards, resource coverage, count-neutral labels and live messages."""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "java/res"
UIX = ROOT / "java/src/org/futo/inputmethod/latin/uix"

class Oui10Hf03LintTests(unittest.TestCase):
    def test_content_capture_api_guard(self):
        host = (UIX / "collections/ui/CollectionUi.kt").read_text()
        self.assertRegex(host, r"SDK_INT >= 30\) \{\s*window.decorView.importantForContentCapture")
        self.assertRegex(host, r"SDK_INT >= 30\) view.importantForContentCapture")
        self.assertNotIn("SDK_INT >= 29", host)

    def test_fallback_locale_roster_and_formats(self):
        roster = {p.parent for p in RES.glob("values*/strings-futox-oui05.xml")}
        self.assertEqual(len(roster), 92)
        def signatures(path):
            return {e.get("name"): sorted(re.findall(r"%\d+\$[ds]", e.text or ""))
                    for e in ET.parse(path).getroot().findall("string")}
        for n in (5, 6, 8, 9, 10):
            name = f"strings-futox-oui{n:02}.xml"
            files = list(RES.glob("values*/" + name))
            self.assertEqual({p.parent for p in files}, roster)
            expected = signatures(RES / "values" / name)
            for f in files:
                self.assertEqual(signatures(f), expected, str(f))
                self.assertNotIn('translatable="false"', f.read_text())
                self.assertNotIn('tools:ignore', f.read_text())

    def test_legacy_diagnostics_are_used(self):
        panel = (UIX / "actions/StickerAction.kt").read_text()
        backup = (UIX / "stickers/CollectionBackupScreen.kt").read_text()
        self.assertIn("result == StickerDeliveryResult.ERROR) context.getString(R.string.futox_sticker_editor_unconfirmed)", panel)
        self.assertIn("stringResource(R.string.futox_sticker_unsupported)", panel)
        self.assertIn("R.string.futox_backup_counts, review.incoming.packs", backup)

    def test_norwegian_reported_typos(self):
        a = RES / "values-nb/strings-futox-oui07.xml"
        b = RES / "values-nb-rNO/strings-futox-oui07.xml"
        self.assertEqual(a.read_bytes(), b.read_bytes())
        for text in ("Original media:", "Media capacity:", "Original sticker media only.", "Additional original media:"):
            self.assertNotIn(text, a.read_text())

    def test_spanish_native_route_label(self):
        name = "futox_sticker_panel_native_send"
        filename = "strings-futox-oui09.xml"
        def label(directory):
            resources = ET.parse(RES / directory / filename).getroot()
            matches = resources.findall(f"string[@name='{name}']")
            self.assertEqual(len(matches), 1, directory)
            return matches[0].text
        self.assertEqual(label("values"), "Send via Instagram native route")
        for locale in ("es", "es-rAR", "es-rES", "es-rMX", "es-rUS"):
            with self.subTest(locale=locale):
                self.assertEqual(label("values-" + locale), "Enviar por la vía nativa de Instagram")
