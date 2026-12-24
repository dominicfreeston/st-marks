#!/bin/bash
# Netlify runs this before each build: exit 0 skips the build, exit 1 runs it.
# Both sites build from this repo, so only rebuild the one whose files changed.
# $URL is the site's main address. An unrecognised site, or a git error (e.g. no
# previous build to compare with), runs the build.

unchanged() {
  git diff --quiet "$CACHED_COMMIT_REF" "$COMMIT_REF" -- "$@"
}

case "$URL" in
  *lunch*)
    echo "ignore.sh: lunch site"
    unchanged static/lunch build.sh bb.edn netlify.toml src/stmarks/core.clj ;;
  *calendars*|*holidays*)
    echo "ignore.sh: calendars site"
    unchanged . ':(exclude)static/lunch' ;;
  *)
    echo "ignore.sh: unrecognised site $URL"
    false ;;
esac && exit 0 || exit 1
