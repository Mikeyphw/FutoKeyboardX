import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "sync"))
from collection_physical import properties

VALID = ("ro.kernel.qemu=0\nro.build.version.sdk=36\n"
         "ro.product.cpu.abi=arm64-v8a\nro.build.fingerprint=lab/fingerprint\n"
         "ro.product.model=Lab device\n")


class PhysicalEvidenceTests(unittest.TestCase):
    def test_physical_api35_and_36_identity(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "device.properties"
            for api in ("35", "36"):
                path.write_text(VALID.replace("sdk=36", "sdk=" + api))
                self.assertEqual(properties(path)["ro.build.version.sdk"], api)

    def test_emulator_or_wrong_abi_or_missing_identity_refused(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "device.properties"
            for value in (VALID.replace("qemu=0", "qemu=1"),
                          VALID.replace("arm64-v8a", "x86_64"),
                          VALID.replace("sdk=36", "sdk=34"),
                          VALID.replace("Lab device", ""),
                          VALID + "ro.kernel.qemu=0\n"):
                path.write_text(value)
                with self.assertRaises(ValueError):
                    properties(path)


if __name__ == "__main__":
    unittest.main()
