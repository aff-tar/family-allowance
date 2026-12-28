#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

FAIL=0

if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  mapfile -t TRACKED_FILES < <(git ls-files)
else
  echo "ERROR: Not inside a git repository. Run 'git init' and stage files before running sanitization check." >&2
  exit 1
fi

if [ "${#TRACKED_FILES[@]}" -eq 0 ]; then
  echo "WARNING: No tracked files found in git index; checking working tree excluding gitignored files."
  mapfile -t TRACKED_FILES < <(git ls-files --others --exclude-standard)
fi

# 1. Ensure forbidden secret/local files are never tracked
for f in "${TRACKED_FILES[@]}"; do
  case "$f" in
    .env|*/.env|local.properties|*/local.properties|*.jks|*.keystore|family-config.json|*/family-config.json)
      echo "FAIL: Forbidden secret/local file is tracked: $f" >&2
      FAIL=1
      ;;
  esac
done

# 2. Scan tracked files (excluding this script itself) for real OAuth IDs, PEM keys, and personal host paths
SCAN_FILES=()
for f in "${TRACKED_FILES[@]}"; do
  [ "$f" = "scripts/check-sanitization.sh" ] && continue
  SCAN_FILES+=("$f")
done

PATTERNS=(
  '[0-9]{10,}-[a-z0-9]+\.apps\.googleusercontent\.com'
  'BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY'
  '/mnt/backup'
)

for pat in "${PATTERNS[@]}"; do
  if grep -rnIE -- "$pat" "${SCAN_FILES[@]}" 2>/dev/null; then
    echo "FAIL: Sensitive pattern matched in tracked files: $pat" >&2
    FAIL=1
  fi
done

# Check for personal /home/<name> paths (allow generic /home/user, /home/runner, /home/builder)
while IFS= read -r match; do
  if [[ ! "$match" =~ /home/(user|runner|builder)(/|$|[^a-zA-Z0-9._-]) ]]; then
    echo "FAIL: Personal home path found in tracked file: $match" >&2
    FAIL=1
  fi
done < <(grep -rnIE '/home/[a-zA-Z0-9._-]+' "${SCAN_FILES[@]}" 2>/dev/null || true)

# 3. Dynamically verify private values from local untracked .env do not leak into tracked files
if [ -f ".env" ]; then
  GENERIC_WORDS="Parent 1|Parent 2|Child 1|Child 2|ILS|USD|EUR|Asia/Jerusalem|true|false"
  while IFS='=' read -r key val || [ -n "${key:-}" ]; do
    [[ -z "${key:-}" || "$key" =~ ^# ]] && continue
    case "$key" in
      GOOGLE_WEB_CLIENT_ID|DEFAULT_PARENTS|DEFAULT_CHILDREN)
        val="${val#"${val%%[![:space:]]*}"}"
        val="${val%"${val##*[![:space:]]}"}"
        if [[ "$val" =~ ^\".*\"$ || "$val" =~ ^\'.*\'$ ]]; then
          val="${val:1:${#val}-2}"
        fi
        IFS=',' read -ra TOKENS <<< "$val"
        for tok in "${TOKENS[@]}"; do
          tok="${tok#"${tok%%[![:space:]]*}"}"
          tok="${tok%"${tok##*[![:space:]]}"}"
          [ -z "$tok" ] && continue
          if [[ "$tok" =~ ^($GENERIC_WORDS)$ ]]; then
            continue
          fi
          if grep -rnIF -- "$tok" "${SCAN_FILES[@]}" 2>/dev/null; then
            echo "FAIL: Private .env token '$tok' (from $key) leaked into tracked files!" >&2
            FAIL=1
          fi
        done
        ;;
    esac
  done < ".env"
fi

if [ "$FAIL" -ne 0 ]; then
  echo "Sanitization check FAILED." >&2
  exit 1
fi

echo "Sanitization check PASSED (${#TRACKED_FILES[@]} tracked files verified)."
