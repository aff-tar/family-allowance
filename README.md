# Family Allowance Manager

Open-source, privacy-preserving native Android application for managing child allowances, backed directly by a human-readable **Google Spreadsheet** in a parent's Google Drive, with a minimal bound **Google Apps Script** for automatic weekly deposits.

## Highlights

- **Zero Custom Backend:** The Android app calls the Google Sheets API v4 directly using minimal OAuth scopes (`spreadsheets` + basic Google sign-in identity; **no Drive scopes**).
- **UI-Only Child Isolation + Drive Permissions:** Parents are shared on the Sheet as **Editors**; children are shared as **Viewers**. Signed-in children see only their own balance, history, and monthly spend summary.
- **Automatic Weekly Deposits:** A minimal bound Apps Script (`backend/WeeklyAllowance.gs`) runs on a daily time-driven trigger (default Sunday `00:00` in family timezone) with `LockService` and ISO-8601 week idempotency (`AUTO_WEEKLY:<child_id>:<ISO_YEAR>-W<ISO_WEEK>`).
- **Avatars Without Drive Scope:** Child photos are cropped/compressed on-device to WebP (`<= 128x128`, Base64 `< 45,000` chars) and stored in the `Avatars` tab.
- **Bilingual EN / HE (RTL):** Full English and Hebrew UI with in-app language switching, Sun–Sat week layout, and BiDi-safe LTR-isolated currency formatting (`₪50.00`, `-₪12.50`).
- **Multi-Family Onboarding:** Create a new Sheet directly from the app or link an existing Sheet via URL/ID, QR code, or `family-config.json`.

## Repository Structure

- `android/` — Native Kotlin + Jetpack Compose (Material 3) Android app + unit/Robolectric/Compose tests.
- `backend/` — Bound Google Apps Script (`WeeklyAllowance.gs`) + Vitest unit tests.
- `docs/SETUP.md` — Complete setup guide (Google Cloud OAuth, Sheet sharing, Apps Script trigger, secrets & release signing).
- `docs/AI_ASSISTANT.md` — 2-step guide for connecting Instinct AI directly via Google Sheets.
- `scripts/` — Sanitization guard (`check-sanitization.sh`) and private Drive secrets backup helper (`backup-private-secrets.sh`).
- `.github/workflows/release.yml` — CI verification and signed GitHub Releases pipeline.

## Getting Started

See [docs/SETUP.md](docs/SETUP.md) for step-by-step Google Cloud, Google Sheets, Apps Script, and build instructions.
