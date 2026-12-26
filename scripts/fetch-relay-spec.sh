#!/usr/bin/env bash
# Pins the relay OpenAPI document that the capability generator reads.
#
#   scripts/fetch-relay-spec.sh <tag>
#       Downloads the openapi.json asset of the GitHub release of that relay
#       tag. Tags have no "v" prefix, for example 4.0.2. The file in the git
#       tree of a tag has the version "dev", thus the script does not read it.
#   scripts/fetch-relay-spec.sh --local <relay tree> <label>
#       Reads public/openapi.json of the HEAD commit of a local relay checkout
#       and records the label and that commit. The script does not read the
#       work tree, thus a change with no commit is not in the pinned file.
#
# The script writes src/generator/resources/relay/openapi.json and
# SOURCES.sha256 next to it. The build reads only these two files and does
# not go on the network.
set -euo pipefail

REPO="ThreeHats/foundryvtt-rest-api-relay"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/src/generator/resources/relay"

usage() {
    echo "usage: $0 <tag>" >&2
    echo "       $0 --local <relay tree> <label>" >&2
    exit 2
}

tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT

if [ "${1:-}" = "--local" ]; then
    [ $# -eq 3 ] || usage
    tree="$2"
    label="$3"
    commit="$(git -C "$tree" rev-parse HEAD)"
    # The source line names the commit, thus the file must be the file of that commit.
    git -C "$tree" show "$commit:public/openapi.json" > "$tmp" \
        || { echo "no public/openapi.json in commit $commit of $tree" >&2; exit 1; }
    if [ -n "$(git -C "$tree" status --porcelain -- public/openapi.json)" ]; then
        echo "note: public/openapi.json of $tree has changes with no commit. The script pins the file of commit $commit." >&2
    fi
    source_line="# source: local $label, relay commit $commit"
else
    [ $# -eq 1 ] || usage
    tag="$1"
    case "$tag" in
        v*) echo "relay tags have no \"v\" prefix: use ${tag#v}" >&2; exit 2 ;;
    esac
    url="https://github.com/$REPO/releases/download/$tag/openapi.json"
    curl -fsSL "$url" -o "$tmp" \
        || { echo "cannot download $url. Make sure that release $tag has the asset openapi.json." >&2; exit 1; }
    source_line="# source: tag $tag, $url"
fi

python3 -c 'import json, sys; json.load(open(sys.argv[1]))' "$tmp" \
    || { echo "the downloaded file is not JSON" >&2; exit 1; }

mkdir -p "$DEST"
cp "$tmp" "$DEST/openapi.json"
sha="$(sha256sum "$DEST/openapi.json" | cut -d' ' -f1)"
{
    echo "# SHA-256 of the relay OpenAPI document that the capability registry is generated from."
    echo "# Do not edit. Refresh with scripts/fetch-relay-spec.sh."
    echo "$source_line"
    echo "$sha  openapi.json"
} > "$DEST/SOURCES.sha256"

echo "pinned $DEST/openapi.json ($sha)"
