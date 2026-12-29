#!/usr/bin/env bash
set -euo pipefail

# Verifies 3D flavor boundary isolation across all 5 valid variants:
#   - Merged AndroidManifest.xml: applicationId, permission allowlist,
#     forbidden permissions/components per flavor
#   - Runtime classpath dependency isolation (forbidden + positive checks)
#   - Built APK (Debug required; Release/AAB checked when present) DEX
#     string isolation. Forbidden patterns are permission names, intent
#     action strings, and dependency package paths. Bare enum identifiers
#     such as StartTrigger.BOOT_COMPLETED or PrivilegeBackend.SHIZUKU_ONLY
#     in common code are not capabilities and are allowed (docs/05).
#   - Artifact freshness: an APK older than the sources it was built from
#     fails instead of passing on stale outputs. Set
#     MOYORIE_VERIFY_SKIP_FRESHNESS=1 to bypass (e.g. inspecting old builds).

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

VARIANTS=(
  "playStandardStore:io.github.myurar1a.moyorie"
  "fossStandardStore:io.github.myurar1a.moyorie.foss"
  "fossStandardDirect:io.github.myurar1a.moyorie.foss.direct"
  "playPrivilegedDirect:io.github.myurar1a.moyorie.privileged"
  "fossPrivilegedDirect:io.github.myurar1a.moyorie.foss.privileged"
)

# Every uses-permission any variant may declare. Anything else fails so a
# new library permission is reviewed explicitly instead of shipping silently.
ALLOWED_PERMISSIONS=(
  "android.permission.INTERNET"
  "android.permission.FOREGROUND_SERVICE"
  "android.permission.FOREGROUND_SERVICE_LOCATION"
  "android.permission.ACCESS_COARSE_LOCATION"
  "android.permission.ACCESS_FINE_LOCATION"
  "android.permission.ACCESS_BACKGROUND_LOCATION"
  "android.permission.POST_NOTIFICATIONS"
  "android.permission.SYSTEM_ALERT_WINDOW"
  "android.permission.PACKAGE_USAGE_STATS"
  "android.permission.ACCESS_NETWORK_STATE"
  "android.permission.ACCESS_WIFI_STATE"
  "android.permission.RECEIVE_BOOT_COMPLETED"
  "android.permission.REQUEST_INSTALL_PACKAGES"
)

FAILED=0

fail() {
  echo "FAIL [$1]: $2"
  FAILED=1
}

check_absent() {
  local file="$1"
  local pattern="$2"
  local label="$3"
  if grep -Eq "$pattern" "$file"; then
    fail "$label" "forbidden pattern '$pattern' found in $file"
    grep -En "$pattern" "$file" | head -n 10 || true
  else
    echo "OK   [$label]: absent '$pattern'"
  fi
}

check_present() {
  local file="$1"
  local pattern="$2"
  local label="$3"
  if ! grep -Fq "$pattern" "$file"; then
    fail "$label" "expected '$pattern' missing in $file"
  else
    echo "OK   [$label]: present '$pattern'"
  fi
}

# Extracts DEX payloads from an APK/AAB into a temp file for string checks.
extract_dex() {
  local artifact="$1"
  local out="$2"
  : > "$out"
  local entries
  entries="$(unzip -Z1 "$artifact" 2>/dev/null | grep -E '(^|/)classes[0-9]*\.dex$' || true)"
  if [[ -z "$entries" ]]; then
    return 1
  fi
  local entry
  while IFS= read -r entry; do
    unzip -p "$artifact" "$entry" >> "$out"
  done <<< "$entries"
  [[ -s "$out" ]]
}

check_dex_absent() {
  local dex_file="$1"
  local pattern="$2"
  local label="$3"
  if grep -aqF "$pattern" "$dex_file"; then
    fail "$label" "forbidden DEX string '$pattern'"
  else
    echo "OK   [$label]: DEX absent '$pattern'"
  fi
}

check_dex_present() {
  local dex_file="$1"
  local pattern="$2"
  local label="$3"
  if ! grep -aqF "$pattern" "$dex_file"; then
    fail "$label" "expected DEX string '$pattern' missing"
  else
    echo "OK   [$label]: DEX present '$pattern'"
  fi
}

check_artifact_dex() {
  local artifact="$1"
  local variant="$2"
  local label="$3"
  local positive="${4:-0}"
  local dex_file="${TMP_DIR}/${variant}_${label}.dex"
  if ! extract_dex "$artifact" "$dex_file"; then
    fail "${variant}/${label}" "no DEX found in $artifact"
    return
  fi
  check_dex_absent "$dex_file" "QUERY_ALL_PACKAGES" "${variant}/${label}/dex"
  if [[ "$variant" == foss* ]]; then
    check_dex_absent "$dex_file" "com/google/android/gms" "${variant}/${label}/dex/no-gms"
    check_dex_absent "$dex_file" "com.google.android.geo.API_KEY" "${variant}/${label}/dex/no-gms"
  fi
  if [[ "$variant" == *Standard* ]]; then
    check_dex_absent "$dex_file" "com/github/topjohnwu/libsu" "${variant}/${label}/dex/no-privileged"
    check_dex_absent "$dex_file" "rikka/shizuku" "${variant}/${label}/dex/no-privileged"
    check_dex_absent "$dex_file" "RECEIVE_BOOT_COMPLETED" "${variant}/${label}/dex/no-privileged"
    check_dex_absent "$dex_file" "android.intent.action.BOOT_COMPLETED" "${variant}/${label}/dex/no-privileged"
    check_dex_absent "$dex_file" "BootCompletedReceiver" "${variant}/${label}/dex/no-privileged"
  fi
  if [[ "$variant" == *Store* ]]; then
    check_dex_absent "$dex_file" "REQUEST_INSTALL_PACKAGES" "${variant}/${label}/dex/no-updater"
  fi
  if [[ "$positive" == "1" ]]; then
    if [[ "$variant" == play* ]]; then
      check_dex_present "$dex_file" "com/google/android/gms" "${variant}/${label}/dex/gms"
    else
      check_dex_present "$dex_file" "org/maplibre" "${variant}/${label}/dex/maplibre"
    fi
    if [[ "$variant" == *Privileged* ]]; then
      check_dex_present "$dex_file" "PrivilegedExecutorStub" "${variant}/${label}/dex/privileged-impl"
    fi
    if [[ "$variant" == *Direct* ]]; then
      check_dex_present "$dex_file" "GithubAppUpdaterStub" "${variant}/${label}/dex/updater-impl"
    fi
  fi
}

check_freshness() {
  local artifact="$1"
  local label="$2"
  if [[ "${MOYORIE_VERIFY_SKIP_FRESHNESS:-0}" == "1" ]]; then
    echo "SKIP [${label}]: freshness check disabled"
    return
  fi
  local newer
  newer="$(find app core impl feature gradle \
      \( -path '*/build/*' -o -path '*/build' \) -prune -o \
      -type f \( -name '*.kt' -o -name '*.xml' -o -name '*.kts' -o -name '*.toml' \) \
      -newer "$artifact" -print 2>/dev/null | head -n 5)"
  if [[ -n "$newer" ]]; then
    fail "$label" "artifact $artifact is older than sources (stale build?):"
    echo "$newer"
  else
    echo "OK   [${label}]: artifact is fresh"
  fi
}

check_permission_allowlist() {
  local manifest_path="$1"
  local variant="$2"
  local expected_app_id="$3"
  local declared
  declared="$(grep -oE '<uses-permission[^>]*android:name="[^"]+"' "$manifest_path" \
    | sed -E 's/.*android:name="([^"]+)".*/\1/' | sort -u || true)"
  local perm allowed
  while IFS= read -r perm; do
    [[ -z "$perm" ]] && continue
    if [[ "$perm" == "${expected_app_id}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" ]]; then
      echo "OK   [${variant}/manifest/allowlist]: $perm"
      continue
    fi
    allowed=0
    local candidate
    for candidate in "${ALLOWED_PERMISSIONS[@]}"; do
      if [[ "$perm" == "$candidate" ]]; then
        allowed=1
        break
      fi
    done
    if [[ "$allowed" == "1" ]]; then
      echo "OK   [${variant}/manifest/allowlist]: $perm"
    else
      fail "${variant}/manifest/allowlist" "permission '$perm' is not allowlisted"
    fi
  done <<< "$declared"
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
    fail "$variant" "merged AndroidManifest.xml not found (build the variant first)"
    continue
  fi

  check_present "$manifest_path" "package=\"${expected_app_id}\"" "${variant}/manifest/appId"
  check_absent "$manifest_path" "QUERY_ALL_PACKAGES" "${variant}/manifest/QUERY_ALL_PACKAGES"
  check_permission_allowlist "$manifest_path" "$variant" "$expected_app_id"

  if [[ "$variant" == foss* ]]; then
    check_absent "$manifest_path" "com\.google\.android\.geo\.API_KEY|com\.google\.android\.gms" "${variant}/manifest/no-gms"
  else
    check_present "$manifest_path" "com.google.android.geo.API_KEY" "${variant}/manifest/maps-key-meta"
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
    check_present "$deps_file" "org.maplibre" "${variant}/deps/maplibre"
  else
    check_present "$deps_file" "play-services-location" "${variant}/deps/gms-location"
    check_present "$deps_file" "impl:location-play" "${variant}/deps/location-play"
  fi
  if [[ "$variant" == *Standard* ]]; then
    check_absent "$deps_file" "com\.github\.topjohnwu\.libsu|dev\.rikka\.shizuku|impl:privilege-privileged" "${variant}/deps/no-privileged"
  else
    check_present "$deps_file" "impl:privilege-privileged" "${variant}/deps/privileged-impl"
  fi
  if [[ "$variant" == *Store* ]]; then
    check_absent "$deps_file" "impl:updater-github" "${variant}/deps/no-updater"
  else
    check_present "$deps_file" "impl:updater-github" "${variant}/deps/updater-impl"
  fi

  debug_apk="$(find "app/build/outputs/apk/${variant}/debug" -name '*.apk' 2>/dev/null | head -n 1 || true)"
  if [[ -z "$debug_apk" || ! -f "$debug_apk" ]]; then
    fail "$variant" "Debug APK not found (build the variant first)"
  else
    check_freshness "$debug_apk" "${variant}/debug-apk"
    check_artifact_dex "$debug_apk" "$variant" "debug-apk" 1
  fi

  release_apk="$(find "app/build/outputs/apk/${variant}/release" -name '*.apk' 2>/dev/null | head -n 1 || true)"
  if [[ -n "$release_apk" && -f "$release_apk" ]]; then
    check_freshness "$release_apk" "${variant}/release-apk"
    check_artifact_dex "$release_apk" "$variant" "release-apk" 0
  fi

  release_aab="$(find "app/build/outputs/bundle/${variant}Release" -name '*.aab' 2>/dev/null | head -n 1 || true)"
  if [[ -n "$release_aab" && -f "$release_aab" ]]; then
    check_freshness "$release_aab" "${variant}/release-aab"
    check_artifact_dex "$release_aab" "$variant" "release-aab" 0
  fi
done

if [[ "$FAILED" -ne 0 ]]; then
  echo "Variant isolation verification FAILED."
  exit 1
fi

echo "All 5 valid variants passed manifest, dependency, and DEX isolation checks."
