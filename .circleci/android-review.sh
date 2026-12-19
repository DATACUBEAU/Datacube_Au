#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)/apps/android"

# Match the GitHub release workflow's history-based versioning.
[[ "$(git rev-parse --is-shallow-repository)" == false ]]
source_commit=$(git rev-parse HEAD)
version=$(git rev-list --count HEAD)
# 2275 is the latest published website version as verified 2026-12-19.
[[ "$version" -gt 2275 && "$version" -le 2100000000 ]]
sdk_tools="${ANDROID_HOME:?}/build-tools/35.0.0"
# CircleCI may collect artifacts from failed jobs. Expose only a verified pair.
mkdir -p app/build
# Never expose a previous run as fresh qualification evidence.
rm -rf -- app/build/distribution-review
output=$(mktemp -d app/build/review-staging.XXXXXXXX)
trap 'rm -rf -- "$output"' EXIT
[[ -z "${ANDROID_PERSONAL_DEBUG_KEYSTORE_PATH:-}" ]]

for edition in oppo website; do
    report="$output/$edition"
    mkdir -p "$report"
    args=(-PdatacubeArm64Only=true "-PdatacubeDistribution=$edition" "-PdatacubeVersionCode=$version" "-PdatacubeVersionName=1.0.$version")
    if [[ "$edition" == website ]]; then
        args+=(-PdatacubeUnsignedWebsiteReview=true)
    else
        args+=(-PdatacubeUnsignedOppoReview=true)
    fi
    # A failed or skipped task must never qualify a previous edition’s output.
    rm -f app/build/outputs/apk/release/app-release-unsigned.apk "app/build/$edition-review/runtime-modules.txt"
    bash gradlew --max-workers=2 -Dorg.gradle.jvmargs=-Xmx1800m -Pkotlin.compiler.execution.strategy=in-process "${args[@]}" :app:assembleRelease :app:writeReleaseRuntimeInventory
    apk="$report/DataCube-AU-$edition-unsigned-review.apk"
    cp app/build/outputs/apk/release/app-release-unsigned.apk "$apk"
    cp "app/build/$edition-review/runtime-modules.txt" "$report/"
    if grep -Eq '^com\.(startapp:inapp-sdk|google\.android\.gms:play-services-ads)' "$report/runtime-modules.txt"; then
        echo "Unexpected advertising SDK in $edition release" >&2
        exit 1
    fi
    "$sdk_tools/aapt" dump badging "$apk" > "$report/apk-badging.txt"
    "$sdk_tools/aapt" dump permissions "$apk" > "$report/merged-permissions.txt"
    "$sdk_tools/aapt" dump xmltree "$apk" AndroidManifest.xml > "$report/merged-manifest.txt"
    "$sdk_tools/zipalign" -c -P 16 4 "$apk"
    python3 ../../.circleci/verify_native_alignment.py "$apk" > "$report/native-elf-alignment.txt"
    if "$sdk_tools/apksigner" verify --verbose "$apk" > "$report/signature.txt" 2>&1; then
        echo "Review build unexpectedly signed" >&2
        exit 1
    fi
    grep -Fxq 'ERROR: Missing META-INF/MANIFEST.MF' "$report/signature.txt"
    printf '%s\n' "$source_commit" > "$report/source-commit.txt"
    (cd "$report" && sha256sum "$(basename "$apk")" > apk-sha256.txt)
done

python3 scripts/release_review_manifest.py --source "$source_commit" --version "$version" \
    --oppo-apk "$output/oppo/DataCube-AU-oppo-unsigned-review.apk" --oppo-report "$output/oppo" \
    --website-apk "$output/website/DataCube-AU-website-unsigned-review.apk" --website-report "$output/website" \
    --output "$output/distribution-review.json"

python3 scripts/audit_android_dependencies.py "$output/oppo/runtime-modules.txt" \
    "$output/website/runtime-modules.txt" | tee "$output/dependency-audit.txt"

mv -T "$output" app/build/distribution-review
