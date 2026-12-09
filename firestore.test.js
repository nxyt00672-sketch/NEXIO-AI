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
const DAY_MS = 86_400_000;

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated users cannot read or write entitlements, codes, or clock_probes", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("entitlements").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("codes").doc("PROMO30").get());
  await assertFails(
    unauthDb.collection("entitlements").doc(ALICE_UID).set({
      email: "alice@example.com",
      plan: "pro",
      expiresAt: new Date(Date.now() + 30 * DAY_MS),
      deviceIds: ["dev1"],
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    unauthDb.collection("clock_probes").doc(ALICE_UID).set({
      serverNow: new Date(Date.now() - 1000),
    })
  );
});

test("User can read only their own entitlement doc and never list or read others", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection("entitlements").doc(ALICE_UID).set({
      email: "alice@example.com",
      plan: "pro",
      expiresAt: new Date(Date.now() + 30 * DAY_MS),
      deviceIds: ["dev1"],
    });
    await db.collection("entitlements").doc(BOB_UID).set({
      email: "bob@example.com",
      plan: "pro",
      expiresAt: new Date(Date.now() + 30 * DAY_MS),
      deviceIds: ["dev2"],
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("entitlements").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("entitlements").doc(BOB_UID).get());
  await assertFails(aliceDb.collection("entitlements").get());
  await assertFails(aliceDb.collection("codes").get());
});

test("User cannot write plan or expiresAt directly without redeeming a valid single-use code", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("entitlements").doc(ALICE_UID).set({
      email: "alice@example.com",
      plan: "pro",
      expiresAt: new Date(Date.now() + 365 * DAY_MS),
      deviceIds: ["dev1"],
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("entitlements").doc(ALICE_UID).set({
      email: "alice@example.com",
      plan: "pro",
      expiresAt: new Date(Date.now() + 30 * DAY_MS),
      deviceIds: ["dev1"],
      updatedAt: new Date(Date.now() - 5000),
    });
  });

  // Tampering expiresAt on existing doc fails
  await assertFails(
    aliceDb.collection("entitlements").doc(ALICE_UID).update({
      expiresAt: new Date(Date.now() + 999 * DAY_MS),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Syncing deviceIds up to 2 without altering plan/expiresAt succeeds
  await assertSucceeds(
    aliceDb.collection("entitlements").doc(ALICE_UID).update({
      deviceIds: ["dev1", "dev2"],
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Exceeding 2 devices fails
  await assertFails(
    aliceDb.collection("entitlements").doc(ALICE_UID).update({
      deviceIds: ["dev1", "dev2", "dev3"],
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Atomic transaction redeems single-use 30-day code once and rejects second use", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("codes").doc("NEXIO30A").set({
      durationDays: 30,
      usedBy: null,
      usedAt: null,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = Date.now();
  const expiresAt = new Date(now + 30 * DAY_MS);

  const batch = aliceDb.batch();
  batch.update(aliceDb.collection("codes").doc("NEXIO30A"), {
    usedBy: ALICE_UID,
    usedAt: new Date(now - 1000),
  });
  batch.set(aliceDb.collection("entitlements").doc(ALICE_UID), {
    email: "alice@example.com",
    plan: "pro",
    expiresAt,
    deviceIds: ["dev_alice_1"],
    lastCode: "NEXIO30A",
    updatedAt: new Date(now - 1000),
  });
  await assertSucceeds(batch.commit());

  // Second user (Bob) cannot reuse the already-redeemed code
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const reuseBatch = bobDb.batch();
  reuseBatch.update(bobDb.collection("codes").doc("NEXIO30A"), {
    usedBy: BOB_UID,
    usedAt: new Date(now - 500),
  });
  reuseBatch.set(bobDb.collection("entitlements").doc(BOB_UID), {
    email: "bob@example.com",
    plan: "pro",
    expiresAt: new Date(now + 30 * DAY_MS),
    deviceIds: ["dev_bob_1"],
    lastCode: "NEXIO30A",
    updatedAt: new Date(now - 500),
  });
  await assertFails(reuseBatch.commit());
});
