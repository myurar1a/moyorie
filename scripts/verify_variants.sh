#!/usr/bin/env bash
set -euo pipefail

# Verifies 3D flavor boundary isolation across all 5 valid Debug variants:
#   - Merged AndroidManifest.xml checks
#   - Expected applicationId checks
#   - Runtime classpath dependency checks

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

VARIANTS=(
  "playStandardStore:io.github.myurar1a.moyorie"
  "fossStandardStore:io.github.myurar1a.moyorie.foss"
  "fossStandardDirect:io.github.myurar1a.moyorie.foss.direct"
  "playPrivilegedDirect:io.github.myurar1a.moyorie.privileged"
  "fossPrivilegedDirect:io.github.myurar1a.moyorie.foss.privileged"
)

FAILED=0

check_absent() {
  local file="$1"
  local pattern="$2"
  local label="$3"
  if grep -Eq "$pattern" "$file"; then
    echo "FAIL [$label]: forbidden pattern '$pattern' found in $file"
    grep -En "$pattern" "$file" | head -n 10
    FAILED=1
  else
    echo "OK   [$label]: absent '$pattern'"
  fi
}

check_present() {
  local file="$1"
  local pattern="$2"
  local label="$3"
  if ! grep -Fq "$pattern" "$file"; then
    echo "FAIL [$label]: expected '$pattern' missing in $file"
    FAILED=1
  else
    echo "OK   [$label]: present '$pattern'"
  fi
}

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

for entry in "${VARIANTS[@]}"; do
  variant="${entry%%:*}"
  expected_app_id="${entry##*:}"
  cap_variant="$(tr '[:lower:]' '[:upper:]' <<< "${variant:0:1}")${variant:1}"
  manifest_path="app/build/intermediates/merged_manifests/${variant}Debug/process${cap_variant}DebugManifest/AndroidManifest.xml"
  if [[ ! -f "$manifest_path" ]]; then
    manifest_path="$(find "app/build/intermediates/merged_manifests/${variant}Debug" -name AndroidManifest.xml 2>/dev/null | head -n 1 || true)"
  fi

  echo "=== Checking variant: ${variant}Debug ==="
  if [[ -z "$manifest_path" || ! -f "$manifest_path" ]]; then
    echo "FAIL [${variant}]: merged AndroidManifest.xml not found"
    FAILED=1
    continue
  fi

  check_present "$manifest_path" "package=\"${expected_app_id}\"" "${variant}/manifest/appId"
  check_absent "$manifest_path" "QUERY_ALL_PACKAGES" "${variant}/manifest/QUERY_ALL_PACKAGES"

  if [[ "$variant" == foss* ]]; then
    check_absent "$manifest_path" "com\.google\.android\.geo\.API_KEY|com\.google\.android\.gms" "${variant}/manifest/no-gms"
  fi
  if [[ "$variant" == *Standard* ]]; then
    check_absent "$manifest_path" "RECEIVE_BOOT_COMPLETED|BootCompletedReceiver|rikka\.shizuku|libsu" "${variant}/manifest/no-privileged"
  fi
  if [[ "$variant" == *Store* ]]; then
    check_absent "$manifest_path" "REQUEST_INSTALL_PACKAGES" "${variant}/manifest/no-updater"
  fi

  deps_file="${TMP_DIR}/${variant}_deps.txt"
  ./gradlew -q :app:dependencies --configuration "${variant}DebugRuntimeClasspath" > "$deps_file"

  if [[ "$variant" == foss* ]]; then
    check_absent "$deps_file" "com\.google\.android\.gms|play-services-location|play-services-maps|impl:location-play|impl:map-play" "${variant}/deps/no-gms"
  fi
  if [[ "$variant" == *Standard* ]]; then
    check_absent "$deps_file" "com\.github\.topjohnwu\.libsu|dev\.rikka\.shizuku|impl:privilege-privileged" "${variant}/deps/no-privileged"
  fi
  if [[ "$variant" == *Store* ]]; then
    check_absent "$deps_file" "impl:updater-github" "${variant}/deps/no-updater"
  fi
done

if [[ "$FAILED" -ne 0 ]]; then
  echo "Variant isolation verification FAILED."
  exit 1
fi

echo "All 5 valid variants passed manifest and dependency isolation checks."
