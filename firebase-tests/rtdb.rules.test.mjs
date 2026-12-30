import { after, before, beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from '@firebase/rules-unit-testing';

const __filename = fileURLToPath(import.meta.url);
const __dirname = dirname(__filename);
const RULES_PATH = resolve(__dirname, '..', 'database.rules.json');

const PROJECT_ID = 'payhook-shared-20261203';
const OWNER_UID = 'owner-user-1';
const RELAY_UID = 'relay-1';
const VIEWER_UID = 'viewer-1';
const STRANGER_UID = 'stranger-1';

const PASSWORD_TOKEN = { email: 'user@example.test', firebase: { sign_in_provider: 'password' } };
const ANON_TOKEN = { firebase: { sign_in_provider: 'anonymous' } };

function sha256(input) {
  return createHash('sha256').update(input, 'utf8').digest('hex');
}

const RELAY_HASH = sha256('PHK-RELAY-TEST-TOKEN-1234567890');
const VIEWER_HASH = sha256('PHK-VIEWER-TEST-TOKEN-098765432');

let testEnv;

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    database: {
      rules: readFileSync(RULES_PATH, 'utf8'),
    },
  });
});

beforeEach(async () => {
  await testEnv.clearDatabase();
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

async function seedPairedMember({ uid, deviceId, deviceName, role, tokenHash }) {
  const now = Date.now();
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    await db.ref(`invitation_lookup/${tokenHash}`).set({
      ownerUid: OWNER_UID,
      expiresAt: now + 120_000,
    });
    await db.ref(`ecosystems/${OWNER_UID}/invitations/${tokenHash}`).set({
      tokenHash,
      ownerUid: OWNER_UID,
      deviceId,
      deviceName,
      role,
      status: 'CLAIMED',
      createdAt: now - 5_000,
      expiresAt: now + 120_000,
      claimedBy: uid,
      claimedAt: now - 1_000,
    });
    await db.ref(`ecosystems/${OWNER_UID}/devices/${deviceId}`).set({
      deviceId,
      deviceName,
      role,
      status: 'ONLINE',
      createdAt: now - 5_000,
      lastSeenAt: now - 1_000,
      ownerUid: OWNER_UID,
      authUid: uid,
      invitationTokenHash: tokenHash,
    });
    await db.ref(`ecosystems/${OWNER_UID}/members/${uid}`).set({
      uid,
      ownerUid: OWNER_UID,
      deviceId,
      role,
      status: 'ONLINE',
      invitationTokenHash: tokenHash,
    });
  });
}

test('denies unauthenticated access and blocks anonymous clients from owner root', async () => {
  const unauthDb = testEnv.unauthenticatedContext().database();
  await assertFails(unauthDb.ref(`ecosystems/${OWNER_UID}/transactions`).get());
  await assertFails(unauthDb.ref('invitation_lookup').get());

  // app_config is readable by clients but never writable.
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.database().ref('app_config/update').set({ latestVersionCode: 100 });
  });
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, PASSWORD_TOKEN).database();
  await assertSucceeds(ownerDb.ref('app_config/update').get());
  await assertFails(ownerDb.ref('app_config/update').set({ latestVersionCode: 999 }));

  const anonOwnerImpersonator = testEnv.authenticatedContext(OWNER_UID, ANON_TOKEN).database();
  await assertFails(anonOwnerImpersonator.ref(`ecosystems/${OWNER_UID}`).get());
});

test('anonymous sessions cannot look up invitations or reuse existing membership', async () => {
  await seedPairedMember({
    uid: RELAY_UID, deviceId: 'old-device', deviceName: 'Old relay', role: 'RELAY', tokenHash: RELAY_HASH,
  });
  const db = testEnv.authenticatedContext(RELAY_UID, ANON_TOKEN).database();
  await assertFails(db.ref(`invitation_lookup/${RELAY_HASH}`).get());
  await assertFails(db.ref(`ecosystems/${OWNER_UID}/transactions`).get());
  await assertFails(db.ref(`ecosystems/${OWNER_UID}/devices/old-device`).get());
  await assertFails(db.ref(`ecosystems/${OWNER_UID}/shared_qr`).get());
});

test('two devices using one email share a feed and keep distinct device records', async () => {
  const email = 'owner@example.test';
  const credentials = { email, password: 'test-password', returnSecureToken: true };
  async function authenticate(action) {
    const response = await fetch(
      `http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/accounts:${action}?key=demo`,
      { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(credentials) },
    );
    assert.equal(response.status, 200);
    return response.json();
  }
  const first = await authenticate('signUp');
  const second = await authenticate('signInWithPassword');
  const ownerUid = first.localId;
  assert.equal(second.localId, ownerUid);
  const store = `ecosystems/${ownerUid}`;
  const account = (session) => testEnv.authenticatedContext(session.localId, { ...PASSWORD_TOKEN, email }).database();
  const phone = account(first);
  const tablet = account(second);
  const createdAt = Date.now();
  for (const [db, deviceId] of [[phone, 'phone'], [tablet, 'tablet']]) {
    await assertSucceeds(db.ref(`${store}/devices/${deviceId}`).set({
      deviceId, deviceName: deviceId, role: 'OWNER', status: 'ONLINE', authUid: ownerUid,
      ownerUid, createdAt, email,
    }));
  }
  await assertFails(phone.ref(`${store}/devices/phone/email`).set('other@example.test'));
  assert.equal((await tablet.ref(`${store}/devices`).get()).numChildren(), 2);
  await assertSucceeds(phone.ref(`${store}/transactions/payment`).set({
    amount: 100, senderName: 'Test', sourceApp: 'Paytm', status: 'SYNCED', createdAt, ownerUid, deviceId: 'phone',
    capturedByUid: ownerUid,
  }));
  assert.equal((await tablet.ref(`${store}/transactions/payment/amount`).get()).val(), 100);
  const other = testEnv.authenticatedContext(STRANGER_UID, PASSWORD_TOKEN).database();
  await assertFails(other.ref(`${store}/transactions`).get());
  await assertFails(other.ref(`${store}/devices`).get());
});

test('enforces invitation hash lookup, one-time email account claim, and prevents hijacking', async () => {
  const now = Date.now();
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, PASSWORD_TOKEN).database();
  const relayDb = testEnv.authenticatedContext(RELAY_UID, PASSWORD_TOKEN).database();
  const strangerDb = testEnv.authenticatedContext(STRANGER_UID, PASSWORD_TOKEN).database();

  // Owner cannot create invitation with TTL > 5 minutes.
  await assertFails(
    ownerDb.ref(`ecosystems/${OWNER_UID}/invitations/${RELAY_HASH}`).set({
      tokenHash: RELAY_HASH,
      ownerUid: OWNER_UID,
      deviceId: 'dev-relay',
      deviceName: 'Counter Relay',
      role: 'RELAY',
      status: 'ACTIVE',
      createdAt: now,
      expiresAt: now + 600_000,
    }),
  );

  await assertSucceeds(
    ownerDb.ref(`invitation_lookup/${RELAY_HASH}`).set({
      ownerUid: OWNER_UID,
      expiresAt: now + 300_000,
    }),
  );
  await assertSucceeds(
    ownerDb.ref(`ecosystems/${OWNER_UID}/invitations/${RELAY_HASH}`).set({
      tokenHash: RELAY_HASH,
      ownerUid: OWNER_UID,
      deviceId: 'dev-relay',
      deviceName: 'Counter Relay',
      role: 'RELAY',
      status: 'ACTIVE',
      createdAt: now,
      expiresAt: now + 300_000,
    }),
  );

  // Email claimant can read specific lookup & active invite, but cannot list invitations.
  await assertFails(relayDb.ref(`ecosystems/${OWNER_UID}/invitations`).get());
  await assertSucceeds(relayDb.ref(`invitation_lookup/${RELAY_HASH}`).get());
  await assertSucceeds(relayDb.ref(`ecosystems/${OWNER_UID}/invitations/${RELAY_HASH}`).get());

  // Claiming cannot mutate role or claim without claimedBy == auth.uid.
  await assertFails(
    relayDb.ref(`ecosystems/${OWNER_UID}/invitations/${RELAY_HASH}`).update({
      status: 'CLAIMED',
      claimedBy: STRANGER_UID,
      claimedAt: now + 100,
    }),
  );

  // An owner cannot consume another store's invitation or link a pre-existing membership.
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.database().ref().update({
      [`ecosystems/${STRANGER_UID}/devices/admin/status`]: 'ONLINE',
      [`ecosystems/${OWNER_UID}/members/${STRANGER_UID}/status`]: 'ONLINE',
    });
  });
  await assertFails(strangerDb.ref(`ecosystems/${OWNER_UID}/invitations/${RELAY_HASH}`).update({
    status: 'CLAIMED', claimedBy: STRANGER_UID, claimedAt: now + 100,
  }));
  await assertFails(strangerDb.ref(`team_stores/${STRANGER_UID}`).set(OWNER_UID));

  // Valid claim by relayDb succeeds atomically.
  await assertSucceeds(
    relayDb.ref(`ecosystems/${OWNER_UID}/invitations/${RELAY_HASH}`).update({
      status: 'CLAIMED',
      claimedBy: RELAY_UID,
      claimedAt: now + 100,
    }),
  );

  const membership = {
    uid: RELAY_UID, ownerUid: OWNER_UID, deviceId: 'dev-relay', role: 'RELAY',
    status: 'ONLINE', invitationTokenHash: RELAY_HASH,
  };
  await assertSucceeds(relayDb.ref().update({
    [`ecosystems/${OWNER_UID}/members/${RELAY_UID}`]: membership,
    [`team_stores/${RELAY_UID}`]: OWNER_UID,
  }));
  assert.equal((await relayDb.ref(`team_stores/${RELAY_UID}`).get()).val(), OWNER_UID);
  await assertFails(strangerDb.ref(`team_stores/${RELAY_UID}`).get());
  await assertFails(strangerDb.ref(`team_stores/${STRANGER_UID}`).set(OWNER_UID));

  // A linked team account must not accidentally create an owner ecosystem.
  await assertFails(relayDb.ref(`team_stores/${RELAY_UID}`).remove());
  await assertFails(relayDb.ref(`ecosystems/${RELAY_UID}/devices/accidental`).set({
    deviceId: 'accidental', deviceName: 'Counter', role: 'OWNER', status: 'ONLINE',
    authUid: RELAY_UID, ownerUid: RELAY_UID, createdAt: now,
  }));
  await assertFails(relayDb.ref(`ecosystems/${RELAY_UID}/transactions/accidental`).set({
    amount: 100, senderName: 'Payer', sourceApp: 'SMS', status: 'SYNCED',
    ownerUid: RELAY_UID, capturedByUid: RELAY_UID, deviceId: 'accidental', createdAt: now,
  }));

  // Third party cannot steal already-claimed invitation.
  await assertFails(
    strangerDb.ref(`ecosystems/${OWNER_UID}/invitations/${RELAY_HASH}`).update({
      status: 'CLAIMED',
      claimedBy: STRANGER_UID,
      claimedAt: now + 200,
    }),
  );
});

test('prevents paired members from escalating roles and revokes access immediately', async () => {
  await seedPairedMember({
    uid: VIEWER_UID,
    deviceId: 'dev-viewer',
    deviceName: 'Viewer Tablet',
    role: 'VIEWER',
    tokenHash: VIEWER_HASH,
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID, PASSWORD_TOKEN).database();
  const viewerDb = testEnv.authenticatedContext(VIEWER_UID, PASSWORD_TOKEN).database();

  // Viewer cannot promote self to RELAY in members or devices.
  await assertFails(
    viewerDb.ref(`ecosystems/${OWNER_UID}/members/${VIEWER_UID}/role`).set('RELAY'),
  );
  await assertFails(
    viewerDb.ref(`ecosystems/${OWNER_UID}/devices/dev-viewer/role`).set('RELAY'),
  );

  // Viewer CAN update its heartbeat status=ONLINE.
  await assertSucceeds(
    viewerDb.ref(`ecosystems/${OWNER_UID}/devices/dev-viewer`).update({
      lastSeenAt: Date.now(),
    }),
  );

  // Owner revokes viewer -> viewer loses read & heartbeat write access.
  await assertSucceeds(
    ownerDb.ref(`ecosystems/${OWNER_UID}/devices/dev-viewer/status`).set('REVOKED'),
  );
  await assertFails(viewerDb.ref(`ecosystems/${OWNER_UID}/transactions`).get());
  await assertFails(
    viewerDb.ref(`ecosystems/${OWNER_UID}/devices/dev-viewer`).update({
      lastSeenAt: Date.now() + 1000,
    }),
  );
});

test('two team emails share immutable payment attribution across reinstall and device replacement', async () => {
  const store = `ecosystems/${OWNER_UID}`;
  const feed = `${store}/transactions`;
  const users = [
    { uid: RELAY_UID, email: 'xyz@example.test', deviceId: 'old-phone', tokenHash: RELAY_HASH },
    { uid: VIEWER_UID, email: 'abc@example.test', deviceId: 'counter', tokenHash: VIEWER_HASH },
  ];
  const login = ({ uid, email }) => testEnv.authenticatedContext(uid, { ...PASSWORD_TOKEN, email }).database();
  const payment = { amount: 120, senderName: 'Payer', sourceApp: 'SMS', status: 'SYNCED', createdAt: Date.now(), ownerUid: OWNER_UID };
  for (const user of users) {
    const { uid, deviceId, tokenHash } = user;
    await seedPairedMember({ uid, deviceId, deviceName: 'Team', role: 'RELAY', tokenHash });
    const db = login(user);
    await assertSucceeds(db.ref(`team_stores/${uid}`).set(OWNER_UID));
    await assertFails(db.ref(`${feed}/legacy`).set({ ...payment, deviceId }));
    await assertSucceeds(db.ref(`${feed}/${uid}`).set({ ...payment, deviceId, capturedByUid: uid }));
  }
  const [first, second] = users;
  const db = login(first);
  await assertFails(db.ref(`${feed}/${first.uid}`).update({ capturedByEmail: first.email }));
  await assertFails(db.ref(`${feed}/spoof`).set({
    ...payment, deviceId: first.deviceId, capturedByUid: first.uid, capturedByEmail: second.email,
  }));
  await assertFails(db.ref(`${feed}/spoof`).set({
    ...payment, deviceId: first.deviceId, capturedByUid: second.uid,
  }));
  const owner = testEnv.authenticatedContext(OWNER_UID, PASSWORD_TOKEN).database();
  await assertFails(owner.ref(`${feed}/${first.uid}`).update({ capturedByUid: OWNER_UID, capturedByEmail: PASSWORD_TOKEN.email }));
  await seedPairedMember({ ...first, deviceId: 'replacement', deviceName: 'Team', role: 'RELAY' });
  const restored = login(first);
  assert.equal((await restored.ref(`team_stores/${first.uid}`).get()).val(), OWNER_UID);
  assert.equal((await restored.ref(`${store}/members/${first.uid}/deviceId`).get()).val(), 'replacement');
  for (const client of [restored, login(second)]) {
    const history = (await client.ref(feed).get()).val();
    assert.equal(history[first.uid].capturedByUid, first.uid);
    assert.equal(history[second.uid].capturedByUid, second.uid);
    assert.equal(JSON.stringify(history).includes('@'), false);
    assert.equal(history[first.uid].deviceId, 'old-phone');
  }
  await assertSucceeds(owner.ref(`${store}/members/${first.uid}/status`).set('REVOKED'));
  await assertFails(login(first).ref(`${store}/members/${first.uid}`).get());
  await assertFails(login(first).ref(feed).get());
});

test('allows relay/owner transaction creation, SMS-to-UPI enrichment, and blocks tampering', async () => {
  await seedPairedMember({
    uid: RELAY_UID,
    deviceId: 'dev-relay',
    deviceName: 'Counter Relay',
    role: 'RELAY',
    tokenHash: RELAY_HASH,
  });
  await seedPairedMember({
    uid: VIEWER_UID,
    deviceId: 'dev-viewer',
    deviceName: 'Viewer Tablet',
    role: 'VIEWER',
    tokenHash: VIEWER_HASH,
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID, PASSWORD_TOKEN).database();
  const relayDb = testEnv.authenticatedContext(RELAY_UID, PASSWORD_TOKEN).database();
  const viewerDb = testEnv.authenticatedContext(VIEWER_UID, PASSWORD_TOKEN).database();
  const now = Date.now();

  // Viewer cannot write transactions.
  await assertFails(
    viewerDb.ref(`ecosystems/${OWNER_UID}/transactions/tx_viewer`).set({
      amount: 100,
      senderName: 'Test',
      sourceApp: 'Paytm',
      status: 'SYNCED',
      createdAt: now,
      ownerUid: OWNER_UID,
      deviceId: 'dev-viewer', capturedByUid: VIEWER_UID, capturedByEmail: PASSWORD_TOKEN.email,
    }),
  );

  // Relay cannot spoof another deviceId.
  await assertFails(
    relayDb.ref(`ecosystems/${OWNER_UID}/transactions/tx_spoof`).set({
      amount: 100,
      senderName: 'Test',
      sourceApp: 'Paytm',
      status: 'SYNCED',
      createdAt: now,
      ownerUid: OWNER_UID,
      deviceId: 'dev-owner', capturedByUid: RELAY_UID, capturedByEmail: PASSWORD_TOKEN.email,
    }),
  );

  // Relay creates an SMS-first transaction.
  const smsTxRef = relayDb.ref(`ecosystems/${OWNER_UID}/transactions/tx_sms_first`);
  await assertSucceeds(
    smsTxRef.set({
      amount: 750,
      amountMinor: 75000,
      currency: 'INR',
      senderName: 'Customer',
      sourceApp: 'SMS',
      upiRefNumber: '600111222333',
      status: 'SYNCED',
      captureStatus: 'CAPTURED',
      createdAt: now,
      ownerUid: OWNER_UID,
      deviceName: 'Counter Relay',
      deviceId: 'dev-relay', capturedByUid: RELAY_UID, capturedByEmail: PASSWORD_TOKEN.email,
    }),
  );

  // Subsequent UPI enrichment updates sourceApp from 'SMS' to 'Paytm' while preserving amount & UTR.
  await assertSucceeds(
    smsTxRef.update({
      sourceApp: 'Paytm',
      senderName: 'Rohit Sen',
      captureStatus: 'ENRICHED',
    }),
  );

  // Attempting to mutate non-SMS sourceApp or change amount or UTR is rejected.
  await assertFails(smsTxRef.update({ sourceApp: 'PhonePe' }));
  await assertFails(smsTxRef.update({ amount: 1 }));
  await assertFails(smsTxRef.update({ upiRefNumber: '999999999999' }));

  // Notification-first transaction without UTR allows owner/relay to attach UTR later.
  const notifTxRef = ownerDb.ref(`ecosystems/${OWNER_UID}/transactions/tx_notif_first`);
  await assertSucceeds(
    notifTxRef.set({
      amount: 250,
      amountMinor: 25000,
      senderName: 'Priya',
      sourceApp: 'Google Pay',
      status: 'SYNCED',
      captureStatus: 'CAPTURED',
      createdAt: now + 1000,
      ownerUid: OWNER_UID,
      deviceId: 'dev-owner', capturedByUid: OWNER_UID, capturedByEmail: PASSWORD_TOKEN.email,
    }),
  );
  await assertSucceeds(
    notifTxRef.update({
      upiRefNumber: '411122223333',
      captureStatus: 'ENRICHED',
    }),
  );
});

test('enforces shared_qr owner-only writes and valid upi://pay schema', async () => {
  await seedPairedMember({
    uid: RELAY_UID,
    deviceId: 'dev-relay',
    deviceName: 'Counter Relay',
    role: 'RELAY',
    tokenHash: RELAY_HASH,
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID, PASSWORD_TOKEN).database();
  const relayDb = testEnv.authenticatedContext(RELAY_UID, PASSWORD_TOKEN).database();
  const sharedQrRef = `ecosystems/${OWNER_UID}/shared_qr`;

  // Reject non-UPI URL scheme.
  await assertFails(
    ownerDb.ref(sharedQrRef).set({
      ownerUid: OWNER_UID,
      upiId: 'merchant@okicici',
      payeeName: 'Fresh Mart',
      upiUri: 'https://evil.example/pay',
      updatedAt: Date.now(),
    }),
  );

  // Relay cannot overwrite shared QR.
  await assertFails(
    relayDb.ref(sharedQrRef).set({
      ownerUid: OWNER_UID,
      upiId: 'hijack@okicici',
      payeeName: 'Hijacker',
      upiUri: 'upi://pay?pa=hijack@okicici&pn=Hijacker',
      updatedAt: Date.now(),
    }),
  );

  // Owner writes valid shared QR; active member can read it.
  await assertSucceeds(
    ownerDb.ref(sharedQrRef).set({
      ownerUid: OWNER_UID,
      upiId: 'merchant@okicici',
      payeeName: 'Fresh Mart',
      upiUri: 'upi://pay?pa=merchant@okicici&pn=Fresh%20Mart',
      sourceType: 'GENERATED',
      isSignedQr: false,
      updatedAt: Date.now(),
    }),
  );
  await assertSucceeds(relayDb.ref(sharedQrRef).get());
});

test('enforces global app_config/sdui developer-only writes and public published reads', async () => {
  const DEV_UID = 'app-developer-1';
  const ANON_DEV_UID = 'anon-dev-impersonator-1';
  const allowlistedDevUid = 'app-developer-allowlisted';

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.database();
    await adminDb.ref(`app_config/developer_admins/${allowlistedDevUid}`).set(true);
    await adminDb.ref('app_config/sdui/draft').set({ bundleVersion: 2 });
    await adminDb.ref('app_config/sdui/history/1').set({ bundleVersion: 1 });
  });

  const unauthDb = testEnv.unauthenticatedContext().database();
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, PASSWORD_TOKEN).database();
  const anonDevImpersonator = testEnv.authenticatedContext(ANON_DEV_UID, {
    firebase: { sign_in_provider: 'anonymous' },
    appDeveloper: true,
  }).database();
  const devClaimDb = testEnv.authenticatedContext(DEV_UID, {
    firebase: { sign_in_provider: 'password' },
    appDeveloper: true,
  }).database();
  const allowlistedDevDb = testEnv.authenticatedContext(allowlistedDevUid, PASSWORD_TOKEN).database();

  const validBundle = {
    schemaVersion: 1,
    bundleVersion: 2,
    publishedAt: Date.now(),
    theme: { lightColors: { primary: '#047857' } },
    navigation: { bottomNav: { visible: true } },
    screens: { tab_home: { screenId: 'tab_home' } },
  };

  // Non-developers cannot write published/draft/history or read draft/history/developer_admins.
  await assertFails(unauthDb.ref('app_config/sdui/published').set(validBundle));
  await assertFails(ownerDb.ref('app_config/sdui/published').set(validBundle));
  await assertFails(ownerDb.ref('app_config/sdui/draft').get());
  await assertFails(ownerDb.ref('app_config/sdui/history').get());
  await assertFails(ownerDb.ref(`app_config/developer_admins/${allowlistedDevUid}`).get());
  await assertFails(ownerDb.ref(`app_config/developer_admins/${OWNER_UID}`).set(true));
  await assertFails(anonDevImpersonator.ref('app_config/sdui/published').set(validBundle));

  // Authenticated developer with custom claim or developer_admins allowlist can read/write all SDUI nodes.
  await assertSucceeds(devClaimDb.ref('app_config/sdui/draft').set(validBundle));
  await assertSucceeds(devClaimDb.ref('app_config/sdui/history/2').set(validBundle));
  await assertSucceeds(
    devClaimDb.ref('app_config/sdui/history').orderByChild('publishedAt').limitToLast(20).get(),
  );
  await assertSucceeds(allowlistedDevDb.ref(`app_config/developer_admins/${allowlistedDevUid}`).get());
  await assertSucceeds(allowlistedDevDb.ref('app_config/sdui/published').set(validBundle));

  const next = { ...validBundle, bundleVersion: 3 };
  const publish = (bundle) => devClaimDb.ref('app_config/sdui').update({
    published: bundle, draft: bundle, 'history/v_2': validBundle,
  });
  await assertSucceeds(publish(next));
  await assertFails(publish({ ...next, releaseNote: 'stale writer' }));
  await assertFails(publish({ ...next, bundleVersion: 5 }));
  assert.deepEqual((await devClaimDb.ref('app_config/sdui/draft').get()).val(), next);
  assert.deepEqual((await devClaimDb.ref('app_config/sdui/history/v_2').get()).val(), validBundle);

  // Reject malformed published schema missing required fields.
  await assertFails(devClaimDb.ref('app_config/sdui/published').set({ bundleVersion: 3 }));

  // Unauthenticated and Store Owner clients can read published pre-auth or live.
  await assertSucceeds(unauthDb.ref('app_config/sdui/published').get());
  await assertSucceeds(ownerDb.ref('app_config/sdui/published').get());
});
