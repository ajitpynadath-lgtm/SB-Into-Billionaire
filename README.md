# SB – Into Billionaire

A private, offline Android app for one person (SB) to plan personal money: income, expenses, credit cards, loans, property installments, cash forecast and goals.

**This repository holds source code only. No personal financial data is in it.** All numbers are entered on the phone and stay there.

## Get the APK

1. Upload all files in this folder to the GitHub repo, keeping the folders, including the hidden `.github` folder.
2. Open **Actions → Build APK** and wait for the green tick (3–5 minutes). If it is red, open the run and copy the error.
3. Open **Releases** and download `SB-Into-Billionaire.apk`.
4. On the phone, open the file and allow "Install unknown apps" for your browser or file manager.

## How it is built

| Part | Technology |
|---|---|
| Screens and logic | `app/src/main/assets/index.html`: one offline HTML/JS file shown in an Android WebView |
| Encrypted storage | `Vault.java`: AES-256-GCM, with the key generated inside Android Keystore |
| PIN | PBKDF2-HMAC-SHA256, random salt, hash only. 5 wrong tries leads to a 30 s lockout, which doubles on each further try |
| Reminders | `Reminders.java` + `ReminderReceiver.java`: AlarmManager, with the lock screen showing only "You have a payment coming up" |
| SMS | No SMS permission. SB shares a bank SMS from Messages into the app (Android share), or pastes several; parsed locally in JS |
| Network | **None.** The manifest has no INTERNET permission. |
| Backup | Android backup disabled. Optional password-encrypted backup text (`SB1:` format, PBKDF2 + AES-GCM). |

Money values are stored as whole fils (integers).

## Status: what is done and what isn't

| Requirement | Status |
|---|---|
| Offline, local data, no account | Done (no internet permission) |
| PIN lock, salted hash, throttling, re-lock when app leaves screen | Done |
| Keystore-encrypted records, backups off | Done |
| Coins falling, soft click, mute + animation toggles, reduce-motion | Done |
| Income/expenses: add, edit, delete, category, method, monthly flag | Done |
| Personal cash kept separate from company/partner/speculative inflows | Done ("Expected inflows" with confirmed / likely / speculative) |
| Cards and loans: add anytime, bank EMI or calculated EMI, flat or reducing, payoff date, record payment | Done |
| Properties: joint total vs your share, extension requested/approved/denied/unknown, contract vs expected handover | Done |
| Forecast 90 days / 12 / 24 months; on-time, 12- and 24-month delay; rent none/low/base/high; cash vs mortgage | Done |
| SMS capture: share-to-app and paste, OTP and promo skip, duplicates and suspicious messages sent to review, undo, audit log | Done (rule-based, see limits) |
| Automatic SMS reading | Removed in v0.1.1: Google Play Protect blocks sideloaded apps that request READ_SMS ("App blocked to protect your device") |
| Local reminders before due dates and for low cash | Done (re-scheduled each time the app saves) |
| Snooze from the notification itself | Not yet |
| Reminders survive phone restart without opening the app | Not yet: opening the app re-schedules them |
| Optional online market lookups | Not built (deliberately: no internet permission in v0.1) |
| Native Kotlin/Compose + Room/SQLCipher (as suggested in the spec) | Not used: WebView + Java + Keystore file encryption, chosen so the build has no extra libraries and is easy to verify |

**Limits to be honest about:**
- SMS parsing is rule-based and cannot catch every bank format or every fraud. Anything below high confidence goes to review.
- Android battery savers may delay reminders.
- The app has **not yet been tested on a real phone.** Run the acceptance tests below.

## Acceptance tests (run on SB's phone)

1. Install the APK. It opens to the PIN screen. Create a PIN, confirm it, and the setup form appears.
2. Fill in setup. Close the app fully, reopen, and enter the PIN: the data is still there.
3. Press Home, return to the app: the PIN is asked again. Enter a wrong PIN 5 times: a wait message appears.
4. Turn on airplane mode. Every screen still works.
5. Add a card with a 4-digit last-4, monthly payment and due day. Add an installment plan with the **bank's EMI**. Add a loan with **Let the app estimate**. The totals show on Cards & Loans and on Home.
6. On MR, add an installment with total 150,000 and share 75,000. Home and the forecast count only 75,000.
7. Set extension to "Denied": the warning says not to count on an extension. Change the handover delay to 12 or 24 months: the installment stays on its contract date.
8. In Messages, press and hold a bank SMS → Share → SB → enter PIN. A clear purchase is added; an OTP is skipped; sharing the same SMS twice is skipped. Undo an auto-added item.
9. Settings → Notifications → Allow. Add a card due in 3 days: a reminder appears at 9:00 the day it is due (check Android's battery settings if not).
10. Coins fall on Home. The speaker button mutes the click. Settings turns the coins off.
11. Settings → Encrypted backup: create, then restore with the same password. A wrong password is refused.
12. GitHub Actions run is green and the APK downloads from Releases.

## Release checklist (later)

- [ ] All acceptance tests pass on SB's phone (write down the Android version and model)
- [ ] Create a signing key **outside** the repo; add it as GitHub Secrets; switch the workflow to `assembleRelease`
- [ ] Bump `versionCode` / `versionName` in `app/build.gradle`
- [ ] Never commit statements, raw SMS, PINs, backups or screenshots with real numbers
