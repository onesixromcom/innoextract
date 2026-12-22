#!/usr/bin/env bash
#
# Downloads the native dependencies of the Android build into android/third_party
# (git-ignored). Each archive is verified against a pinned SHA-256 before extraction.
# Re-running is cheap: already extracted packages are skipped (use --force to refetch).
#
# Usage: android/fetch-third-party.sh [--force]

set -euo pipefail

cd "$(dirname "$0")"
DEST="third_party"

FORCE=0
[[ "${1:-}" == "--force" ]] && FORCE=1

# name | directory after extraction | url | sha256 | paths to extract (empty = all)
PACKAGES=(
	"boost|boost_1_87_0|https://archives.boost.io/release/1.87.0/source/boost_1_87_0.tar.bz2|af57be25cb4c4f4b413ed692fe378affb4352ea50fbe294a11ef548f4d527d89|boost_1_87_0/boost boost_1_87_0/libs/iostreams/src boost_1_87_0/libs/filesystem/src boost_1_87_0/LICENSE_1_0.txt"
	"bzip2|bzip2-1.0.8|https://sourceware.org/pub/bzip2/bzip2-1.0.8.tar.gz|ab5a03176ee106d3f0fa90e381da478ddae405918153cca248e682cd0c4a2269|"
	"xz|xz-5.6.4|https://github.com/tukaani-project/xz/releases/download/v5.6.4/xz-5.6.4.tar.gz|269e3f2e512cbd3314849982014dc199a7b2148cf5c91cedc6db629acdf5e09b|"
)

mkdir -p "$DEST"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

for entry in "${PACKAGES[@]}"; do
	IFS='|' read -r name dir url sha256 paths <<< "$entry"

	if [[ -d "$DEST/$dir" && $FORCE -eq 0 ]]; then
		echo "[$name] $DEST/$dir already present, skipping"
		continue
	fi

	archive="$TMP/${url##*/}"
	echo "[$name] downloading $url"
	curl -fL --retry 3 --progress-bar -o "$archive" "$url"

	echo "[$name] verifying checksum"
	echo "$sha256  $archive" | sha256sum -c --quiet -

	rm -rf "${DEST:?}/$dir"
	echo "[$name] extracting into $DEST/$dir"
	# shellcheck disable=SC2086 # $paths is intentionally word-split
	tar -xf "$archive" -C "$DEST" $paths
done

echo "Done. Third-party sources are in android/$DEST"
