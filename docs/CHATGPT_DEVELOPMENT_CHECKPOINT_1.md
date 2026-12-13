# ChatGPT development checkpoint 1 — not release-ready

Base: archived hardening v5 (GitHub 827b576 / original c7b0d60).
This branch preserves main and the previous feature branch.

## Changes
- Recovery from STASHING_PREVIOUS does not wipe the database.
- Other uncommitted transitions require a readable previous-owner stash and replace rather than merge the incoming workspace.
- AtomicFile writes, synchronous checked owner commits, owner validation; incoming stash cleanup after the ownership commit.
- Four strengthened failure-injection tests verify reminders and notes in both accounts including one unsynced reminder and image URI metadata.
- Actual Firestore transaction-based create-if-absent methods with invalid ID rejection and all payload fields except server timestamps compared. Import uploads now use these methods and surface failures.

## Important unresolved release blockers
This is an uncompiled review checkpoint. Do not install it or merge it.
- Need execute Android tests and emulator tests and demonstrate failing-before/passing-after evidence.
- Local restore still commits/schedules before remote confirmation; need durable pending restore state, conflict counters, idempotence for blank legacy IDs, and protection against other sync paths. No claim of complete safe restoration.
- Account switching still requires comprehensive ownership gating across all readers, mutations, alarms and workers, test coverage of pending transfers/conflicts, same-account stash replay, and interruption after ownership commit. Existing stash merge can deduplicate distinct unsynced records sharing fields; preserve stable identity in next design.
- Need test corrupt/missing stashes and journals, write failures, process death, third-account recovery and attachment availability.
- No production Firebase interaction.

## Local compilation on Windows
Install Android Studio with JDK 17 or 21 and Android SDK platform 36.1 / build tools. Install Git. Keep the original debug.keystore in the repository root and the existing app/google-services.json in app/ (do not commit them; recover them locally from the previous build environment if necessary). Existing .env configuration, if needed, also stays local.
Run from the repository:
```powershell
powershell -NoProfile -File .\scripts\build-android.ps1
```
The script runs Android unit tests and builds a debug APK, verifies its signature and prints its checksum. It does not install or run Firestore emulator tests. Compare the installed application's certificate and version before any upgrade. Never uninstall to bypass a signature mismatch.

The next step is an isolated, reproducible test environment and durable restore/ownership work. The desktop RC1 stays unchanged.
