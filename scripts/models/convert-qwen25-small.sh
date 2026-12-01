#!/usr/bin/env bash
# Developer-only experimental conversion. Requires reviewed public Qwen checkpoint
# and a separately prepared, version-recorded Google LiteRT CLI environment.
set -euo pipefail
if [[ $# != 2 ]]; then
  echo "Usage: $0 <reviewed-local-Qwen2.5-0.5B-Instruct-checkpoint-directory> <new-output-directory>" >&2
  exit 2
fi
checkpoint="$(realpath "$1")"
output="$(realpath -m "$2")"
[[ -f "$checkpoint/config.json" ]] || { echo "Missing checkpoint config" >&2; exit 2; }
[[ ! -e "$output" ]] || { echo "Output must not exist" >&2; exit 2; }
python - "$checkpoint/config.json" <<'PY'
import json, sys
with open(sys.argv[1]) as f:
    config = json.load(f)
assert config.get("model_type") == "qwen2", "Unexpected model family"
assert config.get("hidden_size") == 896 and config.get("num_hidden_layers") == 24, "Unexpected checkpoint dimensions"
PY
mkdir -p "$output"
python -m pip freeze > "$output/converter-dependencies-before.txt"
litert convert "$checkpoint" --task text_generation --target cpu --quantize dynamic_wi8_afp32 --prefill-lengths 128,512 --cache-length 4096 --dry-run
litert convert "$checkpoint" --task text_generation --target cpu --quantize dynamic_wi8_afp32 --prefill-lengths 128,512 --cache-length 4096 --output "$output/model"
mapfile -d '' bundles < <(find "$output/model" -type f -name '*.litertlm' -print0)
[[ ${#bundles[@]} -eq 1 ]] || { echo "Expected one LiteRT-LM bundle" >&2; exit 1; }
python -m pip freeze > "$output/converter-dependencies.txt"
(cd "$(dirname "${bundles[0]}")" && sha256sum "$(basename "${bundles[0]}")") > "$output/SHA256SUMS"
wc -c < "${bundles[0]}" > "$output/model-size.txt"
echo "Experimental conversion only. Android 0.18.1 testing and publication review required."
