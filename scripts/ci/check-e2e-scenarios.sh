#!/usr/bin/env bash
# Fails if an end-to-end scenario that exists on the base branch was edited or removed.
#
# The scenarios say what must keep working, so whoever changes the code must not also change them to
# get a green build. Adding files is fine. When a requirement really changed, the repository owner
# merges despite this check. See docs/guides/end-to-end-scenarios.md.
#
# Usage: check-e2e-scenarios.sh <base-ref>
set -euo pipefail

base="${1:?usage: check-e2e-scenarios.sh <base-ref>}"
changed="$(git diff --no-renames --name-only --diff-filter=a "$base" HEAD -- ampairs_service/src/e2e)"
if [ -n "$changed" ]; then
  echo "ERROR: existing end-to-end scenarios were edited or removed:" >&2
  printf '  %s\n' $changed >&2
  echo "Restore them and fix the code, or let the repository owner decide." >&2
  exit 1
fi
echo "OK: existing end-to-end scenarios are unchanged."
