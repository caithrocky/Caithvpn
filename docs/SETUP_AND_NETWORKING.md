# CAITHVPN Server, Networking & Deployment Guide

## 1. Ubuntu WireGuard Server Setup (10.20.0.0/24)
Run on Ubuntu 22.04/24.04 serving as your home gateway or relay:

```bash
chmod +x server/install_wireguard_server.sh server/caithvpn_peer_sync.sh
sudo WG_PORT=51820 ./server/install_wireguard_server.sh
```

What this configures:
- Interface `wg0` with server address `10.20.0.1/24` (clients `10.20.0.2`–`10.20.0.11`, expandable up to `.254`).
- Persistent IPv4 forwarding (`/etc/sysctl.d/99-caithvpn.conf`).
- NAT masquerading (`iptables -t nat -A POSTROUTING -s 10.20.0.0/24 -o <WAN> -j MASQUERADE`).
- Strict **peer isolation** (`iptables -I FORWARD -i wg0 -o wg0 -j DROP`) so connected friends cannot scan each other's devices.
- Unbound local DNS forwarder listening on `10.20.0.1:53` (DNS-over-TLS upstream to `1.1.1.1` / `9.9.9.9`).
- UFW firewall opening only `WG_PORT/udp` (and DNS on `wg0`).
- `systemd` persistence via `wg-quick@wg0`.

## 2. Home Router, CGNAT & Dynamic IP Realities
1. **Home Router**: Most consumer Wi-Fi routers do **not** run WireGuard natively. The Ubuntu machine behind the router runs WireGuard (`wg0`).
2. **Router Port Forwarding**: Forward UDP port `51820` (or your chosen `WG_PORT`) from your home router to the Ubuntu server's LAN IP.
3. **Dynamic Public IP**: Home ISPs often rotate public IPv4 addresses. Configure a Dynamic DNS (DDNS) hostname (e.g., DuckDNS or Cloudflare DDNS cron) as `endpointHost` in the Admin Console -> Server & Limits.
4. **CGNAT Detection (CRITICAL)**: Many fiber/LTE home ISPs place subscribers behind Carrier-Grade NAT (`100.64.0.0/10` or shared public IPv4). If `install_wireguard_server.sh` warns that your WAN IP is behind CGNAT (or your router's WAN IP differs from `api.ipify.org`), direct inbound UDP to home will **fail** at the WireGuard handshake stage.
   - **Alternative Relay Architecture for CGNAT**: Rent a minimal Linux VPS with a public IPv4 address. Run WireGuard on the VPS (`10.20.0.1`), connect your home Ubuntu server as a WireGuard exit/gateway peer (`PersistentKeepalive = 25`), or terminate client WireGuard tunnels on the VPS and route selectively to home.
5. **Do Not Assume Reachability**: Use the in-app **Help & Diagnostics -> Run Network & Reachability Test** and verify a real cryptographic handshake in `wg show wg0` before sharing access.

## 3. Mobile Carrier Compatibility (Safaricom, Airtel, Telkom, Wi-Fi)
- CAITHVPN uses standard WireGuard UDP transport (`PersistentKeepalive = 25`, configurable port and MTU `1280`–`1500`).
- No carrier-specific APN tricks or billing bypasses are used.
- **Carrier Data Notice**: Standard mobile operator data charges still apply when connecting over Safaricom, Airtel, or Telkom cellular networks.

## 4. Trusted Cloud Functions Provisioning Backend (`/backend/functions`)
1. Install dependencies & deploy from `/backend/functions`:
   ```bash
   cd backend/functions && npm install
   firebase functions:secrets:set WG_AGENT_TOKEN
   firebase deploy --only functions
   ```
2. On the Ubuntu WireGuard host, run the local WireGuard control agent behind a reverse proxy (e.g., Caddy/Nginx TLS) or secure tunnel:
   ```bash
   CAITH_AGENT_TOKEN="<same-secret>" node server/caithvpn_agent.mjs
   ```
3. Set the HTTPS Cloud Functions base URL in **Admin Console -> Server & Limits -> Cloud Functions Provisioning HTTPS URL**.
