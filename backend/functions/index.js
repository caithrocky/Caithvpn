const { onRequest } = require("firebase-functions/v2/https");
const { defineSecret } = require("firebase-functions/params");
const admin = require("firebase-admin");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");

admin.initializeApp();

// Matches the provisioned enterprise Firestore database ID
const DATABASE_ID = process.env.FIRESTORE_DATABASE_ID || "ai-studio-android-caithvpn-71139963-4f85-4ac7-b6b7-0d191270f92f";
const db = getFirestore(DATABASE_ID);

// Configured in Firebase Secret Manager (never stored in APK or Firestore)
const WG_AGENT_URL = process.env.WG_AGENT_URL || "";
const WG_AGENT_TOKEN = defineSecret("WG_AGENT_TOKEN");

const WG_KEY_RE = /^[A-Za-z0-9+/]{42}[AEIMQUYcgkosw048]=$/;
const ID_RE = /^[a-zA-Z0-9_-]{1,128}$/;

// In-memory per-instance rate limiter (burst protection)
const rateBuckets = new Map();
function checkRateLimit(uid, limitPerMinute = 15) {
  const now = Date.now();
  const entry = rateBuckets.get(uid) || { count: 0, windowStart: now };
  if (now - entry.windowStart > 60_000) {
    entry.count = 0;
    entry.windowStart = now;
  }
  entry.count += 1;
  rateBuckets.set(uid, entry);
  return entry.count <= limitPerMinute;
}

async function verifyBearerUser(req) {
  const authHeader = req.headers.authorization || "";
  if (!authHeader.startsWith("Bearer ")) {
    const err = new Error("Missing Bearer Firebase ID token");
    err.status = 401;
    throw err;
  }
  const token = authHeader.slice(7);
  return admin.auth().verifyIdToken(token);
}

const ADMIN_EMAILS = new Set([
  "nuafala2@gmail.com",
  "caithrocky4@gmail.com",
  "vilerocky@gmail.com",
]);

async function isAdminUser(decoded) {
  const email = String(decoded.email || "").toLowerCase();
  if (decoded.email_verified === true && ADMIN_EMAILS.has(email)) {
    return true;
  }
  const snap = await db.collection("admins").doc(decoded.uid).get();
  return snap.exists;
}

async function pushPeerToWireGuardAgent(actionPath, payload, agentToken) {
  if (!WG_AGENT_URL) {
    return { synced: false, note: "WG_AGENT_URL not configured; Firestore state updated only." };
  }
  const resp = await fetch(`${WG_AGENT_URL.replace(/\/$/, "")}${actionPath}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${agentToken}`,
    },
    body: JSON.stringify(payload),
  });
  if (!resp.ok) {
    const text = await resp.text();
    throw new Error(`WireGuard agent failed (${resp.status}): ${text}`);
  }
  return { synced: true, result: await resp.json() };
}

exports.provisionPeer = onRequest({ secrets: [WG_AGENT_TOKEN], cors: false }, async (req, res) => {
  if (req.method !== "POST") return res.status(405).json({ error: "Method not allowed" });

  try {
    const decoded = await verifyBearerUser(req);
    if (!checkRateLimit(decoded.uid, 10)) {
      return res.status(429).json({ error: "Rate limit exceeded" });
    }

    const { deviceId, deviceName, publicKey, serverId = "home_primary" } = req.body || {};
    if (!ID_RE.test(String(deviceId || "")) || !ID_RE.test(String(serverId || ""))) {
      return res.status(400).json({ error: "Invalid deviceId or serverId" });
    }
    if (!WG_KEY_RE.test(String(publicKey || ""))) {
      return res.status(400).json({ error: "Invalid WireGuard Curve25519 publicKey" });
    }

    const callerIsAdmin = await isAdminUser(decoded);
    const result = await db.runTransaction(async (tx) => {
      const sysSnap = await tx.get(db.collection("system_settings").doc("global"));
      const maxUsers = Math.min(250, Math.max(1, Number(sysSnap.data()?.maxUsers || 10)));

      const userRef = db.collection("users").doc(decoded.uid);
      const userSnap = await tx.get(userRef);
      if (!userSnap.exists) {
        throw Object.assign(new Error("User profile not registered yet."), { status: 403 });
      }
      const userData = userSnap.data();
      if (userData.accountStatus !== "ACTIVE" && !callerIsAdmin) {
        throw Object.assign(new Error(`Account is ${userData.accountStatus}. Admin activation required.`), { status: 403 });
      }

      const serverRef = db.collection("vpn_servers").doc(serverId);
      const serverSnap = await tx.get(serverRef);
      if (!serverSnap.exists) {
        throw Object.assign(new Error(`Server '${serverId}' not configured`), { status: 404 });
      }
      const serverData = serverSnap.data();

      const allUsersSnap = await tx.get(db.collection("users"));
      const activeOthers = allUsersSnap.docs.filter(
        (d) => d.id !== decoded.uid && d.data().accountStatus === "ACTIVE"
      );
      if (activeOthers.length >= maxUsers) {
        throw Object.assign(new Error(`Community capacity reached (${maxUsers} users).`), { status: 403 });
      }

      const usedIps = new Set(
        allUsersSnap.docs
          .filter((d) => d.id !== decoded.uid)
          .map((d) => d.data().assignedIp)
          .filter(Boolean)
      );

      let assignedIp = userData.assignedIp;
      if (!assignedIp || usedIps.has(assignedIp)) {
        assignedIp = null;
        for (let octet = 2; octet <= 1 + maxUsers && octet <= 254; octet++) {
          const candidate = `10.20.0.${octet}`;
          if (!usedIps.has(candidate)) {
            assignedIp = candidate;
            break;
          }
        }
      }
      if (!assignedIp) {
        throw Object.assign(new Error("No free VPN IPs left in 10.20.0.0/24 range."), { status: 409 });
      }

      const devRef = userRef.collection("devices").doc(deviceId);
      tx.set(
        devRef,
        {
          userId: decoded.uid,
          deviceName: String(deviceName || "Android Device").slice(0, 80),
          publicKey,
          assignedIp,
          serverId,
          peerStatus: "ACTIVE",
          rxBytes: 0,
          txBytes: 0,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );

      tx.update(userRef, {
        accountStatus: "ACTIVE",
        assignedIp,
        updatedAt: FieldValue.serverTimestamp(),
      });

      const allowedSet = new Set(serverData.allowedUserIds || []);
      allowedSet.add(decoded.uid);
      tx.update(serverRef, {
        allowedUserIds: Array.from(allowedSet).slice(0, 50),
        activePeersCount: allowedSet.size,
        updatedAt: FieldValue.serverTimestamp(),
      });

      return { assignedIp, serverData };
    });

    await pushPeerToWireGuardAgent(
      "/peers/add",
      { publicKey, assignedIp: result.assignedIp, label: `${decoded.uid}_${deviceId}` },
      WG_AGENT_TOKEN.value()
    );

    await db.collection("audit_logs").add({
      actorUid: decoded.uid,
      actorEmail: decoded.email || "unknown",
      action: "PROVISION_PEER_API",
      targetUserId: decoded.uid,
      details: `Provisioned ${deviceId} with ${result.assignedIp}`,
      createdAt: FieldValue.serverTimestamp(),
    });

    return res.json({
      assignedIp: result.assignedIp,
      peerStatus: "ACTIVE",
      endpointHost: result.serverData.endpointHost,
      listenPort: result.serverData.listenPort,
      serverPublicKey: result.serverData.serverPublicKey,
      message: "Peer provisioned and synced",
    });
  } catch (err) {
    return res.status(err.status || 500).json({ error: err.message || "Provisioning failed" });
  }
});

exports.revokePeer = onRequest({ secrets: [WG_AGENT_TOKEN], cors: false }, async (req, res) => {
  if (req.method !== "POST") return res.status(405).json({ error: "Method not allowed" });
  try {
    const decoded = await verifyBearerUser(req);
    if (!(await isAdminUser(decoded))) {
      return res.status(403).json({ error: "Administrator privileges required" });
    }
    const { targetUserId, deviceId, serverId = "home_primary" } = req.body || {};
    if (!ID_RE.test(String(targetUserId || "")) || !ID_RE.test(String(deviceId || ""))) {
      return res.status(400).json({ error: "Invalid targetUserId or deviceId" });
    }

    const devRef = db.collection("users").doc(targetUserId).collection("devices").doc(deviceId);
    const devSnap = await devRef.get();
    if (!devSnap.exists) return res.status(404).json({ error: "Device peer not found" });

    const publicKey = devSnap.data().publicKey;
    await devRef.update({ peerStatus: "REVOKED", updatedAt: FieldValue.serverTimestamp() });

    await pushPeerToWireGuardAgent("/peers/revoke", { publicKey }, WG_AGENT_TOKEN.value());

    await db.collection("audit_logs").add({
      actorUid: decoded.uid,
      actorEmail: decoded.email || "admin",
      action: "REVOKE_PEER_API",
      targetUserId,
      details: `Revoked device ${deviceId} (${publicKey}) on ${serverId}`,
      createdAt: FieldValue.serverTimestamp(),
    });

    return res.json({ ok: true, revokedDeviceId: deviceId });
  } catch (err) {
    return res.status(err.status || 500).json({ error: err.message || "Revocation failed" });
  }
});

exports.serverHealth = onRequest({ secrets: [WG_AGENT_TOKEN], cors: false }, async (req, res) => {
  try {
    const decoded = await verifyBearerUser(req);
    if (!WG_AGENT_URL) {
      return res.json({ ok: true, agentConfigured: false, message: "WG_AGENT_URL not set" });
    }
    const resp = await fetch(`${WG_AGENT_URL.replace(/\/$/, "")}/health`, {
      headers: { Authorization: `Bearer ${WG_AGENT_TOKEN.value()}` },
    });
    const data = await resp.json();
    return res.json({ ok: resp.ok, requester: decoded.uid, ...data });
  } catch (err) {
    return res.status(err.status || 500).json({ error: err.message });
  }
});
