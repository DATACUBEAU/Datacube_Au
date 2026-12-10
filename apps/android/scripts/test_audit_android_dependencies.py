import tempfile
import unittest
from pathlib import Path
from audit_android_dependencies import read_inventory, vulnerabilities


class AuditAndroidDependenciesTest(unittest.TestCase):
    def test_reports_only_matching_selected_versions(self):
        old = ("com.google.guava", "guava", "27.0.1-android")
        new = ("com.google.guava", "guava", "33.7.2-android")

        def query(rows):
            self.assertEqual([row["version"] for row in rows], [old[2], new[2]])
            self.assertEqual(rows[0]["package"], {"name": "com.google.guava:guava", "ecosystem": "Maven"})
            return [{"vulns": [{"id": "example-advisory"}]}, {}]

        self.assertEqual(vulnerabilities({old, new}, query), {old: ["example-advisory"]})

    def test_incomplete_advisory_coverage_fails(self):
        module = {("g", "name", "1")}
        for response in ([], [{}, {}], [{"next_page_token": "more"}], [{"error": "outage"}], [{"vulns": None}]):
            with self.subTest(response=response), self.assertRaises(ValueError):
                vulnerabilities(module, lambda queries: response)

    def test_unusable_inventory_fails(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp, "runtime-modules.txt")
            for text in ("", "a::1", "a:2", "a:b: 1"):
                path.write_text(text)
                with self.subTest(text=text), self.assertRaises(ValueError):
                    read_inventory(path)
