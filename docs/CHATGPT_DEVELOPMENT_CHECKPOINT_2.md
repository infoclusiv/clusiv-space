# Checkpoint 2 — atomic journal replacement (awaiting local tests)

Windows validation of checkpoint 1: Kotlin compilation succeeded; 83/90 Android tests passed. Five crash/account tests failed; two tests timed out. Direct stack traces show the journal verification failed on the STASH_COMMITTED write, after the initial journal was written.

The new implementation explicitly requires atomic replacement using java.nio.file.Files.move on API 26+ (including the JVM test environment) and POSIX Os.rename on API 24–25. It stages and syncs bytes, closes the handle before replacement, and checks the bytes before and after the move. It retains legacy .bak recovery and never falls back to deleting the committed file before replacing it. Unsupported atomic moves fail closed. Unexpected exceptions in interruption tests are now propagated rather than masked by a generic assertion. A new regression test exercises repeated replacement and UTF-8 content.

This is a candidate fix based on the observed stack traces. It has not been compiled or executed here. The two timeouts may share this cause but must be retested. No production Firebase, APK installation, or signing changes. Remaining integrity blockers from checkpoint 1 are unchanged. Atomic rename and file sync are not a guarantee against every device or power-loss failure.

Run focused tests:
```powershell
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :app:testDebugUnitTest --tests "com.example.HardenedDataIntegrityRobolectricTest" --tests "com.example.AccountIsolationAndBackupRobolectricTest" --console=plain
```
Then run the full suite. Do not install until all release gates are met.
