const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

for (const preference of ["categoryPauses", "categoryCatalog"])
test(`Only the owner can read and update ${preference}`, async () => {
  const ref = uid => testEnv.authenticatedContext(uid).firestore()
    .doc(`users/${ALICE_UID}/preferences/${preference}`);
  const owner = ref(ALICE_UID), other = ref(BOB_UID);
  await assertSucceeds(owner.set({ names: ["Home"] }));
  await assertSucceeds(owner.get());
  await assertFails(other.get());
  await assertFails(other.set({ names: [] }));
  await assertFails(owner.set({ names: "Home" }));
  await assertSucceeds(owner.set({ names: [] }));
});

test("Map notes are private and scoped by account", async () => {
  const notes = uid => testEnv.authenticatedContext(uid).firestore().collection(`users/${ALICE_UID}/mapNotes`);
  const owner = notes(ALICE_UID), other = notes(BOB_UID);
  const part = {revision:1,count:1,payload:"{}"};
  await assertSucceeds(owner.doc("car_0").set(part));
  await assertSucceeds(owner.get());
  await assertFails(other.get());
  await assertFails(other.doc("car_0").set(part));
  await assertFails(other.doc("car_0").delete());
  await assertFails(owner.doc("car_0").set({...part,count:41}));
  await assertSucceeds(owner.doc("car_0").delete());
});

test("Projects only accept tasks belonging to the same account and category", async () => {
  const db = uid => testEnv.authenticatedContext(uid).firestore();
  const path = `users/${ALICE_UID}/projects/p1`;
  const project = db(ALICE_UID).doc(path);
  const task = db(ALICE_UID).doc(`users/${ALICE_UID}/reminders/t1`);
  await assertFails(project.set({category:"General", name:""}));
  await assertSucceeds(project.set({category:"General", name:"Analytics"}));
  await assertFails(db(BOB_UID).doc(path).get());
  await assertFails(db(BOB_UID).doc(path).update({name:"Other"}));
  await assertFails(task.set(validReminderPayload(ALICE_UID,{projectId:"p1"})));
  await assertFails(task.set(validReminderPayload(ALICE_UID,{projectId:"p1",type:"TASK",category:"Other"})));
  await assertSucceeds(task.set(validReminderPayload(ALICE_UID,{projectId:"p1",type:"TASK"})));
  await assertFails(task.update({projectId:"missing"}));
  await assertSucceeds(task.update({completed:true}));
  await assertSucceeds(task.update({projectId:""}));
});

function validReminderPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    title: "Pagar servicios",
    description: "Revisar factura de energía",
    dateTimeMillis: Date.now() + 3600_000,
    completed: false,
    category: "General",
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

function validNotePayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    title: "Lista de mercado",
    content: "Café, pan y frutas",
    category: "Personal",
    createdAtMillis: Date.now() - 5000,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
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

test("Unauthenticated user cannot read or write reminders or notes", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("reminders").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("reminders")
      .doc("rem_1")
      .set(validReminderPayload(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("notes").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("notes")
      .doc("note_1")
      .set(validNotePayload(ALICE_UID))
  );
});

test("Owner can create, list, get, partially update, fully update, and delete reminders", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const col = aliceDb.collection("users").doc(ALICE_UID).collection("reminders");

  await assertSucceeds(col.doc("rem-1").set(validReminderPayload(ALICE_UID)));
  await assertSucceeds(col.get());
  await assertSucceeds(col.doc("rem-1").get());

  // Partial completion toggle update
  await assertSucceeds(
    col.doc("rem-1").update({
      completed: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Full edit update (preserving immutable userId & createdAt)
  await assertSucceeds(
    col.doc("rem-1").update({
      title: "Pagar internet",
      description: "Actualizado desde PC",
      dateTimeMillis: Date.now() + 7200_000,
      completed: false,
      category: "Trabajo",
      recurrenceType: "MONTHLY",
      recurrenceDaysOfWeek: "",
      recurrenceDayOfMonth: 15,
      recurrenceTimes: "09:00",
      type: "TASK",
      includeOnHolidays: false,
      playAlarmSound: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  await assertSucceeds(col.doc("rem-1").delete());
});

test("Owner can create, list, get, update, and delete notes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const col = aliceDb.collection("users").doc(ALICE_UID).collection("notes");

  await assertSucceeds(col.doc("note-1").set(validNotePayload(ALICE_UID)));
  await assertSucceeds(col.get());
  await assertSucceeds(col.doc("note-1").get());

  await assertSucceeds(
    col.doc("note-1").update({
      title: "Lista actualizada",
      content: "Café, pan, frutas y leche",
      category: "Hogar",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  await assertSucceeds(col.doc("note-1").delete());
});

test("Cross-user access to reminders, notes, and user root is denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const bobRoot = context.firestore().collection("users").doc(BOB_UID);
    await bobRoot
      .collection("reminders")
      .doc("bob_rem")
      .set(validReminderPayload(BOB_UID));
    await bobRoot
      .collection("notes")
      .doc("bob_note")
      .set(validNotePayload(BOB_UID));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobRef = aliceDb.collection("users").doc(BOB_UID);

  await assertFails(bobRef.collection("reminders").get());
  await assertFails(bobRef.collection("reminders").doc("bob_rem").get());
  await assertFails(
    bobRef.collection("reminders").doc("bob_rem").update({ completed: true })
  );
  await assertFails(bobRef.collection("reminders").doc("bob_rem").delete());

  await assertFails(bobRef.collection("notes").get());
  await assertFails(bobRef.collection("notes").doc("bob_note").get());
  await assertFails(
    bobRef.collection("notes").doc("bob_note").update({ title: "Hijacked" })
  );
  await assertFails(bobRef.collection("notes").doc("bob_note").delete());

  // User root doc itself is locked
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({ role: "admin" })
  );
});

test("Rejects @DocumentId id field, ghost fields, invalid enums, oversized strings, and tampered timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const remCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("reminders");
  const noteCol = aliceDb.collection("users").doc(ALICE_UID).collection("notes");

  // @DocumentId `id` field inside body must be rejected
  await assertFails(
    remCol.doc("rem-id-trap").set(validReminderPayload(ALICE_UID, { id: "rem-id-trap" }))
  );

  // Ghost field must be rejected
  await assertFails(
    remCol.doc("rem-ghost").set(validReminderPayload(ALICE_UID, { isAdmin: true }))
  );

  // Invalid enum
  await assertFails(
    remCol
      .doc("rem-enum")
      .set(validReminderPayload(ALICE_UID, { recurrenceType: "HOURLY" }))
  );

  // Empty title rejected
  await assertFails(
    remCol.doc("rem-empty").set(validReminderPayload(ALICE_UID, { title: "" }))
  );

  // Future tampered createdAt timestamp rejected
  await assertFails(
    remCol
      .doc("rem-future")
      .set(
        validReminderPayload(ALICE_UID, {
          createdAt: new Date(Date.now() + 60_000),
        })
      )
  );

  // Immutable createdAt mutation on update rejected
  await assertSucceeds(remCol.doc("rem-ok").set(validReminderPayload(ALICE_UID)));
  await assertFails(
    remCol.doc("rem-ok").update({
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Oversized note content rejected
  await assertFails(
    noteCol
      .doc("note-huge")
      .set(validNotePayload(ALICE_UID, { content: "x".repeat(10001) }))
  );
});
