# CAITHVPN Security & Privacy Architecture

## 1. Key Generation & Credential Storage
- **Device Keypair**: Generated exclusively on the Android client using `com.wireguard.crypto.KeyPair` (Curve25519).
- **Private Key Protection**: Encrypted at rest with AES-256-GCM using a hardware-backed secret key inside `AndroidKeyStore` (`KeystoreDeviceIdentityStore`). Cloud backup (`android:allowBackup="false"`) is disabled.
- **Zero Server Private Keys in APK**: Server private keys reside strictly on the Ubuntu host (`/etc/wireguard/server_private.key`, mode `0600`). Only the server's Curve25519 **public key** is stored in Firestore (`vpn_servers`).

## 2. Authentication & Zero-Trust Firestore RBAC
- Every user authenticates via Google Sign-In (`CredentialManager` + `GetSignInWithGoogleOption`).
- Firestore rules (`firestore.rules`) enforce:
  - Default-deny catch-all (`allow read, write: if false`).
  - Users can only register themselves as `accountStatus = "PENDING"` and `role = "USER"` without self-assigning an `assignedIp`.
  - Only verified administrators (`isAdmin()`, requiring `email_verified == true` for bootstrapped admin or membership in `/admins/{uid}`) can activate accounts, allocate IPs, configure servers, update `maxUsers`, or revoke peers.
  - Non-approved users cannot even read or list `/vpn_servers`.
  - Immutable `audit_logs` cannot be updated or deleted by anyone via client SDKs.

## 3. Tunnel Security & Anti-Leak Controls
- **Full-Tunnel IPv4 (`0.0.0.0/0`)** and optional **IPv6 Leak Capture (`::/0`)** prevent unencrypted IPv6 fallback leaks on dual-stack Wi-Fi or cellular networks.
- **Genuine Handshake Verification**: `CaithVpnController` verifies `Statistics.peer(serverKey).latestHandshakeEpochMillis() > 0` before reporting `Connected`. If the handshake times out, the tunnel shuts down cleanly and reports `ConnectionFailed`.
- **Real-Time Remote Revocation**: If an admin disables a user or revokes a device peer while connected, the active tunnel disconnects automatically.
