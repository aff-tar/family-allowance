# Connecting Instinct AI Assistant

**Family Allowance Manager** is designed to work directly with AI assistants that support native Google Sheets access (such as **Instinct**, `instinct.com`) — no custom backend or webhook required.

## 2-Step Setup

1. **Connect Google Sheets in Instinct:**
   Sign in / connect your **parent** Google account (the one with **Editor** access to your family Google Sheet) inside Instinct's Google Workspace integrations.

2. **Copy Your Family Sheet Instructions:**
   - Open **Family Allowance -> Settings -> AI Assistant (Instinct)**.
   - Tap **Copy AI Assistant Instructions**.
   - Paste the copied instructions into Instinct (save them as persistent instructions/memory if supported, or send them once in your thread).

The copied block automatically includes:
- Your live Google Sheet URL and Spreadsheet ID
- Active children (`name -> child_id`)
- Active spend categories (`code -> EN / HE`) plus `custom`
- Currency and timezone
- Exact 14-column append-only format for `Transactions` (writes `instinct-ai@assistant` as the audit actor and never overwrites or deletes existing rows)

## Resilient Parsing

When the Android app refreshes from Google Sheets, it automatically resolves:
- Child names (case-insensitive) back to canonical `child_id`
- Localized category labels (English or Hebrew) back to canonical `category_code`
- Common transaction type aliases (`expense`/`debit`/`purchase` -> `SPEND`, `credit`/`add` -> `DEPOSIT`)
- Missing derived fields (`tx_id`, `month_key`, `signed_amount`, `is_deleted`)
