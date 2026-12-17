import { createHash, randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import test, { after, before, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { fileURLToPath } from "node:url";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from "@firebase/rules-unit-testing";

const __dirname = dirname(fileURLToPath(import.meta.url));
const PROJECT_ID = "payhook-shared-20261203";
const RULES_PATH = resolve(__dirname, "../database.rules.json");

let testEnv;

function sha256Hex(raw) {
  return createHash("sha256").update(raw, "utf8").digest("hex");
}

function makeInvitation(ownerUid, overrides = {}) {
  const now = Date.now();
  const rawToken = `PHK-${randomBytes(17).toString("hex").toUpperCase()}`;
  const tokenHash = sha256Hex(rawToken);
  return {
    tokenHash,
    invitation: {
      tokenHash,
      ownerUid,
      deviceId: "DEV-COUNTER1",
      deviceName: "Counter 1",
      role: "RELAY",
      status: "ACTIVE",
      createdAt: now,
      expiresAt: now + 5 * 60 * 1000,
      ...overrides,
    },
    lookup: {
      ownerUid,
      expiresAt: overrides.expiresAt ?? (now + 5 * 60 * 1000),
    },
  };
}

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    database: {
      rules: readFileSync(RULES_PATH, "utf8"),
      host: "127.0.0.1",
      port: 9000,
    },
  });
});

beforeEach(async () => {
  await testEnv.clearDatabase();
});

after(async () => {
  await testEnv.cleanup();
});

test("1. Unauthenticated invitation reads are denied but update metadata is public read-only", async () => {
  const unauth = testEnv.unauthenticatedContext().database();
  const { tokenHash, invitation, lookup } = makeInvitation("owner1");

  await assertFails(
    unauth.ref(`ecosystems/owner1/invitations/${tokenHash}`).set(invitation)
  );
  await assertFails(
    unauth.ref(`invitation_lookup/${tokenHash}`).set(lookup)
  );
  await assertFails(unauth.ref("ecosystems/owner1/transactions").get());
  await assertSucceeds(unauth.ref("app_config/update").get());
  await assertFails(unauth.ref("app_config/update").set({ latestVersionCode: 2 }));
});

test("2. Authenticated owner creates invitation and lookup entry", async () => {
  const owner = testEnv.authenticatedContext("owner1", {
    firebase: { sign_in_provider: "password" },
  }).database();
  const { tokenHash, invitation, lookup } = makeInvitation("owner1");

  await assertSucceeds(
    owner.ref().update({
      [`ecosystems/owner1/invitations/${tokenHash}`]: invitation,
      [`invitation_lookup/${tokenHash}`]: lookup,
      [`ecosystems/owner1/devices/${invitation.deviceId}`]: {
        deviceId: invitation.deviceId,
        deviceName: invitation.deviceName,
        model: "Pending pairing",
        role: invitation.role,
        status: "PENDING",
        ownerUid: "owner1",
        invitationTokenHash: tokenHash,
        expiresAt: invitation.expiresAt,
        createdAt: invitation.createdAt,
      },
    })
  );

  // Anonymous or another owner cannot create an invitation under owner1
  const anon = testEnv.authenticatedContext("owner1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();
  const second = makeInvitation("owner1", { deviceId: "DEV-2" });
  await assertFails(
    anon.ref(`ecosystems/owner1/invitations/${second.tokenHash}`).set(second.invitation)
  );
  await assertFails(
    anon.ref(`invitation_lookup/${second.tokenHash}`).set(second.lookup)
  );
});

test("3. Joining user claims valid invitation and registers authorized member and device", async () => {
  const { tokenHash, invitation, lookup } = makeInvitation("owner1", { role: "RELAY" });
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    await db.ref(`ecosystems/owner1/invitations/${tokenHash}`).set(invitation);
    await db.ref(`invitation_lookup/${tokenHash}`).set(lookup);
    await db.ref(`ecosystems/owner1/devices/${invitation.deviceId}`).set({
      deviceId: invitation.deviceId,
      deviceName: invitation.deviceName,
      model: "Pending pairing",
      role: "RELAY",
      status: "PENDING",
      ownerUid: "owner1",
      invitationTokenHash: tokenHash,
      createdAt: invitation.createdAt,
    });
  });

  const joiner = testEnv.authenticatedContext("joiner1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();

  // Can look up owner via known SHA-256 hash, cannot list parent lookup or invitations
  await assertFails(joiner.ref("invitation_lookup").get());
  await assertFails(joiner.ref("ecosystems/owner1/invitations").get());
  const lookupSnap = await assertSucceeds(joiner.ref(`invitation_lookup/${tokenHash}`).get());
  assert.equal(lookupSnap.val().ownerUid, "owner1");

  // Step A: Claim invitation
  await assertSucceeds(
    joiner.ref(`ecosystems/owner1/invitations/${tokenHash}`).update({
      status: "CLAIMED",
      claimedBy: "joiner1",
      claimedAt: Date.now(),
    })
  );

  // Step B: Register member & device matching invitation
  await assertSucceeds(
    joiner.ref().update({
      ["ecosystems/owner1/members/joiner1"]: {
        uid: "joiner1",
        ownerUid: "owner1",
        role: "RELAY",
        status: "ONLINE",
        deviceId: invitation.deviceId,
        invitationTokenHash: tokenHash,
        joinedAt: Date.now(),
      },
      [`ecosystems/owner1/devices/${invitation.deviceId}`]: {
        deviceId: invitation.deviceId,
        deviceName: "Front Desk",
        model: "Pixel 8",
        role: "RELAY",
        status: "ONLINE",
        authUid: "joiner1",
        ownerUid: "owner1",
        invitationTokenHash: tokenHash,
        createdAt: invitation.createdAt,
        lastSeenAt: Date.now(),
      },
    })
  );
});

test("4. Different user cannot claim or read an already consumed invitation", async () => {
  const { tokenHash, invitation } = makeInvitation("owner1");
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.database().ref(`ecosystems/owner1/invitations/${tokenHash}`).set({
      ...invitation,
      status: "CLAIMED",
      claimedBy: "joiner1",
      claimedAt: Date.now(),
    });
  });

  const otherUser = testEnv.authenticatedContext("joiner2", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();

  await assertFails(otherUser.ref(`ecosystems/owner1/invitations/${tokenHash}`).get());
  await assertFails(
    otherUser.ref(`ecosystems/owner1/invitations/${tokenHash}`).update({
      claimedBy: "joiner2",
      claimedAt: Date.now(),
    })
  );
  await assertFails(
    otherUser.ref("ecosystems/owner1/members/joiner2").set({
      uid: "joiner2",
      ownerUid: "owner1",
      role: "RELAY",
      status: "ONLINE",
      deviceId: invitation.deviceId,
      invitationTokenHash: tokenHash,
    })
  );
});

test("5. Expired invitation cannot be claimed", async () => {
  const now = Date.now();
  const { tokenHash, invitation } = makeInvitation("owner1", {
    createdAt: now - 400_000,
    expiresAt: now - 100_000,
  });
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.database().ref(`ecosystems/owner1/invitations/${tokenHash}`).set(invitation);
  });

  const joiner = testEnv.authenticatedContext("joiner1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();

  await assertFails(
    joiner.ref(`ecosystems/owner1/invitations/${tokenHash}`).update({
      status: "CLAIMED",
      claimedBy: "joiner1",
      claimedAt: now,
    })
  );
});

test("6. Joining user cannot grant itself OWNER role or escalate beyond VIEWER/RELAY invitation", async () => {
  const { tokenHash, invitation } = makeInvitation("owner1", { role: "VIEWER" });
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.database().ref(`ecosystems/owner1/invitations/${tokenHash}`).set({
      ...invitation,
      status: "CLAIMED",
      claimedBy: "joiner1",
      claimedAt: Date.now(),
    });
  });

  const joiner = testEnv.authenticatedContext("joiner1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();

  // Attempt direct OWNER role on members/{uid}
  await assertFails(
    joiner.ref("ecosystems/owner1/members/joiner1").set({
      uid: "joiner1",
      ownerUid: "owner1",
      role: "OWNER",
      status: "ONLINE",
      deviceId: invitation.deviceId,
      invitationTokenHash: tokenHash,
    })
  );

  // Attempt escalating VIEWER invitation to RELAY
  await assertFails(
    joiner.ref("ecosystems/owner1/members/joiner1").set({
      uid: "joiner1",
      ownerUid: "owner1",
      role: "RELAY",
      status: "ONLINE",
      deviceId: invitation.deviceId,
      invitationTokenHash: tokenHash,
    })
  );

  // Attempt direct OWNER role on devices/{deviceId}
  await assertFails(
    joiner.ref(`ecosystems/owner1/devices/${invitation.deviceId}`).set({
      deviceId: invitation.deviceId,
      deviceName: "Evil Device",
      role: "OWNER",
      status: "ONLINE",
      authUid: "joiner1",
      ownerUid: "owner1",
      invitationTokenHash: tokenHash,
      createdAt: invitation.createdAt,
    })
  );
});

test("7. Revoked device loses access to ecosystem transactions and cannot un-revoke itself", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    await db.ref("ecosystems/owner1/members/relay1").set({
      uid: "relay1",
      ownerUid: "owner1",
      role: "RELAY",
      status: "REVOKED",
      deviceId: "DEV-RELAY-1",
    });
    await db.ref("ecosystems/owner1/devices/DEV-RELAY-1").set({
      deviceId: "DEV-RELAY-1",
      deviceName: "Revoked Counter",
      role: "RELAY",
      status: "REVOKED",
      authUid: "relay1",
      ownerUid: "owner1",
      createdAt: 1_700_000_000_000,
    });
    await db.ref("ecosystems/owner1/transactions/tx1").set({
      amount: 500,
      amountMinor: 50000,
      senderName: "Rahul",
      sourceApp: "Paytm",
      status: "SYNCED",
      createdAt: 1_700_000_001_000,
      ownerUid: "owner1",
      deviceId: "DEV-RELAY-1",
    });
  });

  const revoked = testEnv.authenticatedContext("relay1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();

  await assertFails(revoked.ref("ecosystems/owner1/transactions").get());
  await assertFails(
    revoked.ref("ecosystems/owner1/transactions/tx2").set({
      amount: 250,
      amountMinor: 25000,
      senderName: "Sneha",
      sourceApp: "Google Pay",
      status: "SYNCED",
      createdAt: 1_700_000_002_000,
      ownerUid: "owner1",
      deviceId: "DEV-RELAY-1",
    })
  );
  await assertFails(
    revoked.ref("ecosystems/owner1/devices/DEV-RELAY-1/status").set("ONLINE")
  );
  await assertFails(
    revoked.ref("ecosystems/owner1/members/relay1/status").set("ONLINE")
  );
});

test("8. Unauthorized user cannot read or write another owner's ecosystem", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.database().ref("ecosystems/owner1/transactions/tx1").set({
      amount: 500,
      senderName: "Rahul",
      sourceApp: "Paytm",
      status: "SYNCED",
      createdAt: 1_700_000_001_000,
      ownerUid: "owner1",
    });
  });

  const stranger = testEnv.authenticatedContext("stranger99", {
    firebase: { sign_in_provider: "password" },
  }).database();

  await assertFails(stranger.ref("ecosystems/owner1/transactions").get());
  await assertFails(stranger.ref("ecosystems/owner1/devices").get());
  await assertFails(stranger.ref("ecosystems/owner1/members/stranger99").get());
  await assertFails(stranger.ref("ecosystems/owner1/invitations").get());
});

test("9. Existing authorized RELAY member syncs transaction while VIEWER member is read-only", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    await db.ref("ecosystems/owner1/members/relay1").set({
      uid: "relay1",
      ownerUid: "owner1",
      role: "RELAY",
      status: "ONLINE",
      deviceId: "DEV-RELAY-1",
    });
    await db.ref("ecosystems/owner1/devices/DEV-RELAY-1").set({
      deviceId: "DEV-RELAY-1",
      deviceName: "Relay Counter",
      role: "RELAY",
      status: "ONLINE",
      authUid: "relay1",
      ownerUid: "owner1",
      createdAt: 1_700_000_000_000,
    });
    await db.ref("ecosystems/owner1/members/viewer1").set({
      uid: "viewer1",
      ownerUid: "owner1",
      role: "VIEWER",
      status: "ONLINE",
      deviceId: "DEV-VIEWER-1",
    });
    await db.ref("ecosystems/owner1/devices/DEV-VIEWER-1").set({
      deviceId: "DEV-VIEWER-1",
      deviceName: "Viewer Tablet",
      role: "VIEWER",
      status: "ONLINE",
      authUid: "viewer1",
      ownerUid: "owner1",
      createdAt: 1_700_000_000_000,
    });
  });

  const relayDb = testEnv.authenticatedContext("relay1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();
  const viewerDb = testEnv.authenticatedContext("viewer1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();

  await assertSucceeds(
    relayDb.ref("ecosystems/owner1/transactions/tx_relay_1").set({
      amount: 750.5,
      amountMinor: 75050,
      currency: "INR",
      senderName: "Ananya",
      sourceApp: "Paytm for Business",
      status: "SYNCED",
      captureStatus: "CAPTURED",
      createdAt: 1_700_000_010_000,
      ownerUid: "owner1",
      deviceId: "DEV-RELAY-1",
      deviceName: "Relay Counter",
    })
  );

  // Spoofing another deviceId is denied
  await assertFails(
    relayDb.ref("ecosystems/owner1/transactions/tx_spoof").set({
      amount: 100,
      senderName: "Mallory",
      sourceApp: "Paytm",
      status: "SYNCED",
      createdAt: 1_700_000_011_000,
      ownerUid: "owner1",
      deviceId: "DEV-OWNER",
    })
  );

  // Viewer can read shared transactions, cannot write or delete them
  const viewerRead = await assertSucceeds(viewerDb.ref("ecosystems/owner1/transactions").get());
  assert.equal(viewerRead.child("tx_relay_1").exists(), true);
  await assertFails(
    viewerDb.ref("ecosystems/owner1/transactions/tx_viewer").set({
      amount: 100,
      senderName: "Viewer",
      sourceApp: "Paytm",
      status: "SYNCED",
      createdAt: 1_700_000_012_000,
      ownerUid: "owner1",
      deviceId: "DEV-VIEWER-1",
    })
  );
  await assertFails(viewerDb.ref("ecosystems/owner1/transactions/tx_relay_1").remove());
});

test("10. Same user retries interrupted claim idempotently and succeeds", async () => {
  const { tokenHash, invitation } = makeInvitation("owner1", { role: "RELAY" });
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    await db.ref(`ecosystems/owner1/invitations/${tokenHash}`).set({
      ...invitation,
      status: "CLAIMED",
      claimedBy: "joiner1",
      claimedAt: Date.now() - 3_000,
    });
  });

  const joiner = testEnv.authenticatedContext("joiner1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();

  // Re-running claim step as same UID is idempotent
  await assertSucceeds(
    joiner.ref(`ecosystems/owner1/invitations/${tokenHash}`).update({
      status: "CLAIMED",
      claimedBy: "joiner1",
      claimedAt: Date.now(),
    })
  );

  // Completing interrupted Step B writes members + devices succeeds
  await assertSucceeds(
    joiner.ref().update({
      ["ecosystems/owner1/members/joiner1"]: {
        uid: "joiner1",
        ownerUid: "owner1",
        role: "RELAY",
        status: "ONLINE",
        deviceId: invitation.deviceId,
        invitationTokenHash: tokenHash,
        joinedAt: Date.now(),
      },
      [`ecosystems/owner1/devices/${invitation.deviceId}`]: {
        deviceId: invitation.deviceId,
        deviceName: invitation.deviceName,
        model: "Pixel 8",
        role: "RELAY",
        status: "ONLINE",
        authUid: "joiner1",
        ownerUid: "owner1",
        invitationTokenHash: tokenHash,
        createdAt: invitation.createdAt,
        lastSeenAt: Date.now(),
      },
    })
  );
});

test("11. Owner publishes shared_qr and connected RELAY/VIEWER devices read it read-only", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    await db.ref("ecosystems/owner1/members/relay1").set({
      role: "RELAY",
      status: "ONLINE",
      deviceId: "DEV-RELAY-1",
      ownerUid: "owner1",
    });
    await db.ref("ecosystems/owner1/devices/DEV-RELAY-1").set({
      deviceId: "DEV-RELAY-1",
      deviceName: "Counter 1",
      role: "RELAY",
      status: "ONLINE",
      authUid: "relay1",
      ownerUid: "owner1",
      createdAt: 1_700_000_000_000,
    });
    await db.ref("ecosystems/owner1/members/viewer1").set({
      role: "VIEWER",
      status: "ONLINE",
      deviceId: "DEV-VIEWER-1",
      ownerUid: "owner1",
    });
    await db.ref("ecosystems/owner1/devices/DEV-VIEWER-1").set({
      deviceId: "DEV-VIEWER-1",
      deviceName: "Desk Tablet",
      role: "VIEWER",
      status: "ONLINE",
      authUid: "viewer1",
      ownerUid: "owner1",
      createdAt: 1_700_000_000_000,
    });
  });

  const ownerDb = testEnv.authenticatedContext("owner1", {
    firebase: { sign_in_provider: "password" },
  }).database();
  const relayDb = testEnv.authenticatedContext("relay1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();
  const viewerDb = testEnv.authenticatedContext("viewer1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();
  const outsiderDb = testEnv.authenticatedContext("outsider", {
    firebase: { sign_in_provider: "password" },
  }).database();

  const qrPayload = {
    ownerUid: "owner1",
    upiId: "sunrise@okicici",
    payeeName: "Sunrise Cafe",
    upiUri: "upi://pay?pa=sunrise@okicici&pn=Sunrise%20Cafe&cu=INR",
    baseUpiUri: "upi://pay?pa=sunrise@okicici&pn=Sunrise%20Cafe&cu=INR",
    sourceType: "UPLOADED",
    isSignedQr: false,
    updatedAt: Date.now(),
  };

  await assertSucceeds(ownerDb.ref("ecosystems/owner1/shared_qr").set(qrPayload));

  const relayRead = await assertSucceeds(relayDb.ref("ecosystems/owner1/shared_qr").get());
  assert.equal(relayRead.child("upiUri").val(), qrPayload.upiUri);

  const viewerRead = await assertSucceeds(viewerDb.ref("ecosystems/owner1/shared_qr").get());
  assert.equal(viewerRead.child("payeeName").val(), "Sunrise Cafe");

  // Connected devices and outsiders cannot overwrite or remove owner's shared QR
  await assertFails(relayDb.ref("ecosystems/owner1/shared_qr").set({ ...qrPayload, payeeName: "Spoof" }));
  await assertFails(viewerDb.ref("ecosystems/owner1/shared_qr").remove());
  await assertFails(outsiderDb.ref("ecosystems/owner1/shared_qr").get());
});

test("12. Revoked device cannot read shared_qr and non-UPI payload is rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    await db.ref("ecosystems/owner1/shared_qr").set({
      ownerUid: "owner1",
      upiId: "sunrise@okicici",
      payeeName: "Sunrise Cafe",
      upiUri: "upi://pay?pa=sunrise@okicici&pn=Sunrise%20Cafe&cu=INR",
      updatedAt: Date.now(),
    });
    await db.ref("ecosystems/owner1/members/revoked1").set({
      role: "RELAY",
      status: "REVOKED",
      deviceId: "DEV-REV-1",
      ownerUid: "owner1",
    });
    await db.ref("ecosystems/owner1/devices/DEV-REV-1").set({
      deviceId: "DEV-REV-1",
      deviceName: "Old Counter",
      role: "RELAY",
      status: "REVOKED",
      authUid: "revoked1",
      ownerUid: "owner1",
      createdAt: 1_700_000_000_000,
    });
  });

  const ownerDb = testEnv.authenticatedContext("owner1", {
    firebase: { sign_in_provider: "password" },
  }).database();
  const revokedDb = testEnv.authenticatedContext("revoked1", {
    firebase: { sign_in_provider: "anonymous" },
  }).database();

  await assertFails(revokedDb.ref("ecosystems/owner1/shared_qr").get());
  await assertFails(
    ownerDb.ref("ecosystems/owner1/shared_qr").set({
      ownerUid: "owner1",
      upiId: "sunrise@okicici",
      payeeName: "Sunrise Cafe",
      upiUri: "https://phishing.example.com/pay",
      updatedAt: Date.now(),
    })
  );
});
