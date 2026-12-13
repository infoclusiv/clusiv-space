# Checkpoint 3 — validated local baseline (not release-ready)

Validation reported by the project owner on Windows on 2026-12-13, source commit 74fbb864f4b712d8d7066cae80a0ec94b79b272b.

- Kotlin compilation successful.
- Full Android JVM/Robolectric suite: 91 passed, 0 failures, 0 errors, 0 skipped; Gradle successful in 24 seconds. All seven original failures were resolved in this execution.
- Firestore emulator: 11 passed, 0 failed, 0 skipped, exit 0. Expected permission denials were part of negative tests. Emulator shut down.
- Node 22.16.0, pnpm 11.1.2, Java 21, Gradle 9.3.1; Firebase SDK 11.10.0, rules-unit-testing 4.0.1, firebase-tools 14.27.0; emulator v1.19.8.
- Firestore ran locally at 127.0.0.1:8085, project demo-no-project, separate firebase.emulator.json, sequential Node test files. No production deploy or APK installation reported.

The JavaScript emulator tests mirror selected transaction behavior; they do not execute the Kotlin repository or the actual desktop UI. The local package manifest, pnpm lockfile/approval settings and emulator config still need to be tracked. Keep all secrets and signing files local. No change to main.

Remaining release blockers: durable offline restore/outbox and conflict handling, comprehensive account ownership checks and recovery cases, identity preservation, actual Android/desktop integration testing, and recovery/verification of the original Android signing key. Desktop source is copied locally but has not been reviewed or committed. Do not install on the existing phone or merge main on the strength of these test results alone.
