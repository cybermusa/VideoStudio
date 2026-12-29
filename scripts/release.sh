#!/usr/bin/env bash
# Builds the signed app and publishes it on the downloads branch. That is what makes the
# update appear inside the app. Raise versionCode and versionName first.
set -euo pipefail
cd "$(dirname "$0")/.."
notes="${1:?Usage: scripts/release.sh \"What changed\"}"
[ -f keystore.properties ] || { echo "keystore.properties is missing: without the original key phones refuse the update" >&2; exit 1; }
code=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
name=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
base=https://raw.githubusercontent.com/cybermusa/VideoStudio/downloads
${GRADLE:-./gradlew} assembleRelease --console=plain -q

tree=$(mktemp -d)
trap 'git worktree remove --force "${tree:?}" 2>/dev/null || true' EXIT
if git ls-remote --exit-code --heads origin downloads >/dev/null; then
  git fetch -q --depth 1 origin downloads
  git worktree add -q --detach "$tree" FETCH_HEAD
  old=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["versionCode"])' "$tree/update.json")
  [ "$code" -gt "$old" ] || { echo "Raise versionCode above $old first" >&2; exit 1; }
else
  git worktree add -q --orphan -b downloads "$tree"
fi
rm -f "${tree:?}"/*.apk
cp app/build/outputs/apk/release/app-release.apk "$tree/LiveSubtitle.apk"
cp app/build/outputs/apk/release/app-release.apk "$tree/LiveSubtitle-$name.apk"
CODE=$code NAME=$name NOTES=$notes URL="$base/LiveSubtitle-$name.apk" python3 - "$tree/LiveSubtitle.apk" > "$tree/update.json" <<'PY'
import hashlib, json, os, sys
e, data = os.environ, open(sys.argv[1], "rb").read()
print(json.dumps({"versionCode": int(e["CODE"]), "versionName": e["NAME"], "notes": e["NOTES"], "url": e["URL"],
                  "sha256": hashlib.sha256(data).hexdigest(), "size": len(data)}, ensure_ascii=False, indent=2))
PY
git -C "$tree" add -Af
git -C "$tree" commit -q -m "${COMMIT_MESSAGE:-Publish Live Subtitle $name}"
git -C "$tree" push -q origin HEAD:refs/heads/downloads
echo "Published $name"
