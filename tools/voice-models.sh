#!/usr/bin/env bash
# Vosk small packs, Apache 2.0. Only extract archives matching the pinned release.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=app/src/main/assets/kepler
cache=${VOICE_MODEL_CACHE:-"$PWD/.gradle/voice"}
mkdir -p "$cache" "$dest"
fetch() {
    local file="$cache/$1.zip"
    if [[ ! -e "$file" ]]; then
        curl --fail --location --silent --show-error --max-time 300 "https://alphacephei.com/vosk/models/$1.zip" -o "$file"
    fi
    echo "$2  $file" | sha256sum --check
    unzip -qo "$file" -d "$dest"
}
fetch vosk-model-small-en-us-0.15 30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498
fetch vosk-model-small-de-0.15 b7e53c90b1f0a38456f4cd62b366ecd58803cd97cd42b06438e2c131713d5e43
