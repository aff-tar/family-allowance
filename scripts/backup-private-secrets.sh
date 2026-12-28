#!/usr/bin/env bash
set -euo pipefail

# Helper to back up or restore untracked private build secrets (.env and release keystore)
# to/from a private rclone remote (never commit secrets to Git).
#
# Usage:
#   RCLONE_REMOTE="gdrive:family-allowance-secrets" ./scripts/backup-private-secrets.sh push
#   RCLONE_REMOTE="gdrive:family-allowance-secrets" ./scripts/backup-private-secrets.sh pull

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REMOTE="${RCLONE_REMOTE:-gdrive-crypt:family-allowance-secrets}"
ACTION="${1:-}"

if ! command -v rclone >/dev/null 2>&1; then
  echo "ERROR: rclone is not installed." >&2
  exit 1
fi

REMOTE_NAME="${REMOTE%%:*}:"
case "$ACTION" in
  push)
    if ! rclone listremotes --long 2>/dev/null | awk -v r="$REMOTE_NAME" '$1 == r && $2 == "crypt" { found=1 } END { exit !found }'; then
      if [ "${ALLOW_PLAINTEXT_BACKUP:-0}" != "1" ]; then
        echo "ERROR: '$REMOTE' is not an rclone crypt remote." >&2
        echo "Use an encrypted remote, or set ALLOW_PLAINTEXT_BACKUP=1 after verifying the folder is private." >&2
        exit 1
      fi
    fi
    if [ -f "$ROOT_DIR/.env" ]; then
      rclone copyto "$ROOT_DIR/.env" "$REMOTE/.env"
      echo "Uploaded .env to $REMOTE/.env"
    else
      echo "Skipped .env (not found at $ROOT_DIR/.env)"
    fi
    if [ -f "$ROOT_DIR/android/release-keystore.jks" ]; then
      rclone copyto "$ROOT_DIR/android/release-keystore.jks" "$REMOTE/release-keystore.jks"
      echo "Uploaded release-keystore.jks to $REMOTE/release-keystore.jks"
    else
      echo "Skipped release-keystore.jks (not found at $ROOT_DIR/android/release-keystore.jks)"
    fi
    ;;
  pull)
    umask 077
    rclone copyto "$REMOTE/.env" "$ROOT_DIR/.env" && chmod 600 "$ROOT_DIR/.env"
    echo "Restored .env (chmod 600)"
    if rclone lsf "$REMOTE/release-keystore.jks" >/dev/null 2>&1; then
      rclone copyto "$REMOTE/release-keystore.jks" "$ROOT_DIR/android/release-keystore.jks"
      chmod 600 "$ROOT_DIR/android/release-keystore.jks"
      echo "Restored android/release-keystore.jks (chmod 600)"
    fi
    ;;
  *)
    echo "Usage: RCLONE_REMOTE=<remote:path> $0 {push|pull}" >&2
    exit 1
    ;;
esac
