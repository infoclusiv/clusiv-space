# Release occurrence sync investigation

Observed on the signed release built from 97c09d2: Android displays completed
local occurrence; Desktop still displays the old recurring series. Android
logcat repeatedly reports "Could not create Input Merger
androidx.work.OverwritingInputMerger". Firestore also logged UNAVAILABLE.
Desktop successfully saved a fresh server-confirmed backup. The leading
hypothesis is a missing/renamed reflection target under R8, not a confirmed
Firestore rules failure.

This patch explicitly preserves both built-in WorkManager input mergers
and the occurrence worker name/constructor. It does not change Firebase
rules, Room schema, recurrence logic, signing, or data. Do not clear app data
or WorkManager's database: the Room outbox must remain intact.

Before rebuilding, inspect the previous R8 mapping and usage reports and
archive the original signed APK. After rebuilding, check the new mapping,
verify the same signing certificate, and run an in-place update ONLY on
the test emulator with a confirmed dedicated test account. A fresh
enqueue should use the existing APPEND_OR_REPLACE policy to replace a
failed WorkManager chain; this is not a guarantee that every prior queued
write succeeds. Check Android worker logs and an actual server-confirmed
Desktop backup for the independent occurrence and the advanced parent.
If network errors, conflicts, or old persisted obfuscated worker names
remain, investigate them before any production rollout.

The earlier JVM and JS tests do not exercise a minified APK running real
WorkManager. Release runtime verification remains required. Sync-now
success can also be reported before the outbox is acknowledged; that
separate status bug remains open.
