const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_nuafala";
const ADMIN_EMAIL = "nuafala2@gmail.com";
const ALICE_UID = "alice_uid_1";
const BOB_UID = "bob_uid_2";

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

function adminContext() {
  return testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  });
}

test("Unauthenticated user: cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").get());
  await assertFails(unauthDb.collection("vpn_servers").get());
  await assertFails(unauthDb.collection("system_settings").doc("global").get());
  await assertFails(unauthDb.collection("audit_logs").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      accountStatus: "PENDING",
      role: "USER",
      bandwidthLimitMbPerDay: 0,
      bytesUsedTotal: 0,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("User registration: valid PENDING USER succeeds; privilege/IP escalation fails", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();
  const ts = new Date(Date.now() - 2000);

  // Valid initial registration
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice K",
      accountStatus: "PENDING",
      role: "USER",
      bandwidthLimitMbPerDay: 0,
      bytesUsedTotal: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Cannot self-promote to ADMIN or ACTIVE or self-assign IP
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      role: "ADMIN",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      accountStatus: "ACTIVE",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      assignedIp: "10.20.0.2",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Can update allowed profile fields
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      preferredNetwork: "SAFARICOM",
      bytesUsedTotal: 1024,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Shadow ghost field attack fails
  await assertFails(
    aliceDb.collection("users").doc("ghost_user").set({
      userId: "ghost_user",
      email: "ghost@example.com",
      displayName: "Ghost",
      accountStatus: "PENDING",
      role: "USER",
      bandwidthLimitMbPerDay: 0,
      bytesUsedTotal: 0,
      isVerified: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("Email spoofing test: unverified admin email is rejected", async () => {
  const spoofDb = testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();
  await assertFails(spoofDb.collection("users").get());
  await assertFails(spoofDb.collection("audit_logs").get());
});

test("Cross-user isolation: Bob cannot read or write Alice's user doc, devices, or connection logs", async () => {
  const ts = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      accountStatus: "ACTIVE",
      role: "USER",
      assignedIp: "10.20.0.2",
      bandwidthLimitMbPerDay: 0,
      bytesUsedTotal: 0,
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("users").doc(ALICE_UID).collection("devices").doc("dev_1").set({
      userId: ALICE_UID,
      deviceName: "Pixel 8",
      publicKey: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
      assignedIp: "10.20.0.2",
      serverId: "home_primary",
      peerStatus: "ACTIVE",
      rxBytes: 0,
      txBytes: 0,
      createdAt: ts,
      updatedAt: ts,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("connection_logs").get());

  // Alice can read her own subcollections and scoped query
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("users").where("userId", "==", ALICE_UID).get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("devices").get());
});

test("Device peer provisioning & revocation: client registers key only; admin provisions IP & revokes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const admDb = adminContext().firestore();
  const ts = new Date(Date.now() - 4000);

  // Client registers device with PENDING_PROVISION and no assignedIp
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_a").set({
      userId: ALICE_UID,
      deviceName: "Galaxy S24",
      publicKey: "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
      serverId: "home_primary",
      peerStatus: "PENDING_PROVISION",
      rxBytes: 0,
      txBytes: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Client cannot self-activate or assign IP
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_a").update({
      peerStatus: "ACTIVE",
      assignedIp: "10.20.0.2",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Admin can provision IP and activate peer
  await assertSucceeds(
    admDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_a").update({
      peerStatus: "ACTIVE",
      assignedIp: "10.20.0.2",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Admin can revoke peer
  await assertSucceeds(
    admDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_a").update({
      peerStatus: "REVOKED",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("VPN server list query: only approved users in allowedUserIds can query servers", async () => {
  const admDb = adminContext().firestore();
  const ts = new Date(Date.now() - 3000);

  await assertSucceeds(
    admDb.collection("vpn_servers").doc("home_primary").set({
      ownerId: ADMIN_UID,
      name: "Home Fiber Gateway",
      region: "Nairobi Home",
      endpointHost: "vpn.example.org",
      listenPort: 51820,
      serverPublicKey: "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC=",
      dnsServers: "1.1.1.1, 9.9.9.9",
      mtu: 1280,
      subnetCidr: "10.20.0.0/24",
      serverStatus: "ONLINE",
      reachabilityNote: "Port 51820/UDP forwarded",
      activePeersCount: 1,
      maxPeers: 10,
      allowedUserIds: [ADMIN_UID, ALICE_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Filtered query matching allowedUserIds succeeds for Alice
  await assertSucceeds(
    aliceDb.collection("vpn_servers").where("allowedUserIds", "array-contains", ALICE_UID).get()
  );

  // Unfiltered query or unauthorized user fails
  await assertFails(aliceDb.collection("vpn_servers").get());
  await assertFails(bobDb.collection("vpn_servers").doc("home_primary").get());
  await assertFails(
    bobDb.collection("vpn_servers").where("allowedUserIds", "array-contains", ALICE_UID).get()
  );
});

test("Audit logs and future timestamps: immutable audit logs and rejects future dates", async () => {
  const admDb = adminContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = new Date(Date.now() - 1000);

  await assertSucceeds(
    admDb.collection("audit_logs").doc("audit_1").set({
      actorUid: ADMIN_UID,
      actorEmail: ADMIN_EMAIL,
      action: "PROVISION_PEER",
      targetUserId: ALICE_UID,
      details: "Assigned 10.20.0.2 to dev_a",
      createdAt: ts,
    })
  );

  // Audit logs cannot be updated or deleted even by admin
  await assertFails(admDb.collection("audit_logs").doc("audit_1").update({ details: "tampered" }));
  await assertFails(admDb.collection("audit_logs").doc("audit_1").delete());
  await assertFails(aliceDb.collection("audit_logs").get());

  // Future timestamp rejected
  await assertFails(
    admDb.collection("audit_logs").doc("audit_future").set({
      actorUid: ADMIN_UID,
      actorEmail: ADMIN_EMAIL,
      action: "PROVISION_PEER",
      targetUserId: ALICE_UID,
      details: "Future timestamp attack",
      createdAt: new Date(Date.now() + 60000),
    })
  );
});

test("Configured admins (caithrocky4 and vilerocky) have admin access and can lock public signup", async () => {
  const caithDb = testEnv.authenticatedContext("caith_uid", {
    email: "caithrocky4@gmail.com",
    email_verified: true,
  }).firestore();
  const vileDb = testEnv.authenticatedContext("vile_uid", {
    email: "vilerocky@gmail.com",
    email_verified: true,
  }).firestore();
  const ts = new Date(Date.now() - 1000);

  await assertSucceeds(
    caithDb.collection("system_settings").doc("global").set({
      maxUsers: 10,
      subnetCidr: "10.20.0.0/24",
      serverVpnIp: "10.20.0.1",
      defaultListenPort: 51820,
      defaultDns: "1.1.1.1, 9.9.9.9",
      allowPublicSignup: false,
      internetReleased: true,
      releasedByEmail: "caithrocky4@gmail.com",
      updatedAt: ts,
    })
  );

  await assertSucceeds(vileDb.collection("users").get());
  await assertSucceeds(
    vileDb.collection("system_settings").doc("global").update({
      internetReleased: false,
      releasedByEmail: "vilerocky@gmail.com",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // When allowPublicSignup is false, non-admin self-registration is blocked and non-admins cannot toggle internetReleased
  const strangerDb = testEnv.authenticatedContext("stranger_uid", {
    email: "stranger@example.com",
    email_verified: true,
  }).firestore();
  await assertFails(
    strangerDb.collection("system_settings").doc("global").update({
      internetReleased: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(
    strangerDb.collection("users").doc("stranger_uid").set({
      userId: "stranger_uid",
      email: "stranger@example.com",
      displayName: "Stranger",
      accountStatus: "PENDING",
      role: "USER",
      bandwidthLimitMbPerDay: 0,
      bytesUsedTotal: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});
