import unittest

from verify_apk_signer import verify_report

SHA1 = "DF81CB825B6FA1C414A74AAFC4199E0C9BB704FC"
SHA256 = "1E2A1F7FB9B83C7FF55D264C795ABB69645DF4250501E7F31D8A712C0BCB5AB9"


def report(prefix, sha1=SHA1, sha256=SHA256):
    return (
        f"{prefix} certificate SHA-1 digest: {sha1}\n"
        f"{prefix} certificate SHA-256 digest: {sha256}\n"
    )


class SignerReportTest(unittest.TestCase):
    def test_legacy_and_scheme_specific_signers(self):
        for prefix in ("Signer #1", "V2 Signer:", "V3 Signer #1:", "V3.1 Signer:"):
            with self.subTest(prefix=prefix):
                self.assertEqual(verify_report(report(prefix), SHA1, SHA256), SHA256)

    def test_same_certificate_repeated_across_schemes(self):
        self.assertEqual(
            verify_report(report("V2 Signer:") + report("V3 Signer:"), SHA1, SHA256),
            SHA256,
        )

    def test_colon_separated_and_lowercase(self):
        colon = ":".join(SHA256[i:i+2] for i in range(0, len(SHA256), 2)).lower()
        self.assertEqual(
            verify_report(report("V2 Signer:", SHA1.lower(), colon), SHA1, SHA256),
            SHA256,
        )

    def test_source_stamp_is_not_a_signer(self):
        stamp = report("Source Stamp Signer", "A" * 40, "B" * 64)
        self.assertEqual(verify_report(report("V2 Signer:") + stamp, SHA1, SHA256), SHA256)
        with self.assertRaises(ValueError):
            verify_report(report("Source Stamp Signer"), SHA1, SHA256)

    def test_wrong_or_additional_signer_rejected(self):
        wrong = report("V2 Signer:", "A" * 40, "B" * 64)
        for value in (wrong, report("Signer #1") + wrong,
                      report("V2 Signer:", sha256="B" * 64)):
            with self.assertRaises(ValueError):
                verify_report(value, SHA1, SHA256)

    def test_missing_or_unknown_report_rejected(self):
        for value in ("", f"V2 Signer: certificate SHA-1 digest: {SHA1}",
                      report("Unexpected signer"), report("Signer #1", sha1="FF")):
            with self.assertRaises(ValueError):
                verify_report(value, SHA1, SHA256)


if __name__ == "__main__":
    unittest.main()
