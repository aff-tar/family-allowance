# Family Allowance Manager — Setup Guide

This guide walks through setting up Google Cloud OAuth, creating and sharing your family Google Sheet, installing the bound weekly Apps Script trigger, and managing private build/release secrets.

---

## 1. Google Cloud Project & OAuth Setup

1. Open [Google Cloud Console](https://console.cloud.google.com/) and create a new project (e.g., `family-allowance`).
2. Enable the **Google Sheets API** (`APIs & Services -> Library -> Google Sheets API -> Enable`).
   - Do **not** enable or request Google Drive API scopes; the app uses only `https://www.googleapis.com/auth/spreadsheets` plus basic Google sign-in identity.
3. Configure the **OAuth Consent Screen**:
   - Choose **External** (or Internal if using Google Workspace) and fill in App Name, User Support Email, and Developer Contact Email.
   - Add scope: `https://www.googleapis.com/auth/spreadsheets`.
   - Set Publishing Status to **In Production** (unverified, up to 100 users).
     - Why **In Production** instead of *Testing*? Testing-mode refresh/consent tokens expire every **7 days**, whereas In-Production unverified apps do not expire weekly.
     - **One-time click-through:** When a family member signs in for the first time, Google shows *"Google hasn't verified this app"*. Tap **Advanced -> Go to Family Allowance (unsafe) -> Continue**.
4. Create **OAuth 2.0 Client IDs** (`APIs & Services -> Credentials -> Create Credentials -> OAuth client ID`):
   - **Web Application Client ID:** Required by Android Credential Manager (`GetSignInWithGoogleOption`). Copy its Client ID into `GOOGLE_WEB_CLIENT_ID` in your local `.env` (and GitHub Actions Secret `GOOGLE_WEB_CLIENT_ID` for release builds).
   - **Android Client ID(s):** Create one for your debug keystore SHA-1 and one for your release keystore SHA-1:
     - Package name: `com.familyallowance.app`
     - Get SHA-1 via:
       `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android`
       (and repeat for your `release-keystore.jks`).

---

## 2. Creating, Initializing, and Sharing the Google Sheet

1. Sign in to the Android app as the primary parent.
2. Tap **Create New Family Sheet** (creates a fresh spreadsheet in your Google Drive using the `spreadsheets` scope) or **Link Existing Sheet** (paste URL/ID, scan a parent-generated QR code, or import `family-config.json`).
3. Complete the **First-Parent Initialization Wizard**:
   - Confirm currency (default `ILS` / `₪`) and timezone (default `Asia/Jerusalem`).
   - Review parents (your signed-in email is pre-filled as Primary Parent).
   - Add/edit children, initial balances, weekly allowance amount, weekly deposit day (default **Sunday**), and optional profile photo.
4. **Share the Google Sheet in Google Drive / Google Sheets:**
   - **Parents:** Share as **Editor** (required to record deposits/spends, edit/delete transactions, and manage settings).
   - **Children:** Share as **Viewer** (enforces read-only access at the Google Drive layer; the Android app also enforces strict per-child UI isolation).
   - You can tap **Open Sheet to Share** directly from the app's Family Settings or Parents/Children management dialogs.

---

## 3. Installing the Bound Weekly Apps Script Trigger

The automatic weekly deposit runs via a minimal **bound** Google Apps Script (no Web App deployment required):

1. Open your family Google Sheet in a desktop browser and go to **Extensions -> Apps Script**.
2. Replace the default `Code.gs` contents with [`backend/WeeklyAllowance.gs`](../backend/WeeklyAllowance.gs) and save.
3. Optional: enable **Project Settings -> Show "appsscript.json" manifest file in editor** and replace it with [`backend/appsscript.json`](../backend/appsscript.json).
4. In the Apps Script editor toolbar (**only one parent/owner** should install the triggers so duplicate triggers do not fire on the same edit or day; spreadsheets using `Summary` / `QuickEntry` formulas should use a comma-argument locale such as `en_US`, `en_GB`, or `he_IL`):
   - Select **`runManualDryCheck`** and click **Run** to authorize the script and verify candidate children in the execution log (no rows written).
   - Select **`installDailyTrigger`** and click **Run** once. This creates a single daily time-driven trigger at `weekly_trigger_hour` (default `0`, i.e., `00:00` in your family timezone, Sunday `weekly_day = 7`). Note: Apps Script `atHour(0)` triggers can jitter near midnight; if Sunday deposits ever drift across midnight, set `weekly_trigger_hour` to `1` in `Settings` and re-run `installDailyTrigger()`.
   - Optional (**easy manual entry inside Google Sheets**): select **`setupQuickEntryTab`** and click **Run** once. This creates/formats the **`QuickEntry`** tab (live Child & Category dropdowns, Type, Amount, Description, and a **Submit** checkbox at `B7`) and installs the `onQuickEntryEdit` trigger so you can record spends/deposits from desktop or the Google Sheets mobile app without touching the 14-column `Transactions` tab.
5. Idempotency guarantee: Every auto-deposit writes `AUTO_WEEKLY:<child_id>:<ISO_YEAR>-W<ISO_WEEK>` to `idempotency_key` and skips if any non-deleted row already has that key.

---

## 4. Private `.env`, Keystore Backup & GitHub Releases

### Local Private `.env`
Copy `.env.example` to `.env` (gitignored) and set your `GOOGLE_WEB_CLIENT_ID` and optional default names/currency:
```bash
cp .env.example .env
```

### Generate a Release Keystore
```bash
keytool -genkeypair -v -keystore android/release-keystore.jks \
  -keyalg RSA -keysize 2048 -validity 10000 -alias family-allowance
```

### Back Up Secrets to Private Google Drive
Use `scripts/backup-private-secrets.sh` with an encrypted `rclone crypt` remote (recommended; never commit `.env` or `*.jks` to Git). Pass `ALLOW_PLAINTEXT_BACKUP=1` only if you intentionally back up to a private unencrypted remote:
```bash
RCLONE_REMOTE="gdrive-crypt:family-allowance-secrets" ./scripts/backup-private-secrets.sh push
```

### GitHub Actions Release Secrets
In your GitHub repository **Settings -> Secrets and variables -> Actions**, add:
- `ANDROID_KEYSTORE_BASE64`: output of `base64 -w 0 android/release-keystore.jks`
- `ANDROID_KEYSTORE_PASSWORD`: keystore password
- `ANDROID_KEY_ALIAS`: key alias (e.g., `family-allowance`)
- `ANDROID_KEY_PASSWORD`: key password
- `GOOGLE_WEB_CLIENT_ID`: Web OAuth Client ID for Credential Manager

Tagging `v1.0.0` (e.g. `git tag v1.0.0 && git push origin v1.0.0`) automatically builds, signs, checksums, and publishes the release APK to **GitHub Releases**.
