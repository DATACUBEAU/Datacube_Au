"""No SDK, publisher requests, real APKs or credentials required."""
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from verify_ad_channels import check_edition, check_public, SITE, START_APP, UNITS


class AdChannelsTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.ads = self.root / "app-ads.txt"
        self.ads.write_text("start.io, 124375533, DIRECT\n"
                            "google.com, pub-7327532205557721, DIRECT, f08c47fec0942fa0\n")
        self.links = self.root / ".well-known/assetlinks.json"
        self.links.parent.mkdir()
        self.links.write_text(json.dumps([{
            "relation": ["delegate_permission/common.handle_all_urls"],
            "target": {"namespace": "android_app", "package_name": "au.datacube.app",
                       "sha256_cert_fingerprints": [":".join(["ab"] * 32)]}
        }]))
        self.config = self.root / "ad-config.json"
        self.manifest = self.root / "manifest.txt"
        self.apk = self.root / "fixture.zip"

    def test_public(self):
        check_public(self.root, "AB" * 32)
        with self.assertRaisesRegex(ValueError, "certificate"):
            check_public(self.root, "CD" * 32)
        self.links.write_text(self.links.read_text().replace("au.datacube.app", "au.other"))
        with self.assertRaisesRegex(ValueError, "package"):
            check_public(self.root, "AB" * 32)

    def test_both_direct_sellers_required(self):
        original = self.ads.read_text()
        for bad in (original.replace("124375533", START_APP),
                    original.replace("DIRECT", "RESELLER"), original.splitlines()[0]):
            self.ads.write_text(bad)
            with self.assertRaisesRegex(ValueError, "DIRECT"):
                check_public(self.root, "AB" * 32)

    def fixture(self, edition):
        fields = dict(UNITS) if edition == "oppo" else dict.fromkeys(UNITS, "")
        if edition == "website":
            fields["NATIVE_APP_ID"] = START_APP
        fields["DISTRIBUTION_CHANNEL"] = edition
        self.config.write_text(json.dumps(fields))
        self.manifest.write_text("com.google.android.gms.ads.APPLICATION_ID " + UNITS["NATIVE_APP_ID"]
                                 if edition == "oppo" else "com.startapp.sdk.MIXED_AUDIENCE")
        with ZipFile(self.apk, "w") as apk:
            apk.writestr("classes.dex", bytes([len(SITE)]) + SITE.encode() + b"\0")
            apk.writestr("classes2.dex", b"".join(bytes([len(v)]) + v.encode() + b"\0"
                                                  for v in fields.values()))
        return edition, self.config, self.apk, self.manifest

    def test_both_editions(self):
        for edition in ("website", "oppo"):
            check_edition(*self.fixture(edition))

    def test_wrong_unit_or_edition(self):
        args = self.fixture("oppo")
        for field in (*UNITS, "DISTRIBUTION_CHANNEL"):
            config = dict(UNITS, DISTRIBUTION_CHANNEL="oppo")
            config[field] = ""
            self.config.write_text(json.dumps(config))
            with self.assertRaisesRegex(ValueError, field):
                check_edition(*args)

    def test_mixed_or_missing_provider_metadata(self):
        for edition in ("website", "oppo"):
            args = self.fixture(edition)
            self.manifest.write_text("com.google.android.gms.ads.APPLICATION_ID")
            with self.assertRaises(ValueError):
                check_edition(*args)

    def test_missing_compiled_ids(self):
        args = self.fixture("website")
        with ZipFile(self.apk, "w") as apk:
            apk.writestr("classes.dex", b"no SDK")
            apk.writestr("assets/fake", START_APP)
        with self.assertRaisesRegex(ValueError, "compiled APK"):
            check_edition(*args)


if __name__ == "__main__":
    unittest.main()
