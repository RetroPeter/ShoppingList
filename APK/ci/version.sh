#!/bin/sh
# Version and versionCode from a release tag vX.Y.Z[-prerelease].
# Prints VERSION=, VERSION_CODE= and PRERELEASE= lines (for $GITHUB_OUTPUT).
#
# versionCode = (X*10000 + Y*100 + Z)*100 plus a slot, so a phone can update
# alpha.1 -> alpha.2 -> stable:
#   alpha.N -> +N (1..24), beta.N -> +25+N (26..49),
#   other prereleases -> +50+N, stable -> +99.
set -eu

TAG="${1:?usage: sh ci/version.sh vX.Y.Z[-prerelease]}"
VERSION="${TAG#v}"
if ! printf '%s' "$VERSION" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-[0-9A-Za-z.-]+)?$'; then
    echo "invalid tag (expected vX.Y.Z or vX.Y.Z-<prerelease>, e.g. v1.0.0-alpha.1): $TAG" >&2
    exit 1
fi
CORE="${VERSION%%-*}"
MAJOR="${CORE%%.*}"
REST="${CORE#*.}"
MINOR="${REST%%.*}"
PATCH="${REST#*.}"
BASE=$(( (MAJOR * 10000 + MINOR * 100 + PATCH) * 100 ))
case "$VERSION" in
    *-*)
        PRERELEASE=true
        PRE="${VERSION#*-}"
        NUM="$(printf '%s' "$PRE" | grep -Eo '[0-9]+$' || true)"
        [ -n "$NUM" ] || NUM=1
        [ "$NUM" -le 24 ] || NUM=24
        case "$PRE" in
            alpha*) OFFSET=0 ;;
            beta*) OFFSET=25 ;;
            *) OFFSET=50 ;;
        esac
        VERSION_CODE=$(( BASE + OFFSET + NUM ))
        ;;
    *)
        PRERELEASE=false
        VERSION_CODE=$(( BASE + 99 ))
        ;;
esac
printf 'VERSION=%s\nVERSION_CODE=%s\nPRERELEASE=%s\n' "$VERSION" "$VERSION_CODE" "$PRERELEASE"
