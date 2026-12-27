#!/usr/bin/env bash
# Fails if a Flyway migration that exists on the base branch was edited or removed, or if a new one
# reuses a retired version number.
#
# main is what gets deployed, so any migration on it may already be recorded in a real database's
# flyway_schema_history. Editing one breaks its checksum; removing one makes the NEXT migration fail
# with "applied migration not resolved locally". A fresh-database migrate can catch neither.
# Moving a file between modules is fine as long as its vendor, filename and content stay the same.
#
# Usage: check-applied-migrations.sh <base-ref>
set -euo pipefail

# Applied in production by the since-removed cb_* demo modules (see NO_MIGRATION_NEEDED.md).
retired='V1\.0\.(128|129|130|131|132)__'

base="${1:?usage: check-applied-migrations.sh <base-ref>}"

# "<vendor>/<filename> <blob-sha>" for every migration in a tree, independent of the owning module.
list() {
  git ls-tree -r "$1" \
    | sed -nE 's#^[0-9]+ blob ([0-9a-f]+)\t(.*/)?db/migration/(mysql|postgresql)/(V[^/]+\.sql)$#\3/\4 \1#p' \
    | sort -u
}

base_list="$(list "$base")"
head_list="$(list HEAD)"
if [ -z "$base_list" ]; then
  echo "ERROR: no migrations found on $base; the check cannot run." >&2
  exit 1
fi

reused="$(printf '%s\n' "$head_list" | cut -d' ' -f1 | grep -E "/$retired" || true)"
if [ -n "$reused" ]; then
  echo "ERROR: these migrations reuse a retired version number (V1.0.128-132):" >&2
  printf '  %s\n' $reused >&2
  echo "Use V1.0.133 or later." >&2
  exit 1
fi

broken="$(comm -23 <(printf '%s\n' "$base_list") <(printf '%s\n' "$head_list") | cut -d' ' -f1)"
if [ -n "$broken" ]; then
  echo "ERROR: these migrations exist on the base branch but were edited or removed:" >&2
  printf '  %s\n' $broken >&2
  echo "Restore them unchanged and put the schema change in a new version." >&2
  exit 1
fi
echo "OK: all $(printf '%s\n' "$base_list" | wc -l) migrations on the base branch are intact."
