#!/usr/bin/env bash
set -euo pipefail

# CAITHVPN Peer Management & Monitoring Helper (no arbitrary shell execution)
# Usage:
#   ./caithvpn_peer_sync.sh add <PUBLIC_KEY> <ASSIGNED_IP_32> [LABEL]
#   ./caithvpn_peer_sync.sh revoke <PUBLIC_KEY>
#   ./caithvpn_peer_sync.sh status

WG_IFACE="${WG_IFACE:-wg0}"
WG_CONF="/etc/wireguard/${WG_IFACE}.conf"

validate_wg_key() {
  local key="$1"
  if ! [[ "$key" =~ ^[A-Za-z0-9+/]{42}[AEIMQUYcgkosw048]=$ ]]; then
    echo "Invalid WireGuard Base64 public key format" >&2
    exit 1
  fi
}

validate_vpn_ip() {
  local ip="${1%/32}"
  if ! [[ "$ip" =~ ^10\.20\.0\.([2-9]|[1-9][0-9]|1[0-9]{2}|2[0-4][0-9]|25[0-4])$ ]]; then
    echo "Invalid VPN IP '$1' (must be in 10.20.0.2 - 10.20.0.254)" >&2
    exit 1
  fi
}

CMD="${1:-status}"
case "$CMD" in
  add)
    PUB="${2:-}"
    IP="${3:-}"
    LABEL="${4:-peer}"
    validate_wg_key "$PUB"
    validate_vpn_ip "$IP"
    CLEAN_IP="${IP%/32}/32"

    wg set "$WG_IFACE" peer "$PUB" allowed-ips "$CLEAN_IP"
    # Persist safely into wg0.conf without duplicating peer block
    python3 - "$WG_CONF" "$PUB" "$CLEAN_IP" "$LABEL" <<'PY'
import sys, re
conf_path, pub, ip, label = sys.argv[1:5]
with open(conf_path, "r") as f:
    text = f.read()
# Remove existing peer block for this public key if present
blocks = re.split(r'(?=\[Peer\])', text)
kept = [b for b in blocks if pub not in b]
new_block = f"\n[Peer]\n# {label}\nPublicKey = {pub}\nAllowedIPs = {ip}\n"
with open(conf_path, "w") as f:
    f.write("".join(kept).rstrip() + "\n" + new_block)
PY
    echo "Added/updated peer $PUB -> $CLEAN_IP"
    ;;
  revoke)
    PUB="${2:-}"
    validate_wg_key "$PUB"
    wg set "$WG_IFACE" peer "$PUB" remove || true
    python3 - "$WG_CONF" "$PUB" <<'PY'
import sys, re
conf_path, pub = sys.argv[1:3]
with open(conf_path, "r") as f:
    text = f.read()
blocks = re.split(r'(?=\[Peer\])', text)
kept = [b for b in blocks if pub not in b]
with open(conf_path, "w") as f:
    f.write("".join(kept).rstrip() + "\n")
PY
    echo "Revoked peer $PUB"
    ;;
  status)
    wg show "$WG_IFACE"
    ;;
  *)
    echo "Usage: $0 {add <pub> <ip>|revoke <pub>|status}" >&2
    exit 1
    ;;
esac
