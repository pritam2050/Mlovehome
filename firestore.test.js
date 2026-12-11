const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_owner_123";
const FAMILY_UID = "family_member_789";
const BOB_UID = "bob_other_456";
const ADMIN_EMAIL = "pritammahapatra2050@gmail.com";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated user cannot read rooms, devices, endpoints, or users, and cannot list phone_lookup", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("phone_lookup").doc("+919876543210").set({
      email: "alice@example.com",
      uid: ALICE_UID,
      createdAt: new Date(),
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("rooms").get());
  await assertFails(unauthDb.collection("devices").get());
  await assertFails(unauthDb.collection("endpoints").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  // Scraping phone_lookup collection is blocked, while single-doc get works for login resolution
  await assertFails(unauthDb.collection("phone_lookup").get());
  await assertSucceeds(unauthDb.collection("phone_lookup").doc("+919876543210").get());
});

test("User cannot self-assign admin role or hijack another homeId during user creation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true }).firestore();
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      email: "alice@example.com",
      role: "ADMIN",
      homeId: ALICE_UID,
      isActive: true,
      createdAt: new Date(),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      email: "alice@example.com",
      role: "OWNER",
      homeId: BOB_UID,
      isActive: true,
      createdAt: new Date(),
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      firstName: "Alice",
      lastName: "Owner",
      email: "alice@example.com",
      role: "OWNER",
      homeId: ALICE_UID,
      isActive: true,
      addedBy: "",
      createdAt: new Date(),
    })
  );
});

test("User cannot inject ghost fields (Shadow Update Test)", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("rooms").doc("room_1").set({
      name: "Living Room",
      icon: "weekend",
      userId: ALICE_UID,
      homeId: ALICE_UID,
      createdAt: new Date(),
      isVerified: true,
    })
  );
});

test("Owner can provision Family Member atomically, share all rooms/devices/relays, and revoke access instantly", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com" }).firestore();
  const familyDb = testEnv.authenticatedContext(FAMILY_UID, { email: "member@example.com" }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, { email: "bob@example.com" }).firestore();
  const now = new Date();

  // 1. Alice creates her Owner profile and a Room + Device + Endpoint scoped to homeId = ALICE_UID
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      firstName: "Alice",
      lastName: "Home",
      email: "alice@example.com",
      role: "OWNER",
      homeId: ALICE_UID,
      isActive: true,
      addedBy: "",
      createdAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_living").set({
      name: "Living Room",
      icon: "weekend",
      userId: ALICE_UID,
      homeId: ALICE_UID,
      createdAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("devices").doc("node_01").set({
      roomId: "room_living",
      userId: ALICE_UID,
      homeId: ALICE_UID,
      name: "Living Room Hub",
      macAddress: "AA:BB:CC:DD:EE:01",
      boardType: "ESP32",
      status: "online",
      createdAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("endpoints").doc("ep_d1").set({
      deviceId: "node_01",
      userId: ALICE_UID,
      homeId: ALICE_UID,
      name: "Ceiling Light",
      type: "5v_relay",
      pin: "D1",
      relayState: false,
      analogValue: 0,
      createdAt: now,
    })
  );

  // 2. Alice atomically provisions Family Member + phone_lookup in a WriteBatch
  const addBatch = aliceDb.batch();
  addBatch.set(aliceDb.collection("users").doc(FAMILY_UID), {
    uid: FAMILY_UID,
    firstName: "Sam",
    lastName: "Family",
    displayName: "Sam Family",
    email: "member@example.com",
    phoneNumber: "+919988776655",
    phoneVerified: false,
    role: "FAMILY_MEMBER",
    homeId: ALICE_UID,
    isActive: true,
    addedBy: ALICE_UID,
    createdAt: now,
    updatedAt: now,
  });
  addBatch.set(aliceDb.collection("phone_lookup").doc("+919988776655"), {
    email: "member@example.com",
    uid: FAMILY_UID,
    createdAt: now,
    updatedAt: now,
  });
  await assertSucceeds(addBatch.commit());

  // 3. Alice can list her own family members; Bob cannot list Alice's family members
  await assertSucceeds(
    aliceDb.collection("users")
      .where("homeId", "==", ALICE_UID)
      .where("role", "==", "FAMILY_MEMBER")
      .get()
  );
  await assertFails(
    bobDb.collection("users")
      .where("homeId", "==", ALICE_UID)
      .where("role", "==", "FAMILY_MEMBER")
      .get()
  );

  // 4. Active Family Member automatically sees and controls all rooms, devices, and relays in ALICE_UID's home
  await assertSucceeds(familyDb.collection("rooms").where("homeId", "==", ALICE_UID).get());
  await assertSucceeds(familyDb.collection("devices").where("homeId", "==", ALICE_UID).get());
  await assertSucceeds(familyDb.collection("endpoints").where("homeId", "==", ALICE_UID).get());
  // Atomic WriteBatch toggle updates BOTH endpoints/{id} and devices/{id}.relays.R1
  const toggleBatch = familyDb.batch();
  toggleBatch.update(familyDb.collection("endpoints").doc("ep_d1"), {
    relayState: true,
    updatedAt: new Date(),
  });
  toggleBatch.update(familyDb.collection("devices").doc("node_01"), {
    "relays.R1": true,
    updatedAt: new Date(),
  });
  await assertSucceeds(toggleBatch.commit());
  await assertSucceeds(
    familyDb.collection("rooms").doc("room_bedroom").set({
      name: "Bedroom",
      icon: "bed",
      userId: FAMILY_UID,
      homeId: ALICE_UID,
      createdAt: new Date(),
    })
  );

  // 5. Family Member can update own First/Last Name, but CANNOT escalate role or alter homeId/isActive
  await assertSucceeds(
    familyDb.collection("users").doc(FAMILY_UID).update({
      firstName: "Samuel",
      displayName: "Samuel Family",
      updatedAt: new Date(),
    })
  );
  await assertFails(
    familyDb.collection("users").doc(FAMILY_UID).update({
      role: "OWNER",
      updatedAt: new Date(),
    })
  );
  await assertFails(
    familyDb.collection("users").doc(FAMILY_UID).update({
      homeId: BOB_UID,
      updatedAt: new Date(),
    })
  );

  // 6. Bob (cross-home) is denied listing/writing Alice's shared home (single-doc device get allowed for ESP32 REST polling)
  await assertFails(bobDb.collection("rooms").doc("room_living").get());
  await assertFails(bobDb.collection("devices").where("homeId", "==", ALICE_UID).get());
  await assertFails(bobDb.collection("devices").doc("node_01").update({ "relays.R1": false, updatedAt: new Date() }));
  await assertFails(bobDb.collection("endpoints").doc("ep_d1").update({ relayState: false, updatedAt: new Date() }));

  // 7. Alice suspends Family Member (isActive = false) -> instant lockout on rooms/devices/endpoints
  await assertSucceeds(
    aliceDb.collection("users").doc(FAMILY_UID).update({
      isActive: false,
      updatedAt: new Date(),
    })
  );
  await assertFails(familyDb.collection("rooms").where("homeId", "==", ALICE_UID).get());
  await assertFails(familyDb.collection("devices").where("homeId", "==", ALICE_UID).get());
  await assertFails(familyDb.collection("devices").doc("node_01").update({ "relays.R1": false, updatedAt: new Date() }));
  await assertFails(familyDb.collection("endpoints").doc("ep_d1").update({ relayState: false, updatedAt: new Date() }));
  // Suspended member can still read their own user doc so the app's live session guard signs them out
  await assertSucceeds(familyDb.collection("users").doc(FAMILY_UID).get());

  // 8. Alice removes Family Member & deletes phone_lookup in a single WriteBatch
  const removeBatch = aliceDb.batch();
  removeBatch.update(aliceDb.collection("users").doc(FAMILY_UID), {
    isActive: false,
    homeId: "",
    updatedAt: new Date(),
  });
  removeBatch.delete(aliceDb.collection("phone_lookup").doc("+919988776655"));
  await assertSucceeds(removeBatch.commit());
});

test("Legacy owner documents without role/homeId/isActive can auto-heal via merge and backfill rooms", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const now = new Date();
    await db.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      email: "alice@example.com",
      createdAt: now,
    });
    await db.collection("rooms").doc("legacy_room").set({
      name: "Legacy Kitchen",
      icon: "kitchen",
      userId: ALICE_UID,
      createdAt: now,
    });
    await db.collection("devices").doc("legacy_node").set({
      roomId: "legacy_room",
      userId: ALICE_UID,
      homeId: ALICE_UID,
      name: "Legacy ESP32",
      macAddress: "AA:BB:CC:DD:EE:02",
      boardType: "ESP32",
      status: "online",
      relays: { R1: true },
      createdAt: now,
    });
  });

  // ESP32 REST pollDevices() single-doc get works without Firebase Auth
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertSucceeds(unauthDb.collection("devices").doc("legacy_node").get());
  await assertFails(unauthDb.collection("devices").doc("legacy_node").update({ "relays.R1": false }));

  // Owner auto-heal backfills role = OWNER, homeId = uid, isActive = true via merge
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com" }).firestore();
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(
      {
        uid: ALICE_UID,
        email: "alice@example.com",
        role: "OWNER",
        homeId: ALICE_UID,
        isActive: true,
        addedBy: "",
        updatedAt: new Date(),
      },
      { merge: true }
    )
  );
  await assertSucceeds(aliceDb.collection("rooms").where("userId", "==", ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("rooms").doc("legacy_room").update({
      homeId: ALICE_UID,
      updatedAt: new Date(),
    })
  );
});

test("Email Spoofing Test: unverified admin email is rejected", async () => {
  const spoofedAdminDb = testEnv
    .authenticatedContext("spoof_uid", {
      email: ADMIN_EMAIL,
      email_verified: false,
    })
    .firestore();

  await assertFails(spoofedAdminDb.collection("admin_notifications").get());

  const verifiedAdminDb = testEnv
    .authenticatedContext("admin_uid", {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  await assertSucceeds(verifiedAdminDb.collection("admin_notifications").get());
});
