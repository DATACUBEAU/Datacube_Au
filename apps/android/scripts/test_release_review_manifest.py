import hashlib
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from release_review_manifest import manifest


class ReleaseReviewManifestTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.source = "a" * 40
        self.version = 2070
        self.dev = self.fixture("development")
        self.oppo = self.fixture("oppo")

    def fixture(self, name):
        report = self.root / name
        report.mkdir()
        apk = report / "fixture.apk"
        with ZipFile(apk, "w") as archive:
            archive.writestr("lib/arm64-v8a/libfixture.so", name)
        (report / "source-commit.txt").write_text(self.source)
        (report / "apk-badging.txt").write_text(
            "package: name='au.datacube.app' versionCode='2070' versionName='1.0.2070'\n")
        (report / "merged-permissions.txt").write_text("uses-permission: name='android.permission.INTERNET'\n")
        (report / "apk-sha256.txt").write_text(hashlib.sha256(apk.read_bytes()).hexdigest() + "  fixture.apk\n")
        return apk, report

    def build(self):
        return manifest(self.source, self.version, *self.dev, *self.oppo)

    def test_shared_version_and_nonpublishing_status(self):
        result = self.build()
        self.assertFalse(result["publishAllowed"])
        self.assertEqual(result["versionCode"], 2070)
        self.assertEqual(result["distribution"]["oppo"], "unsigned_review_only")
        self.assertIn("not_prepared", result["distribution"]["website"])
        self.assertNotEqual(result["reviewArtifacts"]["development"]["sha256"],
                            result["reviewArtifacts"]["oppo"]["sha256"])

    def test_source_mismatch(self):
        (self.oppo[1] / "source-commit.txt").write_text("b" * 40)
        with self.assertRaisesRegex(ValueError, "source"):
            self.build()

    def test_version_mismatch(self):
        self.version = 2071
        with self.assertRaisesRegex(ValueError, "version"):
            self.build()

    def test_checksum_mismatch(self):
        self.oppo[0].write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "checksum"):
            self.build()

    def test_direct_permission_rejected(self):
        (self.oppo[1] / "merged-permissions.txt").write_text("android.permission.REQUEST_INSTALL_PACKAGES")
        with self.assertRaisesRegex(ValueError, "installer"):
            self.build()

    def test_historical_version_floor(self):
        self.version = 2068
        with self.assertRaisesRegex(ValueError, "floor"):
            self.build()


if __name__ == "__main__":
    unittest.main()
