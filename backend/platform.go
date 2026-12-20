package main

// int protect_socket(int fd);
import "C"

import (
	"context"
	"github.com/sagernet/gvisor/pkg/tcpip/stack"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing-tun"
	"github.com/sagernet/sing/common/control"
	"github.com/sagernet/sing/common/logger"
	"github.com/sagernet/sing/common/x/list"
	"golang.org/x/sys/unix"
	"net/netip"
	"os"
	"sync"
)

// VpnService owns routing. The application UID is excluded from capture so
// the peer, bootstrap DNS and direct connections never recurse into the TUN.
type androidPlatform struct {
	fd      int
	monitor androidMonitor
}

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
		return nil, err
	}
	gvisor, ok := device.(tun.GVisorTun)
	if !ok {
		device.Close()
		return nil, os.ErrInvalid
	}
	return &androidTun{GVisorTun: gvisor}, nil
}

// sing-tun v0.9.0-beta.4 wraps even a nil dispatcher in LinkEndpointFilter.
// Detach the underlying endpoint explicitly so its poll loop exits before
// the descriptor can be reused by a later session.
type androidTun struct {
	tun.GVisorTun
	endpoint stack.LinkEndpoint
}

func (t *androidTun) NewEndpoint() (stack.LinkEndpoint, stack.NICOptions, error) {
	ep, options, err := t.GVisorTun.NewEndpoint()
	if err == nil {
		t.endpoint = ep
	}
	return ep, options, err
}

func (t *androidTun) Close() error {
	if t.endpoint != nil && t.endpoint.IsAttached() {
		t.endpoint.Attach(nil)
	}
	return t.GVisorTun.Close()
}

func (*androidPlatform) Initialize(adapter.NetworkManager) error                { return nil }
func (*androidPlatform) UsePlatformInterface() bool                             { return true }
func (*androidPlatform) ProcessPlatformOptions(option.TunPlatformOptions) error { return nil }
func (*androidPlatform) UsePlatformAutoDetectInterfaceControl() bool            { return true }
func (*androidPlatform) AutoDetectInterfaceControl(fd int) error {
	if C.protect_socket(C.int(fd)) == 0 {
		return os.ErrPermission
	}
	return nil
}
func (*androidPlatform) UsePlatformDefaultInterfaceMonitor() bool { return true }
func (p *androidPlatform) CreateDefaultInterfaceMonitor(logger.Logger) tun.DefaultInterfaceMonitor {
	return &p.monitor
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

// The Android app supplies the default interface, as the application UID
// cannot subscribe to netlink. Avoid dispatching callbacks under the lock.
type androidMonitor struct {
	mu        sync.Mutex
	current   *control.Interface
	callbacks list.List[tun.DefaultInterfaceUpdateCallback]
	own       []string
}

func (*androidMonitor) Start() error             { return nil }
func (*androidMonitor) Close() error             { return nil }
func (*androidMonitor) OverrideAndroidVPN() bool { return false }
func (*androidMonitor) AndroidVPNEnabled() bool  { return false }
func (m *androidMonitor) DefaultInterface() *control.Interface {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.current
}
func (m *androidMonitor) RegisterCallback(callback tun.DefaultInterfaceUpdateCallback) *list.Element[tun.DefaultInterfaceUpdateCallback] {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.callbacks.PushBack(callback)
}
func (m *androidMonitor) UnregisterCallback(element *list.Element[tun.DefaultInterfaceUpdateCallback]) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.callbacks.Remove(element)
}
func (m *androidMonitor) RegisterMyInterface(name string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.own = append(m.own, name)
}
func (m *androidMonitor) MyInterfaces() []string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return append([]string(nil), m.own...)
}
func (m *androidMonitor) update(name string, index, mtu int, notify bool) bool {
	m.mu.Lock()
	previous := m.current
	current := &control.Interface{Name: name, Index: index, MTU: mtu}
	m.current = current
	callbacks := m.callbacks.Array()
	m.mu.Unlock()
	if !notify || previous != nil && previous.Name == name && previous.Index == index && previous.MTU == mtu {
		return false
	}
	for _, cb := range callbacks {
		cb(current, 0)
	}
	return len(callbacks) > 0
}
