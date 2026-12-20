// This file is compiled inside the pinned sing-box transport/awg package.
// Keep access to the private AWG device confined to this adapter.
package awg

import (
	"os"

	"github.com/amnezia-vpn/amneziawg-go/v3/device"
)

// BindUpdate serializes against the device's send path and replaces its UDP
// sockets without taking the Android VPN interface down.
func (d *Device) RefreshTransport(rebind bool, keys []string) error {
	if !d.Started() {
		return os.ErrClosed
	}
	if rebind {
		if err := d.awgDevice.BindUpdate(); err != nil {
			return err
		}
	}
	for _, key := range keys {
		var publicKey device.NoisePublicKey
		if err := publicKey.FromHex(key); err != nil {
			return err
		}
		peer := d.awgDevice.LookupPeer(publicKey)
		if peer == nil {
			return os.ErrNotExist
		}
		// Use the normal AWG initiation path, including the peer's rate limit.
		// One unreachable peer must not suppress checks of the other peers.
		_ = peer.SendHandshakeInitiation(false)
	}
	return nil
}
