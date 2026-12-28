"""Read-only release checks. A pass says nothing about network fill or store approval."""
import argparse
import json
from pathlib import Path
import re
import zipfile

# Public identifiers pinned to the two publisher dashboards. The Start.io account
# that sells inventory is different from the application ID passed to its SDK.
START_SELLER = "124375533"
START_APP = "211445413"
GOOGLE = "pub-7327532205557721"
PREFIX = "ca-app-" + GOOGLE
UNITS = {
    "NATIVE_APP_ID": PREFIX + "~8270420292",
    "NATIVE_UNIT": PREFIX + "/1256263264",
    "WELCOME_AD_UNIT": PREFIX + "/6261457178",
    "REWARDED_UNIT": PREFIX + "/3968213205",
}
PACKAGE = "au.datacube.app"
SITE = "https://datacube.fabianodev.xyz"


def check_public(root, fingerprint):
    rows = set()
    for line in (root / "app-ads.txt").read_text(encoding="utf-8-sig").splitlines():
        fields = [item.strip() for item in line.partition("#")[0].split(",")]
        if len(fields) in (3, 4):
            rows.add((fields[0].lower(), fields[1], fields[2].upper(),
                      fields[3].lower() if len(fields) == 4 else ""))
    for domain, seller, cert in (("start.io", START_SELLER, ""),
                                 ("google.com", GOOGLE, "f08c47fec0942fa0")):
        if (domain, seller, "DIRECT", cert) not in rows:
            raise ValueError(f"Missing registered DIRECT seller for {domain}")
    links = json.loads((root / ".well-known/assetlinks.json").read_text(encoding="utf-8"))
    digest = fingerprint.replace(":", "").upper()
    if not re.fullmatch("[A-F0-9]{64}", digest):
        raise ValueError("Invalid expected certificate fingerprint")
    for link in links:
        target = link.get("target", {})
        if (target.get("namespace") == "android_app" and target.get("package_name") == PACKAGE
                and "delegate_permission/common.handle_all_urls" in link.get("relation", [])
                and any(value.replace(":", "").upper() == digest
                        for value in target.get("sha256_cert_fingerprints", []))):
            return
    raise ValueError("Website association does not match the release package and certificate")


def check_edition(edition, inventory, apk, manifest):
    # Gradle resolves project, local and CI overrides before emitting this inventory.
    config = json.loads(inventory.read_text(encoding="utf-8"))
    expected = dict(UNITS) if edition == "oppo" else {
        key: START_APP if key == "NATIVE_APP_ID" else "" for key in UNITS
    }
    expected["DISTRIBUTION_CHANNEL"] = edition
    for name, value in expected.items():
        if config.get(name) != value:
            raise ValueError(f"{edition}: unexpected or missing {name}")
    xml = manifest.read_text(encoding="utf-8")
    google_meta = "com.google.android.gms.ads.APPLICATION_ID"
    if edition == "oppo":
        if google_meta not in xml or UNITS["NATIVE_APP_ID"] not in xml:
            raise ValueError("oppo: missing AdMob application metadata")
    elif google_meta in xml or "com.startapp.sdk.adsbase.StartAppInitProvider" in xml:
        raise ValueError("website: unexpected provider initialization")
    # Also require the public IDs in compiled code, independently of the Gradle configuration.
    needed = set(UNITS.values()) if edition == "oppo" else {START_APP}
    needed.update((SITE, edition))
    # All expected strings are short ASCII. DEX encodes the length in one byte,
    # then the string and a NUL terminator. Only inspect compiled DEX entries.
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            if re.fullmatch(r"classes[0-9]*\.dex", name):
                data = archive.read(name)
                needed = {value for value in needed
                          if bytes([len(value)]) + value.encode() + b"\0" not in data}
                if not needed:
                    return
    raise ValueError(f"{edition}: missing advertising identifiers in compiled APK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--public", type=Path, required=True)
    parser.add_argument("--sha256", required=True)
    parser.add_argument("--edition", choices=("oppo", "website"))
    parser.add_argument("--config", type=Path)
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--manifest", type=Path)
    args = parser.parse_args()
    check_public(args.public, args.sha256)
    if args.edition:
        if not (args.config and args.apk and args.manifest):
            parser.error("edition verification needs --config, --apk and --manifest")
        check_edition(args.edition, args.config, args.apk, args.manifest)
    print("Ad configuration checks passed:", args.edition or "public records")
