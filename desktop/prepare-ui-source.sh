#!/usr/bin/env bash
# Stage only the exact pinned desktop UI closure; no fetch or full UI extraction.
set -euo pipefail
umask 077
here=$(cd -- "$(dirname -- "$0")" && pwd -P)
[[ $# == 1 || $# == 2 ]] || { echo "Usage: prepare-ui-source.sh UI_GIT_REPOSITORY [OUTPUT_DIRECTORY]" >&2; exit 2; }
repo=$1
out=${2:-$(dirname -- "$here")}
[[ -d "$out" && ! -L "$out" ]]
mapfile -t lock <"$here/ui-source.lock"
[[ ${#lock[@]} == 2 && ${lock[0]} =~ ^[0-9a-f]{40}$ && ${lock[1]} =~ ^[0-9a-f]{64}$ ]]
pin=${lock[0]}; expected=${lock[1]}
paths=()
while IFS= read -r row; do
    [[ "$row" =~ ^([0-9a-f]{64})\ \ ([A-Za-z0-9._/-]+)$ ]]
    n=${BASH_REMATCH[2]}
    [[ "$n" != /* && "$n" != ../* && "$n" != */../* && "$n" != */.. ]]
    paths+=("$n")
done <"$here/ui-source.sha256"
[[ ${#paths[@]} == 52 ]]
printf '%s\n' "${paths[@]}" | LC_ALL=C sort -cu
git --no-replace-objects -C "$repo" cat-file -e "$pin^{commit}"
target="$out/mycal-desktop-ui-$pin.tar"
stage=$(mktemp "$out/.mycal-ui.XXXXXXXX")
trap 'rm -f -- "$stage"' EXIT
git --no-replace-objects -C "$repo" -c tar.umask=0002 archive --format=tar --prefix=widgets/ "$pin" "${paths[@]}" >"$stage"
printf '%s  %s\n' "$expected" "$stage" | sha256sum --strict -c -
if [[ -e "$target" || -L "$target" ]]; then
    [[ -f "$target" && ! -L "$target" ]]
    cmp -- "$stage" "$target"
else
    ln -T -- "$stage" "$target"
fi
printf '%s\n' "$target"
