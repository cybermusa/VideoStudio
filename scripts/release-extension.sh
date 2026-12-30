#!/usr/bin/env bash
# Publishes the browser extension on the downloads branch, next to the phone app.
# Its settings page then shows the new version. Raise "version" in extension/manifest.json first.
set -euo pipefail
cd "$(dirname "$0")/.."
notes="${1:?Usage: scripts/release-extension.sh \"What changed\"}"
version=$(python3 -c 'import json; print(json.load(open("extension/manifest.json"))["version"])')
base=https://raw.githubusercontent.com/cybermusa/VideoStudio/downloads

tree=$(mktemp -d)
trap 'git worktree remove --force "${tree:?}" 2>/dev/null || true' EXIT
git fetch -q --depth 1 origin downloads
git worktree add -q --detach "$tree" FETCH_HEAD
VERSION=$version NOTES=$notes URL="$base/LiveSubtitle-Extension.zip" python3 - "$tree" <<'PY'
import json, os, pathlib, subprocess, sys, zipfile
e, tree = os.environ, pathlib.Path(sys.argv[1])
info = tree / "extension.json"
number = lambda v: [int(n) for n in v.split(".")]
if info.exists() and number(json.loads(info.read_text())["version"]) >= number(e["VERSION"]):
    sys.exit("Raise the version in extension/manifest.json first")
# Only files that are in the repository, without the tests.
files = subprocess.check_output(["git", "ls-files", "extension"], text=True).split()
with zipfile.ZipFile(tree / "LiveSubtitle-Extension.zip", "w", zipfile.ZIP_DEFLATED) as z:
    for f in files:
        if not f.startswith("extension/test/"):
            z.write(f, f.replace("extension/", "LiveSubtitle-Extension/", 1))
info.write_text(json.dumps({"version": e["VERSION"], "notes": e["NOTES"], "url": e["URL"]}, ensure_ascii=False, indent=2) + "\n")
PY
git -C "$tree" add -Af
git -C "$tree" commit -q -m "${COMMIT_MESSAGE:-Publish browser extension $version}"
git -C "$tree" push -q origin HEAD:refs/heads/downloads
echo "Published extension $version"
