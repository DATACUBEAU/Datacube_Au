#!/usr/bin/env bash
# Collect screenshots of production Compose screens rendered with a sample document on the CI emulator.
set -euo pipefail
output=app/build/diagnostics/marketplace
mkdir -p "$output"
for screen in home documents workspace; do
    source="$RUNNER_TEMP/datacube-listing-$screen.png"
    image="$output/$screen.jpg"
    adb pull "/data/local/tmp/datacube-listing-$screen.png" "$source"
    test "$(identify -format '%wx%h' "$source")" = "1080x1920"
    convert "$source" -strip -quality 92 "$image"
    test "$(identify -format '%m:%wx%h' "$image")" = "JPEG:1080x1920"
    test "$(stat -c%s "$image")" -lt 1000000
done
git rev-parse HEAD > "$output/source-commit.txt"
(
    cd "$output"
    sha256sum home.jpg documents.jpg workspace.jpg > SHA256SUMS
    test "$(cut -d ' ' -f 1 SHA256SUMS | sort -u | wc -l)" -eq 3
)
