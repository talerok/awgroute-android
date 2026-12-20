#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$root/.build"
stage="$(mktemp -d "$root/.build/test-peer.XXXXXXXX")"
trap 'rm -rf -- "$stage"' EXIT
version="github.com/hoaxisr/amneziawg-go/v3@v3.1.0-awgm.2"
go mod download "$version"
cp -R "$(go env GOMODCACHE)/$version/." "$stage/"
cd "$stage"
chmod -R u+w .
# Limit both the relay and WireGuard UDP listeners to loopback.
sed 's/network, ":"+strconv.Itoa(port)/network, map[string]string{"udp4":"127.0.0.1:", "udp6":"[::1]:"}[network]+strconv.Itoa(port)/' conn/bind_std.go >bind.tmp
grep -q '127.0.0.1:' bind.tmp
mv bind.tmp conn/bind_std.go
mkdir -p cmd/testpeer
cp "$root/scripts/peer/main.go" cmd/testpeer/
go build -o peer ./cmd/testpeer
echo "$stage"
./peer &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' TERM INT
wait "$pid"
