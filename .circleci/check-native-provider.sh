#!/usr/bin/env bash
set -euo pipefail
case "$1" in
    website) required='com.startapp:inapp-sdk:'; excluded='com.google.android.gms:play-services-ads' ;;
    oppo) required='com.google.android.gms:play-services-ads:'; excluded='com.startapp:inapp-sdk:' ;;
    *) exit 2 ;;
esac
test -s "$2"
grep -Fq "$required" "$2"
if grep -Fq "$excluded" "$2"; then
    echo "Unexpected advertising provider for $1" >&2
    exit 1
fi
