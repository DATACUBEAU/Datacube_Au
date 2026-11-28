"""Validate the already verified APK's signer certificate report, not its source stamp."""
import argparse
import re
import sys

SIGNER = re.compile(
    r"^\s*(?:Signer #\d+|V[1-4](?:\.\d+)? Signer(?: #\d+)?):?\s+"
    r"certificate (SHA-1|SHA-256) digest:\s*([0-9a-fA-F:]+)\s*$",
    re.IGNORECASE,
)
DIGEST = re.compile(r"certificate (?:SHA-1|SHA-256) digest:", re.IGNORECASE)


def normalize(value, length):
    value = value.replace(":", "").upper()
    if not re.fullmatch(r"[0-9A-F]{" + str(length) + r"}", value):
        raise ValueError("Invalid certificate digest format")
    return value


def verify_report(report, expected_sha1, expected_sha256):
    expected = {
        "SHA-1": normalize(expected_sha1, 40),
        "SHA-256": normalize(expected_sha256, 64),
    }
    observed = {key: set() for key in expected}
    for line in report.splitlines():
        if line.strip().lower().startswith("source stamp"):
            continue
        match = SIGNER.fullmatch(line)
        if match:
            algorithm, digest = match.groups()
            algorithm = algorithm.upper()
            observed[algorithm].add(normalize(digest, len(expected[algorithm])))
        elif DIGEST.search(line):
            raise ValueError("Unrecognized APK signer certificate report")
    for algorithm, digest in expected.items():
        if observed[algorithm] != {digest}:
            raise ValueError(f"Missing or mismatched original APK signer {algorithm}")
    return expected["SHA-256"]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--expected-sha1", required=True)
    parser.add_argument("--expected-sha256", required=True)
    args = parser.parse_args()
    try:
        print(verify_report(sys.stdin.read(), args.expected_sha1, args.expected_sha256))
    except ValueError as exc:
        print(f"APK certificate verification failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
