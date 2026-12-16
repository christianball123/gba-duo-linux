#!/bin/sh
# Prints the newest GBADuo release tag and its commit ("<tag> <commit>"), from the upstream repository's tags (vX.Y.Z; pre-release
# tags such as v1.1.0-beta are skipped). With --pin, also writes them into ci/upstream.txt.
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
repo=$(sed -n 's/^repo=//p' "$here/ci/upstream.txt")
refs=$(git ls-remote --tags "$repo")
tag=$(printf '%s\n' "$refs" | awk '{print $2}' | sed 's#^refs/tags/##; s#\^{}$##' | grep -E '^v[0-9]+(\.[0-9]+)*$' | sort -uV | tail -n1)
[ -n "$tag" ] || { echo "no release tags at $repo" >&2; exit 1; }
# an annotated tag's commit is the peeled ref (^{}); a lightweight tag points at the commit itself
commit=$(printf '%s\n' "$refs" | awk -v r="refs/tags/$tag^{}" '$2 == r {print $1}')
[ -n "$commit" ] || commit=$(printf '%s\n' "$refs" | awk -v r="refs/tags/$tag" '$2 == r {print $1}')
if [ "${1:-}" = --pin ]; then
    sed -i "s/^tag=.*/tag=$tag/; s/^commit=.*/commit=$commit/" "$here/ci/upstream.txt"
fi
echo "$tag $commit"
