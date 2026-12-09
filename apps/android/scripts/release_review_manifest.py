"""Bind existing unsigned CI preflights to one source/version. Never publish."""
import argparse
import hashlib
import json
import re
from pathlib import Path
from zipfile import ZipFile

PACKAGE = "au.datacube.app"


def evidence(apk, report, source, version, *, direct):
    if (report / "source-commit.txt").read_text().strip() != source:
        raise ValueError("source mismatch")
    badging = (report / "apk-badging.txt").read_text()
    expected = f"package: name='{PACKAGE}' versionCode='{version}' versionName='1.0.{version}'"
    packages = [line for line in badging.splitlines() if line.startswith("package: ")]
    if len(packages) != 1 or not (packages[0] == expected or packages[0].startswith(expected + " ")):
        raise ValueError("package or version mismatch")
    if any(line.startswith("application-debuggable") for line in badging.splitlines()):
        raise ValueError("debuggable package")
    permissions = (report / "merged-permissions.txt").read_text()
    has_installer = "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'" in permissions.splitlines()
    has_updater = f'"{PACKAGE}.updates"' in (report / "merged-manifest.txt").read_text()
    if has_installer != direct or has_updater != direct:
        raise ValueError("installer permission or updater provider does not match channel")
    if "sdkVersion:'26'" not in badging.splitlines() or "targetSdkVersion:'35'" not in badging.splitlines():
        raise ValueError("unexpected minimum or target SDK")
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    if digest != (report / "apk-sha256.txt").read_text().split()[0]:
        raise ValueError("APK checksum mismatch")
    with ZipFile(apk) as archive:
        abis = {name.split("/")[1] for name in archive.namelist()
                if name.startswith("lib/") and name.endswith(".so") and len(name.split("/")) >= 3}
    if abis != {"arm64-v8a"}:
        raise ValueError("APK ABI mismatch")
    return {"sha256": digest, "bytes": apk.stat().st_size, "abi": "arm64-v8a"}


def manifest(source, version, website_apk, website_report, oppo_apk, oppo_report):
    if not re.fullmatch(r"[0-9a-f]{40}", source) or not 2068 < version <= 2100000000:
        raise ValueError("invalid source or historical version floor")
    return {
        "schema": 2,
        "kind": "unsigned_review_only",
        "publishAllowed": False,
        "sourceCommit": source,
        "versionCode": version,
        "versionName": f"1.0.{version}",
        "packageName": PACKAGE,
        "reviewArtifacts": {
            "website": evidence(website_apk, website_report, source, version, direct=True),
            "oppo": evidence(oppo_apk, oppo_report, source, version, direct=False),
        },
        "distribution": {
            "website": "unsigned_review_only",
            "uptodown": "same_website_review_apk",
            "oppo": "unsigned_review_only",
        },
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", required=True)
    parser.add_argument("--version", type=int, required=True)
    for name in ("website-apk", "website-report", "oppo-apk", "oppo-report", "output"):
        parser.add_argument("--" + name, type=Path, required=True)
    args = parser.parse_args()
    result = manifest(args.source, args.version, args.website_apk, args.website_report,
                      args.oppo_apk, args.oppo_report)
    args.output.write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")


if __name__ == "__main__":
    main()
