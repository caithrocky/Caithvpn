#!/usr/bin/env bash
set -euo pipefail

# CAITHVPN Ubuntu WireGuard Server Installer
# Configures wg0 (10.20.0.1/24), IPv4 forwarding, NAT masquerading, peer isolation,
# DNS forwarding (unbound), UFW firewall, systemd persistence, and CGNAT/public IP detection.

if [[ $EUID -ne 0 ]]; then
  echo "Please run as root (sudo WG_PORT=51820 ./install_wireguard_server.sh)"
  exit 1
fi

WG_PORT="${WG_PORT:-51820}"
WG_IFACE="${WG_IFACE:-wg0}"
WG_SUBNET="10.20.0.0/24"
WG_SERVER_IP="10.20.0.1/24"

if ! [[ "$WG_PORT" =~ ^[0-9]+$ ]] || (( WG_PORT < 1024 || WG_PORT > 65535 )); then
  echo "Invalid WG_PORT: $WG_PORT (must be 1024-65535)"
  exit 1
fi

WAN_IFACE=$(ip -o -4 route show to default | awk '{print $5; exit}')
if [[ -z "$WAN_IFACE" ]]; then
  echo "Could not auto-detect default WAN interface. Set WAN_IFACE env var and retry."
  exit 1
fi
LOCAL_WAN_IP=$(ip -o -4 addr show dev "$WAN_IFACE" | awk '{print $4}' | cut -d/ -f1 | head -n1)

echo "[1/6] Installing WireGuard, UFW, Unbound DNS forwarder, and diagnostics tools..."
apt-get update -qq
DEBIAN_FRONTEND=noninteractive apt-get install -y -qq wireguard wireguard-tools ufw unbound curl jq iproute2

echo "[2/6] Generating server Curve25519 keypair (kept strictly on server)..."
mkdir -p /etc/wireguard
chmod 700 /etc/wireguard
if [[ ! -f /etc/wireguard/server_private.key ]]; then
  umask 077
  wg genkey | tee /etc/wireguard/server_private.key | wg pubkey > /etc/wireguard/server_public.key
fi
SERVER_PRIV_KEY=$(cat /etc/wireguard/server_private.key)
SERVER_PUB_KEY=$(cat /etc/wireguard/server_public.key)

echo "[3/6] Enabling persistent IPv4 forwarding & disabling ICMP redirects..."
cat > /etc/sysctl.d/99-caithvpn.conf <<EOF
net.ipv4.ip_forward=1
net.ipv4.conf.all.send_redirects=0
net.ipv4.conf.default.send_redirects=0
EOF
sysctl --system >/dev/null

echo "[4/6] Configuring local DNS forwarder (Unbound on 10.20.0.1)..."
cat > /etc/unbound/unbound.conf.d/caithvpn.conf <<EOF
server:
    interface: 127.0.0.1
    interface: 10.20.0.1
    access-control: 127.0.0.0/8 allow
    access-control: 10.20.0.0/24 allow
    hide-identity: yes
    hide-version: yes
    qname-minimisation: yes
forward-zone:
    name: "."
    forward-addr: 1.1.1.1@853#cloudflare-dns.com
    forward-addr: 9.9.9.9@853#dns.quad9.net
EOF
systemctl enable --now unbound || true

echo "[5/6] Writing /etc/wireguard/${WG_IFACE}.conf with NAT & peer isolation..."
if [[ ! -f "/etc/wireguard/${WG_IFACE}.conf" ]]; then
  cat > "/etc/wireguard/${WG_IFACE}.conf" <<EOF
[Interface]
Address = ${WG_SERVER_IP}
ListenPort = ${WG_PORT}
PrivateKey = ${SERVER_PRIV_KEY}
SaveConfig = false

PostUp = sysctl -w net.ipv4.ip_forward=1
PostUp = iptables -A FORWARD -i ${WG_IFACE} -o ${WAN_IFACE} -j ACCEPT
PostUp = iptables -A FORWARD -i ${WAN_IFACE} -o ${WG_IFACE} -m state --state RELATED,ESTABLISHED -j ACCEPT
PostUp = iptables -I FORWARD -i ${WG_IFACE} -o ${WG_IFACE} -j DROP
PostUp = iptables -t nat -A POSTROUTING -s ${WG_SUBNET} -o ${WAN_IFACE} -j MASQUERADE

PostDown = iptables -D FORWARD -i ${WG_IFACE} -o ${WAN_IFACE} -j ACCEPT
PostDown = iptables -D FORWARD -i ${WAN_IFACE} -o ${WG_IFACE} -m state --state RELATED,ESTABLISHED -j ACCEPT
PostDown = iptables -D FORWARD -i ${WG_IFACE} -o ${WG_IFACE} -j DROP
PostDown = iptables -t nat -D POSTROUTING -s ${WG_SUBNET} -o ${WAN_IFACE} -j MASQUERADE
EOF
  chmod 600 "/etc/wireguard/${WG_IFACE}.conf"
fi

echo "[6/6] Configuring UFW firewall and enabling wg-quick@${WG_IFACE}..."
ufw allow "${WG_PORT}/udp" comment "CAITHVPN WireGuard"
ufw allow in on "${WG_IFACE}" to any port 53 proto udp comment "CAITHVPN DNS"
ufw allow in on "${WG_IFACE}" to any port 53 proto tcp comment "CAITHVPN DNS TCP"
ufw --force enable || true

systemctl enable "wg-quick@${WG_IFACE}"
systemctl restart "wg-quick@${WG_IFACE}"

PUBLIC_IPV4=$(curl -4 -fsS --max-time 5 https://api.ipify.org || echo "UNAVAILABLE")
PUBLIC_IPV6=$(curl -6 -fsS --max-time 5 https://api64.ipify.org || echo "UNAVAILABLE")

echo ""
echo "================================================================="
echo "CAITHVPN WireGuard Server Installed"
echo "================================================================="
echo "Server Public Key : ${SERVER_PUB_KEY}"
echo "Listen Port       : ${WG_PORT}/udp"
echo "WAN Interface     : ${WAN_IFACE} (local IP: ${LOCAL_WAN_IP})"
echo "Detected Public v4: ${PUBLIC_IPV4}"
echo "Detected Public v6: ${PUBLIC_IPV6}"
echo ""
if [[ "$LOCAL_WAN_IP" =~ ^(10\.|172\.(1[6-9]|2[0-9]|3[0-1])\.|192\.168\.|100\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\.) ]]; then
  echo "WARNING: Local WAN IP (${LOCAL_WAN_IP}) is behind NAT/CGNAT."
  echo "- If your home router has a real public IPv4 (${PUBLIC_IPV4}), forward UDP port ${WG_PORT} -> ${LOCAL_WAN_IP}:${WG_PORT}."
  echo "- If your ISP uses CGNAT (100.64.0.0/10 or shared public IP), inbound UDP to your home router will NOT work directly."
  echo "  In that case, deploy a lightweight VPS WireGuard relay (see /docs/SETUP_AND_NETWORKING.md)."
fi
echo "Do NOT declare remote connectivity working until an external client completes a real WireGuard handshake!"
