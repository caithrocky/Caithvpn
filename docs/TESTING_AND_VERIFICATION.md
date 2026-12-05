# CAITHVPN Testing & Verification Guide

## 1. Local Automated Tests
Run all Android unit & Robolectric tests:
```bash
gradle :app:testDebugUnitTest
```

Run Firestore zero-trust security rules test suite against the Firestore emulator:
```bash
FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js
```

## 2. Build Debug & Release APKs
```bash
gradle :app:assembleDebug
gradle :app:assembleRelease
```

## 3. Live End-to-End WireGuard Verification Checklist (Requires Physical Device + Reachable Ubuntu Server)
Note: In the cloud build container without an external Ubuntu WireGuard server or ADB hardware device, live packet forwarding cannot be exercised directly and must be verified on your real devices:
1. Install the signed APK on two Android devices (Android 14+ verified for `specialUse` FGS).
2. Sign in with the Admin account (`nuafala2@gmail.com`) -> **Admin Console -> Server & Limits** -> enter your Ubuntu server's reachable endpoint IP/DDNS, port `51820`, and `server_public.key`.
3. Sign in on a friend's device -> register device -> approve & assign `10.20.0.2` in Admin Console.
4. Tap **CONNECT** -> accept Android's `VpnService` consent dialog.
5. Verify on the Ubuntu server (`sudo wg show wg0`) that `latest handshake` updates and `transfer` counters increment.
6. Verify external IP (`https://api.ipify.org`) matches the owner's gateway IP, DNS queries resolve, and switching between Wi-Fi and Safaricom/Airtel/Telkom mobile data triggers `Reconnecting` -> `Connected`.
7. Revoke the peer in Admin Console -> confirm the Android client immediately disconnects.
