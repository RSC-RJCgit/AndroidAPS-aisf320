#!/bin/bash
# Builds the iOS apps on this Mac and uploads them to TestFlight, without GitHub (2026-12-03, per explicit request).
#
# The same steps as .github/workflows/ios-testflight.yml, without the runner set-up: the release link takes about
# 35 min on this Mac instead of 4-5 h on GitHub's Intel runner.
#
# Usage, from the root of the repo:
#   ios/testflight-local.sh                 Client2 and AAPS (the Virtual master)
#   ios/testflight-local.sh AAPSClient2     only the schemes named
#   ios/testflight-local.sh AAPSClient2 AAPS AAPSClient
#
# Before the first run:
#   - Xcode -> Settings -> Accounts: your Apple ID, in the team that owns the apps (App Manager or Admin role).
#     The upload signs in with it, so no key file is needed.
#   - ios/app/Signing.local.xcconfig holds DEVELOPMENT_TEAM (it does already, for the iPhone builds).
#   - Close Android Studio, or at least do not build in it meanwhile: two Gradle builds at once slow each other down.
#
# Optional: an App Store Connect API key instead of the Xcode account. Set all three:
#   ASC_KEY_PATH=/path/to/AuthKey_XXXX.p8 ASC_KEY_ID=XXXX ASC_ISSUER_ID=... ios/testflight-local.sh
# Keep the .p8 file outside the repo.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

SCHEMES=("$@")
[ ${#SCHEMES[@]} -eq 0 ] && SCHEMES=(AAPSClient2 AAPS)

TEAM=$(sed -n 's/^DEVELOPMENT_TEAM *= *//p' ios/app/Signing.local.xcconfig 2>/dev/null | head -n 1)
if [ -z "$TEAM" ]; then
  echo "No DEVELOPMENT_TEAM in ios/app/Signing.local.xcconfig. Add the line: DEVELOPMENT_TEAM = <your team id>"
  exit 1
fi

AUTH=()
if [ -n "${ASC_KEY_PATH:-}" ] || [ -n "${ASC_KEY_ID:-}" ] || [ -n "${ASC_ISSUER_ID:-}" ]; then
  if [ -z "${ASC_KEY_PATH:-}" ] || [ -z "${ASC_KEY_ID:-}" ] || [ -z "${ASC_ISSUER_ID:-}" ]; then
    echo "Set all three of ASC_KEY_PATH, ASC_KEY_ID and ASC_ISSUER_ID, or none (then the Xcode account is used)."
    exit 1
  fi
  AUTH=(-authenticationKeyPath "$ASC_KEY_PATH" -authenticationKeyID "$ASC_KEY_ID" -authenticationKeyIssuerID "$ASC_ISSUER_ID")
fi

OUT="$ROOT/build/testflight-local/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT"
START=$(date +%s)
step() { echo; echo "== $(date '+%H:%M:%S') $* (logs in $OUT)"; }
minutes() { echo "$(( ($(date +%s) - $1) / 60 )) min"; }

if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
  echo "Note: there are uncommitted changes. The build shows commit $(git log --format=%h -1), but contains them too."
fi
echo "Commit $(git log --format=%h -1), schemes: ${SCHEMES[*]}"

# A new build number every run (minutes since 2024-01-01): TestFlight refuses one it has seen.
step "Version numbers"
./gradlew --console=plain :ios:shell:generateIosVersionXcconfig > "$OUT/version.log" 2>&1
grep -E "^AAPS_(MARKETING_VERSION|BUILD_NUMBER)" ios/app/Version.xcconfig

# G1, not ParallelGC: the JVM of this Mac crashed in ParallelGC during the release link (2026-12-02).
step "Release Kotlin framework (about 35 min)"
T=$(date +%s)
./gradlew --console=plain "-Dorg.gradle.jvmargs=-Xmx12g -XX:+UseG1GC -Xss4m" \
  :ios:shell:linkReleaseFrameworkIosArm64 > "$OUT/kotlin-link.log" 2>&1
echo "Framework done in $(minutes "$T")"

cat > "$OUT/ExportOptions.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>method</key><string>app-store-connect</string>
  <key>destination</key><string>upload</string>
  <key>teamID</key><string>${TEAM}</string>
  <key>signingStyle</key><string>automatic</string>
  <key>signingCertificate</key><string>Apple Distribution</string>
  <key>uploadSymbols</key><true/>
</dict>
</plist>
PLIST

FAILED=()
for SCHEME in "${SCHEMES[@]}"; do
  T=$(date +%s)
  ARCHIVE="$OUT/$SCHEME.xcarchive"
  # Not signed, as on GitHub: the export signs, after the App Group is added.
  step "Archive $SCHEME"
  if ! xcodebuild -project ios/app/AAPSClient.xcodeproj -scheme "$SCHEME" -configuration Release \
      -destination 'generic/platform=iOS' -archivePath "$ARCHIVE" \
      DEVELOPMENT_TEAM="$TEAM" CODE_SIGNING_ALLOWED=NO archive > "$OUT/archive-$SCHEME.log" 2>&1; then
    echo "Archive of $SCHEME failed, see $OUT/archive-$SCHEME.log"
    FAILED+=("$SCHEME")
    continue
  fi
  bash .github/scripts/ios-add-app-group.sh "$ARCHIVE" > "$OUT/appgroup-$SCHEME.log" 2>&1

  step "Upload $SCHEME to TestFlight"
  if ! xcodebuild -exportArchive -archivePath "$ARCHIVE" -exportOptionsPlist "$OUT/ExportOptions.plist" \
      -exportPath "$OUT/export-$SCHEME" -allowProvisioningUpdates ${AUTH[@]+"${AUTH[@]}"} > "$OUT/upload-$SCHEME.log" 2>&1; then
    echo "Upload of $SCHEME failed, see $OUT/upload-$SCHEME.log"
    FAILED+=("$SCHEME")
    continue
  fi
  echo "$SCHEME uploaded in $(minutes "$T")"
done

echo
echo "== Done in $(minutes "$START"). Logs: $OUT"
if [ ${#FAILED[@]} -gt 0 ]; then
  echo "Failed: ${FAILED[*]}"
  exit 1
fi
echo "TestFlight shows the builds after Apple has processed them, usually 5-30 min."
