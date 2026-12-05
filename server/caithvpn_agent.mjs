// CAITHVPN Local WireGuard Control Agent (runs on the Ubuntu WireGuard host)
// Listens on loopback (behind HTTPS reverse proxy / Cloud Function tunnel) and executes
// strictly validated wg(8) commands via execFile (never shell interpolation).

import http from "node:http";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import crypto from "node:crypto";

const execFileAsync = promisify(execFile);
const AGENT_PORT = parseInt(process.env.CAITH_AGENT_PORT || "8787", 10);
const AGENT_TOKEN = process.env.CAITH_AGENT_TOKEN || "";
const SYNC_SCRIPT = process.env.CAITH_SYNC_SCRIPT || "/usr/local/bin/caithvpn_peer_sync.sh";
const WG_IFACE = process.env.WG_IFACE || "wg0";

if (!AGENT_TOKEN || AGENT_TOKEN.length < 24) {
  console.error("FATAL: Set CAITH_AGENT_TOKEN (>= 24 chars) before starting caithvpn_agent.");
  process.exit(1);
}

const WG_KEY_RE = /^[A-Za-z0-9+/]{42}[AEIMQUYcgkosw048]=$/;
const VPN_IP_RE = /^10\.20\.0\.([2-9]|[1-9][0-9]|1[0-9]{2}|2[0-4][0-9]|25[0-4])$/;

function authorize(req) {
  const header = req.headers.authorization || "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  if (token.length !== AGENT_TOKEN.length) return false;
  return crypto.timingSafeEqual(Buffer.from(token), Buffer.from(AGENT_TOKEN));
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let raw = "";
    req.on("data", (chunk) => {
      raw += chunk;
      if (raw.length > 16384) reject(new Error("Payload too large"));
    });
    req.on("end", () => {
      try {
        resolve(raw ? JSON.parse(raw) : {});
      } catch {
        reject(new Error("Invalid JSON"));
      }
    });
  });
}

const server = http.createServer(async (req, res) => {
  res.setHeader("Content-Type", "application/json");
  if (!authorize(req)) {
    res.statusCode = 401;
    return res.end(JSON.stringify({ error: "Unauthorized" }));
  }

  try {
    if (req.method === "GET" && req.url === "/health") {
      const { stdout } = await execFileAsync("wg", ["show", WG_IFACE, "dump"]);
      const lines = stdout.trim().split("\n");
      const peers = lines.slice(1).map((line) => {
        const [publicKey, , endpoint, allowedIps, latestHandshake, rxBytes, txBytes] = line.split("\t");
        return { publicKey, endpoint, allowedIps, latestHandshake: Number(latestHandshake), rxBytes: Number(rxBytes), txBytes: Number(txBytes) };
      });
      return res.end(JSON.stringify({ ok: true, interface: WG_IFACE, peerCount: peers.length, peers }));
    }

    if (req.method === "POST" && req.url === "/peers/add") {
      const { publicKey, assignedIp, label } = await readJsonBody(req);
      if (!WG_KEY_RE.test(String(publicKey || ""))) {
        res.statusCode = 400;
        return res.end(JSON.stringify({ error: "Invalid WireGuard publicKey" }));
      }
      const cleanIp = String(assignedIp || "").split("/")[0];
      if (!VPN_IP_RE.test(cleanIp)) {
        res.statusCode = 400;
        return res.end(JSON.stringify({ error: "Invalid assignedIp outside 10.20.0.2-254" }));
      }
      const safeLabel = String(label || "peer").replace(/[^a-zA-Z0-9_.-]/g, "_").slice(0, 48);
      await execFileAsync(SYNC_SCRIPT, ["add", publicKey, cleanIp, safeLabel]);
      return res.end(JSON.stringify({ ok: true, publicKey, assignedIp: cleanIp }));
    }

    if (req.method === "POST" && req.url === "/peers/revoke") {
      const { publicKey } = await readJsonBody(req);
      if (!WG_KEY_RE.test(String(publicKey || ""))) {
        res.statusCode = 400;
        return res.end(JSON.stringify({ error: "Invalid WireGuard publicKey" }));
      }
      await execFileAsync(SYNC_SCRIPT, ["revoke", publicKey]);
      return res.end(JSON.stringify({ ok: true, revoked: publicKey }));
    }

    res.statusCode = 404;
    res.end(JSON.stringify({ error: "Not found" }));
  } catch (err) {
    res.statusCode = 500;
    res.end(JSON.stringify({ error: err.message || "Internal agent error" }));
  }
});

server.listen(AGENT_PORT, "127.0.0.1", () => {
  console.log(`CAITHVPN WireGuard agent listening on 127.0.0.1:${AGENT_PORT}`);
});
