package main

import (
	"context"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing-tun"
	"github.com/sagernet/sing/common/control"
	"github.com/sagernet/sing/common/logger"
	"github.com/sagernet/sing/common/x/list"
	"golang.org/x/sys/unix"
	"net/netip"
	"os"
)

// VpnService owns routing. The application UID is excluded from capture so
// the peer, bootstrap DNS and direct connections never recurse into the TUN.
type androidPlatform struct{ fd int }

func (p *androidPlatform) OpenInterface(o *tun.Options, _ option.TunPlatformOptions) (tun.Tun, error) {
	fd, err := unix.Dup(p.fd)
	if err != nil {
		return nil, err
	}
	unix.CloseOnExec(fd)
	o.FileDescriptor = fd
	// Android removes the routes and addresses on the final close. Asking
	// sing-tun to change them through netlink is invalid for this UID.
	o.EXP_ExternalConfiguration = true
	device, err := tun.New(*o)
	if err != nil {
		unix.Close(fd)
	}
	return device, err
}

func (*androidPlatform) Initialize(adapter.NetworkManager) error                { return nil }
func (*androidPlatform) UsePlatformInterface() bool                             { return true }
func (*androidPlatform) ProcessPlatformOptions(option.TunPlatformOptions) error { return nil }
func (*androidPlatform) UsePlatformAutoDetectInterfaceControl() bool            { return false }
func (*androidPlatform) AutoDetectInterfaceControl(int) error                   { return os.ErrInvalid }
func (*androidPlatform) UsePlatformDefaultInterfaceMonitor() bool               { return true }
func (*androidPlatform) CreateDefaultInterfaceMonitor(logger.Logger) tun.DefaultInterfaceMonitor {
	return &androidMonitor{}
}
func (*androidPlatform) UsePlatformNetworkInterfaces() bool { return false }
func (*androidPlatform) NetworkInterfaces() ([]adapter.NetworkInterface, error) {
	return nil, os.ErrInvalid
}
func (*androidPlatform) UnderNetworkExtension() bool                     { return false }
func (*androidPlatform) NetworkExtensionIncludeAllNetworks() bool        { return false }
func (*androidPlatform) ClearDNSCache()                                  {}
func (*androidPlatform) MyInterfaceAddress() []netip.Addr                { return nil }
func (*androidPlatform) UsePlatformWIFIMonitor() bool                    { return false }
func (*androidPlatform) RequestPermissionForWIFIState() error            { return os.ErrInvalid }
func (*androidPlatform) ReadWIFIState(context.Context) adapter.WIFIState { return adapter.WIFIState{} }
func (*androidPlatform) UsePlatformConnectionOwnerFinder() bool          { return false }
func (*androidPlatform) FindConnectionOwner(*adapter.FindConnectionOwnerRequest) (*adapter.ConnectionOwner, error) {
	return nil, os.ErrInvalid
}
func (*androidPlatform) UsePlatformNotification() bool                { return false }
func (*androidPlatform) SendNotification(*adapter.Notification) error { return os.ErrInvalid }
func (*androidPlatform) CancelNotification(string, int32) error       { return os.ErrInvalid }
func (*androidPlatform) UsePlatformNeighborResolver() bool            { return false }
func (*androidPlatform) StartNeighborMonitor(adapter.NeighborUpdateListener) error {
	return os.ErrInvalid
}
func (*androidPlatform) CloseNeighborMonitor(adapter.NeighborUpdateListener) error { return nil }
func (*androidPlatform) UsePlatformShell() bool                                    { return false }
func (*androidPlatform) CheckPlatformShell() error                                 { return os.ErrInvalid }
func (*androidPlatform) OpenShellSession(*adapter.PlatformUser, string, []string, string, int32, int32) (adapter.ShellSession, error) {
	return nil, os.ErrInvalid
}
func (*androidPlatform) LookupUser(string) (*adapter.PlatformUser, error) { return nil, os.ErrInvalid }
func (*androidPlatform) LookupSFTPServer() (string, error)                { return "", os.ErrInvalid }
func (*androidPlatform) ReadSystemSSHHostKey() ([]byte, error)            { return nil, os.ErrInvalid }
func (*androidPlatform) TailscaleHostname() string                        { return "" }
func (*androidPlatform) UsePlatformBridge() bool                          { return false }
func (*androidPlatform) CreateBridge(adapter.BridgeOptions) (adapter.BridgeSession, error) {
	return nil, os.ErrInvalid
}

// The Android app monitors connectivity. Netlink is not available to the
// application UID. Sing-box still queries its monitor for interface metadata.
type androidMonitor struct{}

func (*androidMonitor) Start() error                         { return nil }
func (*androidMonitor) Close() error                         { return nil }
func (*androidMonitor) DefaultInterface() *control.Interface { return nil }
func (*androidMonitor) OverrideAndroidVPN() bool             { return false }
func (*androidMonitor) AndroidVPNEnabled() bool              { return false }
func (*androidMonitor) RegisterCallback(tun.DefaultInterfaceUpdateCallback) *list.Element[tun.DefaultInterfaceUpdateCallback] {
	return nil
}
func (*androidMonitor) UnregisterCallback(*list.Element[tun.DefaultInterfaceUpdateCallback]) {}
func (*androidMonitor) RegisterMyInterface(string)                                           {}
func (*androidMonitor) MyInterfaces() []string                                               { return nil }
