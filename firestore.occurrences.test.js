const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const fs = require("node:fs");
const path = require("node:path");

const rutDir = path.dirname(require.resolve("@firebase/rules-unit-testing"));
const firebaseCompat = require(require.resolve("firebase/compat/app", { paths: [rutDir] }));
require(require.resolve("firebase/compat/firestore", { paths: [rutDir] }));

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_occ_123";
const BOB_UID = "bob_occ_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function occurrenceIdentity(seriesCloudId, scheduledDueMillis) {
  const digest = crypto
    .createHash("sha256")
    .update(`${seriesCloudId}:${scheduledDueMillis}`, "utf8")
    .digest("hex");
  return `occ_${digest}`;
}

function validReminderPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    title: "Medicina diaria",
    description: "Tomar con agua",
    dateTimeMillis: Date.now() + 3600_000,
    completed: false,
    category: "Salud",
    recurrenceType: "ONCE",
    recurrenceDaysOfWeek: "",
    recurrenceDayOfMonth: 0,
    recurrenceTimes: "",
    type: "REMINDER",
    includeOnHolidays: true,
    playAlarmSound: false,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

class OccurrenceConflictError extends Error {
  constructor(transferId, seriesCloudId, message) {
    super(message);
    this.name = "OccurrenceConflictError";
    this.transferId = transferId;
    this.seriesCloudId = seriesCloudId;
  }
}

/**
 * Mirrors CloudSyncRepository.publishOccurrence CAS transaction against real Firestore emulator + rules.
 */
async function publishOccurrenceTransaction(db, firebase, uid, entry, occurrenceData) {
  const seriesRef = db.collection("users").doc(uid).collection("reminders").doc(entry.seriesCloudId);
  const occurrenceRef = db.collection("users").doc(uid).collection("reminders").doc(entry.id);

  await db.runTransaction(async (tx) => {
    const parent = await tx.get(seriesRef);
    const existing = entry.hasOccurrence ? await tx.get(occurrenceRef) : null;

    if (!parent.exists) {
      throw new OccurrenceConflictError(
        entry.id,
        entry.seriesCloudId,
        "La serie fue eliminada en otro dispositivo; la ocurrencia se conservó localmente."
      );
    }

    const parentData = parent.data();
    const parentDue = parentData.dateTimeMillis;
    if (typeof parentDue !== "number") {
      throw new OccurrenceConflictError(
        entry.id,
        entry.seriesCloudId,
        "La fecha de la serie en la nube no es válida; transferencia retenida localmente."
      );
    }

    if (existing && existing.exists && existing.data().recurrenceType !== "ONCE") {
      throw new OccurrenceConflictError(
        entry.id,
        entry.seriesCloudId,
        "Conflicto de identidad en la ocurrencia; transferencia retenida localmente."
      );
    }

    const serverNow = firebase.firestore.FieldValue.serverTimestamp();

    if (parentDue === entry.dueMillis) {
      const scheduleMatches =
        parentData.completed === false &&
        parentData.recurrenceType === entry.recurrenceType &&
        parentData.recurrenceDaysOfWeek === entry.recurrenceDaysOfWeek &&
        parentData.recurrenceDayOfMonth === entry.recurrenceDayOfMonth &&
        parentData.recurrenceTimes === entry.recurrenceTimes &&
        parentData.includeOnHolidays === entry.includeOnHolidays;

      if (!scheduleMatches) {
        throw new OccurrenceConflictError(
          entry.id,
          entry.seriesCloudId,
          "La serie cambió en la nube antes de publicar esta ocurrencia."
        );
      }

      if (entry.hasOccurrence && (!existing || !existing.exists)) {
        const toCreate = {
          userId: uid,
          title: occurrenceData.title,
          description: occurrenceData.description,
          dateTimeMillis: entry.dueMillis,
          completed: entry.completionOverride !== null && entry.completionOverride !== undefined
            ? entry.completionOverride
            : occurrenceData.completed,
          category: occurrenceData.category,
          recurrenceType: "ONCE",
          recurrenceDaysOfWeek: "",
          recurrenceDayOfMonth: 0,
          recurrenceTimes: "",
          type: occurrenceData.type,
          includeOnHolidays: entry.includeOnHolidays,
          playAlarmSound: occurrenceData.playAlarmSound,
          createdAt: serverNow,
          updatedAt: serverNow,
        };
        tx.set(occurrenceRef, toCreate);
      }

      tx.update(seriesRef, {
        dateTimeMillis: entry.nextMillis,
        updatedAt: serverNow,
      });
    } else {
      const alreadyAdvancedWithOccurrence =
        parentDue >= entry.nextMillis && (!entry.hasOccurrence || (existing && existing.exists));
      if (!alreadyAdvancedWithOccurrence) {
        throw new OccurrenceConflictError(
          entry.id,
          entry.seriesCloudId,
          "La fecha de la serie cambió concurrentemente en otro dispositivo."
        );
      }
    }

    if (existing && existing.exists && entry.completionOverride !== null && entry.completionOverride !== undefined) {
      tx.update(occurrenceRef, {
        completed: entry.completionOverride,
        updatedAt: serverNow,
      });
    }
  });
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("CAS publishOccurrence transaction creates deterministic occ_ document and advances series without completing it", async () => {
  const firebase = firebaseCompat;
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const remCol = aliceDb.collection("users").doc(ALICE_UID).collection("reminders");

  const due1 = Date.now() - 3600_000;
  const next1 = due1 + 86_400_000;
  const seriesId = "series_daily_meds";
  const occ1Id = occurrenceIdentity(seriesId, due1);

  assert.match(occ1Id, /^occ_[0-9a-f]{64}$/);

  await assertSucceeds(
    remCol.doc(seriesId).set(
      validReminderPayload(ALICE_UID, {
        dateTimeMillis: due1,
        recurrenceType: "DAILY",
        recurrenceTimes: "08:00",
        completed: false,
      })
    )
  );

  await assertSucceeds(
    publishOccurrenceTransaction(
      aliceDb,
      firebase,
      ALICE_UID,
      {
        id: occ1Id,
        seriesCloudId: seriesId,
        dueMillis: due1,
        nextMillis: next1,
        hasOccurrence: true,
        recurrenceType: "DAILY",
        recurrenceDaysOfWeek: "",
        recurrenceDayOfMonth: 0,
        recurrenceTimes: "08:00",
        includeOnHolidays: true,
        completionOverride: null,
      },
      {
        title: "Medicina diaria",
        description: "Tomar con agua",
        completed: false,
        category: "Salud",
        type: "REMINDER",
        playAlarmSound: false,
      }
    )
  );

  const seriesSnap = await remCol.doc(seriesId).get();
  const occSnap = await remCol.doc(occ1Id).get();

  assert.equal(seriesSnap.exists, true);
  assert.equal(seriesSnap.data().completed, false);
  assert.equal(seriesSnap.data().recurrenceType, "DAILY");
  assert.equal(seriesSnap.data().dateTimeMillis, next1);

  assert.equal(occSnap.exists, true);
  assert.equal(occSnap.data().completed, false);
  assert.equal(occSnap.data().recurrenceType, "ONCE");
  assert.equal(occSnap.data().dateTimeMillis, due1);
});

test("Offline multiple same-day recurrences + retry idempotency + Clusiv Space completion remain independent", async () => {
  const firebase = firebaseCompat;
  const aliceAndroid = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceDesktop = testEnv.authenticatedContext(ALICE_UID).firestore();

  const colAndroid = aliceAndroid.collection("users").doc(ALICE_UID).collection("reminders");
  const colDesktop = aliceDesktop.collection("users").doc(ALICE_UID).collection("reminders");

  const dueMorning = Date.now() - 43_200_000;
  const dueEvening = dueMorning + 36_000_000;
  const nextMorning = dueMorning + 86_400_000;
  const seriesId = "series_twice_daily";
  const occMorningId = occurrenceIdentity(seriesId, dueMorning);
  const occEveningId = occurrenceIdentity(seriesId, dueEvening);

  await colAndroid.doc(seriesId).set(
    validReminderPayload(ALICE_UID, {
      title: "Gotas",
      dateTimeMillis: dueMorning,
      recurrenceType: "DAILY",
      recurrenceTimes: "08:00,18:00",
    })
  );

  const entry1 = {
    id: occMorningId,
    seriesCloudId: seriesId,
    dueMillis: dueMorning,
    nextMillis: dueEvening,
    hasOccurrence: true,
    recurrenceType: "DAILY",
    recurrenceDaysOfWeek: "",
    recurrenceDayOfMonth: 0,
    recurrenceTimes: "08:00,18:00",
    includeOnHolidays: true,
    completionOverride: true, // User completed morning occurrence from notification while offline
  };
  const entry2 = {
    id: occEveningId,
    seriesCloudId: seriesId,
    dueMillis: dueEvening,
    nextMillis: nextMorning,
    hasOccurrence: true,
    recurrenceType: "DAILY",
    recurrenceDaysOfWeek: "",
    recurrenceDayOfMonth: 0,
    recurrenceTimes: "08:00,18:00",
    includeOnHolidays: true,
    completionOverride: null, // User left evening occurrence incomplete
  };
  const baseData = {
    title: "Gotas",
    description: "",
    completed: false,
    category: "Salud",
    type: "REMINDER",
    playAlarmSound: false,
  };

  // Publish queued offline backlog in order
  await publishOccurrenceTransaction(aliceAndroid, firebase, ALICE_UID, entry1, baseData);
  await publishOccurrenceTransaction(aliceAndroid, firebase, ALICE_UID, entry2, baseData);

  // Duplicate retry of entry1 must succeed idempotently without rolling series back or overwriting evening
  await publishOccurrenceTransaction(aliceAndroid, firebase, ALICE_UID, entry1, baseData);

  // Clusiv Space desktop marks evening occurrence completed without touching the series
  await assertSucceeds(
    colDesktop.doc(occEveningId).update({
      completed: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  const seriesSnap = await colAndroid.doc(seriesId).get();
  const occ1Snap = await colAndroid.doc(occMorningId).get();
  const occ2Snap = await colAndroid.doc(occEveningId).get();

  assert.equal(seriesSnap.data().dateTimeMillis, nextMorning);
  assert.equal(seriesSnap.data().completed, false);
  assert.equal(occ1Snap.data().completed, true);
  assert.equal(occ2Snap.data().completed, true);
});

test("Rejects CAS transaction when desktop deletes or edits series concurrently (zero resurrection/overwrite)", async () => {
  const firebase = firebaseCompat;
  const aliceAndroid = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceDesktop = testEnv.authenticatedContext(ALICE_UID).firestore();
  const colAndroid = aliceAndroid.collection("users").doc(ALICE_UID).collection("reminders");
  const colDesktop = aliceDesktop.collection("users").doc(ALICE_UID).collection("reminders");

  // Case 1: Desktop deletes series while Android tries to publish occurrence
  const dueDeleted = Date.now() - 7200_000;
  const seriesDeletedId = "series_deleted_on_pc";
  const occDeletedId = occurrenceIdentity(seriesDeletedId, dueDeleted);

  await colDesktop.doc(seriesDeletedId).set(
    validReminderPayload(ALICE_UID, {
      dateTimeMillis: dueDeleted,
      recurrenceType: "DAILY",
      recurrenceTimes: "09:00",
    })
  );
  await colDesktop.doc(seriesDeletedId).delete();

  await assert.rejects(
    () =>
      publishOccurrenceTransaction(
        aliceAndroid,
        firebase,
        ALICE_UID,
        {
          id: occDeletedId,
          seriesCloudId: seriesDeletedId,
          dueMillis: dueDeleted,
          nextMillis: dueDeleted + 86_400_000,
          hasOccurrence: true,
          recurrenceType: "DAILY",
          recurrenceDaysOfWeek: "",
          recurrenceDayOfMonth: 0,
          recurrenceTimes: "09:00",
          includeOnHolidays: true,
          completionOverride: null,
        },
        {
          title: "Medicina",
          description: "",
          completed: false,
          category: "Salud",
          type: "REMINDER",
          playAlarmSound: false,
        }
      ),
    (err) => err instanceof OccurrenceConflictError && err.transferId === occDeletedId
  );

  // Series was NOT resurrected, and occurrence was NOT written to cloud
  assert.equal((await colDesktop.doc(seriesDeletedId).get()).exists, false);
  assert.equal((await colDesktop.doc(occDeletedId).get()).exists, false);

  // Case 2: Desktop modifies schedule while Android holds outdated schedule
  const dueEdited = Date.now() - 3600_000;
  const seriesEditedId = "series_edited_on_pc";
  const occEditedId = occurrenceIdentity(seriesEditedId, dueEdited);

  await colDesktop.doc(seriesEditedId).set(
    validReminderPayload(ALICE_UID, {
      dateTimeMillis: dueEdited,
      recurrenceType: "DAILY",
      recurrenceTimes: "09:00",
    })
  );
  await colDesktop.doc(seriesEditedId).update({
    title: "Medicina (solo 11:00)",
    description: "",
    dateTimeMillis: dueEdited,
    completed: false,
    category: "Salud",
    recurrenceType: "DAILY",
    recurrenceDaysOfWeek: "",
    recurrenceDayOfMonth: 0,
    recurrenceTimes: "11:00",
    type: "REMINDER",
    includeOnHolidays: true,
    playAlarmSound: false,
    updatedAt: new Date(Date.now() - 100),
  });

  await assert.rejects(
    () =>
      publishOccurrenceTransaction(
        aliceAndroid,
        firebase,
        ALICE_UID,
        {
          id: occEditedId,
          seriesCloudId: seriesEditedId,
          dueMillis: dueEdited,
          nextMillis: dueEdited + 86_400_000,
          hasOccurrence: true,
          recurrenceType: "DAILY",
          recurrenceDaysOfWeek: "",
          recurrenceDayOfMonth: 0,
          recurrenceTimes: "09:00", // Stale schedule
          includeOnHolidays: true,
          completionOverride: null,
        },
        {
          title: "Medicina",
          description: "",
          completed: false,
          category: "Salud",
          type: "REMINDER",
          playAlarmSound: false,
        }
      ),
    (err) => err instanceof OccurrenceConflictError && err.transferId === occEditedId
  );

  // Desktop schedule edit stays intact
  assert.equal((await colDesktop.doc(seriesEditedId).get()).data().recurrenceTimes, "11:00");
  assert.equal((await colDesktop.doc(occEditedId).get()).exists, false);
});

test("Concurrent multi-client race between Desktop schedule update and Android CAS publish preserves consistency", async () => {
  const firebase = firebaseCompat;
  const aliceAndroid = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceDesktop = testEnv.authenticatedContext(ALICE_UID).firestore();
  const seriesId = "series_concurrent_race";
  const due = Date.now() - 1000;
  const occId = occurrenceIdentity(seriesId, due);

  await aliceDesktop.collection("users").doc(ALICE_UID).collection("reminders").doc(seriesId).set(
    validReminderPayload(ALICE_UID, {
      dateTimeMillis: due,
      recurrenceType: "DAILY",
      recurrenceTimes: "10:00",
    })
  );

  const [publishRes, desktopRes] = await Promise.allSettled([
    publishOccurrenceTransaction(
      aliceAndroid,
      firebase,
      ALICE_UID,
      {
        id: occId,
        seriesCloudId: seriesId,
        dueMillis: due,
        nextMillis: due + 86_400_000,
        hasOccurrence: true,
        recurrenceType: "DAILY",
        recurrenceDaysOfWeek: "",
        recurrenceDayOfMonth: 0,
        recurrenceTimes: "10:00",
        includeOnHolidays: true,
        completionOverride: null,
      },
      {
        title: "Race",
        description: "",
        completed: false,
        category: "Salud",
        type: "REMINDER",
        playAlarmSound: false,
      }
    ),
    aliceDesktop.collection("users").doc(ALICE_UID).collection("reminders").doc(seriesId).update({
      completed: true,
      dateTimeMillis: due,
      updatedAt: new Date(Date.now() - 100),
    }),
  ]);

  assert.equal(desktopRes.status, "fulfilled");
  const finalSeries = (
    await aliceDesktop.collection("users").doc(ALICE_UID).collection("reminders").doc(seriesId).get()
  ).data();
  const finalOcc = await aliceDesktop.collection("users").doc(ALICE_UID).collection("reminders").doc(occId).get();

  if (publishRes.status === "fulfilled") {
    // Android CAS committed before desktop or saw consistent state
    assert.equal(finalOcc.exists, true);
  } else {
    // Desktop committed completed:true first -> Android detected conflict & did NOT create occurrence
    assert.equal(publishRes.reason instanceof OccurrenceConflictError, true);
    assert.equal(finalOcc.exists, false);
    assert.equal(finalSeries.completed, true);
  }
});

test("Offline client network drop + reconnect flushes pending completion update to emulator", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const remCol = aliceDb.collection("users").doc(ALICE_UID).collection("reminders");
  const docId = occurrenceIdentity("series_offline", 1760000000000);

  await assertSucceeds(
    remCol.doc(docId).set(
      validReminderPayload(ALICE_UID, {
        title: "Ocurrencia offline",
        completed: false,
      })
    )
  );

  await aliceDb.disableNetwork();
  const pendingWrite = remCol.doc(docId).update({
    completed: true,
    updatedAt: new Date(Date.now() - 50),
  });
  await aliceDb.enableNetwork();
  await assertSucceeds(pendingWrite);

  const serverSnap = await remCol.doc(docId).get({ source: "server" });
  assert.equal(serverSnap.data().completed, true);
});

test("Account switching / cross-user isolation is enforced by Firestore rules on occurrence transactions", async () => {
  const firebase = firebaseCompat;
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const due = Date.now() - 1000;
  const seriesId = "alice_private_series";
  const occId = occurrenceIdentity(seriesId, due);

  await aliceDb.collection("users").doc(ALICE_UID).collection("reminders").doc(seriesId).set(
    validReminderPayload(ALICE_UID, {
      dateTimeMillis: due,
      recurrenceType: "DAILY",
      recurrenceTimes: "07:00",
    })
  );

  // Bob attempting to publish occurrence under Alice's path OR with Bob's UID under Alice's path must fail
  await assertFails(
    publishOccurrenceTransaction(
      bobDb,
      firebase,
      ALICE_UID,
      {
        id: occId,
        seriesCloudId: seriesId,
        dueMillis: due,
        nextMillis: due + 86_400_000,
        hasOccurrence: true,
        recurrenceType: "DAILY",
        recurrenceDaysOfWeek: "",
        recurrenceDayOfMonth: 0,
        recurrenceTimes: "07:00",
        includeOnHolidays: true,
        completionOverride: null,
      },
      {
        title: "Hijack",
        description: "",
        completed: false,
        category: "General",
        type: "REMINDER",
        playAlarmSound: false,
      }
    )
  );

  // Bob writing Alice's doc with userId=ALICE_UID under Bob's path is also rejected by rules
  await assertFails(
    bobDb
      .collection("users")
      .doc(BOB_UID)
      .collection("reminders")
      .doc(occId)
      .set(validReminderPayload(ALICE_UID))
  );
});
