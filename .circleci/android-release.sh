#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)/apps/android"

: "${ANDROID_RELEASE_KEYSTORE_PATH:?Signing keystore was not restored}"
: "${ANDROID_RELEASE_KEY_ALIAS:?Missing release key alias}"
: "${ANDROID_RELEASE_STORE_PASSWORD:?Missing release store password}"
: "${ANDROID_RELEASE_KEY_PASSWORD:?Missing release key password}"
case "${1:-}" in
    true) editions=(website) ;;
    false)
        : "${GITHUB_RELEASE_TOKEN:?Set GITHUB_RELEASE_TOKEN in CircleCI}"
        editions=(website oppo)
        ;;
    *) echo "Expected explicit website_only boolean" >&2; exit 2 ;;
esac

source_commit=$(git rev-parse HEAD)
version=$(git rev-list --count HEAD)
if [[ "$version" -lt 4 || "$version" -gt 2100000000 ]]; then
    echo "Invalid Android versionCode: $version" >&2
    exit 1
fi
version_name="1.0.$version"
expected_sha1="54EE8CE44E566180A52E6628F071D2F426DCF0E1"
expected_sha256="63093969BB7853080E8B9A203231DBAE87D02103847A1D1E869CA71F7189CBC2"
sdk_tools="$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
apksigner="$sdk_tools/apksigner"
aapt="$sdk_tools/aapt"

printf 'sdk.dir=%s\nSUPABASE_URL=https://dhmukdeljiwvvwjdcxgn.supabase.co\nSUPABASE_ANON_KEY=sb_publishable_6N4nuBJIaXzOVYYUXSzomA_R8TB1vc_\nAUTH_WEBSITE_URL=https://datacube.fabianodev.xyz\n' "$ANDROID_HOME" > local.properties

mkdir -p app/build
staging=$(mktemp -d app/build/release-staging.XXXXXXXX)
trap 'rm -rf -- "$staging"' EXIT

for edition in "${editions[@]}"; do
    report="$staging/$edition"
    mkdir -p "$report"
    args=(-PdatacubeArm64Only=true "-PdatacubeDistribution=$edition" "-PdatacubeVersionCode=$version" "-PdatacubeVersionName=$version_name")
    bash gradlew --no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx1800m \
        -Pkotlin.compiler.execution.strategy=in-process "${args[@]}" :app:assembleRelease :app:writeReleaseRuntimeInventory

    apk="app/build/outputs/apk/release/app-release.apk"
    test -s "$apk"
    cp "$apk" "$report/DataCube-AU-$edition-arm64.apk"
    "$apksigner" verify --verbose --print-certs "$apk" > "$report/signature.txt" 2>&1
    observed_sha256=$(python3 scripts/verify_apk_signer.py \
        --expected-sha1 "$expected_sha1" --expected-sha256 "$expected_sha256" < "$report/signature.txt")
    test "$observed_sha256" = "$expected_sha256"
    "$sdk_tools/zipalign" -c -P 16 4 "$apk"

    python3 ../../.circleci/verify_native_alignment.py "$apk" > "$report/native-elf-alignment.txt"
    "$aapt" dump permissions "$apk" > "$report/merged-permissions.txt"
    "$aapt" dump xmltree "$apk" AndroidManifest.xml > "$report/merged-manifest.txt"
    if [[ "$edition" == website ]]; then
        grep -Fq 'android.permission.REQUEST_INSTALL_PACKAGES' "$report/merged-permissions.txt"
        grep -Fq 'au.datacube.app.updates' "$report/merged-manifest.txt"
    elif grep -Fq 'android.permission.REQUEST_INSTALL_PACKAGES' "$report/merged-permissions.txt" || grep -Fq 'au.datacube.app.updates' "$report/merged-manifest.txt"; then
        echo 'Store build must not contain the direct updater' >&2
        exit 1
    fi
    "$aapt" dump badging "$apk" > "$report/apk-badging.txt"
    grep -q "^package: name='au.datacube.app' versionCode='$version' versionName='$version_name' " "$report/apk-badging.txt"
    if grep -q '^application-debuggable' "$report/apk-badging.txt"; then
        echo "Refusing to publish a debuggable APK" >&2
        exit 1
    fi
    mapfile -t abis < <(unzip -Z1 "$apk" | awk -F/ '$1 == "lib" && NF >= 3 {print $2}' | sort -u)
    if [[ "${#abis[@]}" -ne 1 || "${abis[0]}" != "arm64-v8a" ]]; then
        echo "Expected ARM64-only APK; found: ${abis[*]:-none}" >&2
        exit 1
    fi
    python3 scripts/verify_ad_channels.py --public ../../public --sha256 "$observed_sha256" \
        --edition "$edition" --config "app/build/$edition-review/ad-config.json" \
        --apk "$apk" --manifest "$report/merged-manifest.txt" | tee "$report/ad-configuration.txt"
    cp "app/build/$edition-review/runtime-modules.txt" "$report/runtime-modules.txt"
    bash ../../.circleci/check-native-provider.sh "$edition" "$report/runtime-modules.txt"
    (cd "$report" && sha256sum "DataCube-AU-$edition-arm64.apk" > apk-sha256.txt)
    printf '%s\n' "$source_commit" > "$report/source-commit.txt"
done

if [[ "$1" == true ]]; then
    python3 scripts/audit_android_dependencies.py "$staging/website/runtime-modules.txt" | tee "$staging/dependency-audit.txt"
    test ! -e app/build/distribution-release
    mv "$staging" app/build/distribution-release
    echo "Verified website APK $version_name at $source_commit. No publication."
    exit 0
fi

python3 scripts/audit_android_dependencies.py "$staging/oppo/runtime-modules.txt" "$staging/website/runtime-modules.txt" | tee "$staging/dependency-audit.txt"

website_apk="$staging/website/DataCube-AU-website-arm64.apk"
oppo_apk="$staging/oppo/DataCube-AU-oppo-arm64.apk"
website_sha=$(sha256sum "$website_apk" | cut -d ' ' -f 1)
website_bytes=$(stat -c%s "$website_apk")
release_tag="android-test-${source_commit:0:12}"
website_url="https://github.com/DATACUBEAU/Datacube_Au/releases/download/$release_tag/DataCube-AU-Android-arm64.apk"
website_release_asset="$staging/DataCube-AU-Android-arm64.apk"
cp "$website_apk" "$website_release_asset"
python3 - "$staging/datacube-update.json" "$version" "$version_name" "$website_url" "$website_bytes" "$website_sha" "$source_commit" <<'PY'
import json, sys
path, code, name, url, size, digest, sha = sys.argv[1:]
manifest = {
    "schema": 1,
    "versionCode": int(code),
    "versionName": name,
    "apkUrl": url,
    "sizeBytes": int(size),
    "sha256": digest,
    "releaseSha": sha,
    "notes": "Signed ARM64 website build."
}
with open(path, "w", encoding="utf-8") as out:
    json.dump(manifest, out, separators=(",", ":"))
PY

if ! command -v gh >/dev/null 2>&1; then
    sudo apt-get update
    sudo apt-get install -y gh
fi
export GH_TOKEN="$GITHUB_RELEASE_TOKEN"
repo="DATACUBEAU/Datacube_Au"

# Fail early with the real GitHub API error instead of treating every lookup
# failure (including 403/401) as "release does not exist".
if ! gh auth status --hostname github.com; then
    echo "GitHub CLI authentication failed. Check CircleCI variable GITHUB_RELEASE_TOKEN." >&2
    exit 1
fi

release_lookup_output="$staging/release-lookup.txt"
if gh release view "$release_tag" --repo "$repo" >"$release_lookup_output" 2>&1; then
    echo "Release $release_tag already exists; uploading/updating assets."
    gh release upload "$release_tag" "$website_release_asset" "$oppo_apk" "$staging/datacube-update.json" \
        --clobber --repo "$repo"
else
    lookup_status=$?
    cat "$release_lookup_output" >&2
    if grep -Eqi 'HTTP 404|Not Found \(404\)|release not found' "$release_lookup_output"; then
        echo "Release $release_tag does not exist; creating it."
        gh release create "$release_tag" "$website_release_asset" "$oppo_apk" "$staging/datacube-update.json" \
            --repo "$repo" --target "$source_commit" \
            --title "DataCube AU Android ARM64 ($version_name)" --prerelease \
            --notes "Signed ARM64 APKs for website and OPPO distribution. Package: au.datacube.app."
    else
        echo "Unable to inspect release $release_tag (gh exit $lookup_status)." >&2
        echo "This is not treated as a missing release. Verify GITHUB_RELEASE_TOKEN has repository Contents: read and write permission for $repo." >&2
        exit "$lookup_status"
    fi
fi

mv "$staging" app/build/distribution-release
echo "Published $release_tag with both signed APKs and the website updater manifest."
