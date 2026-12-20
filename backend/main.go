package main

import "C"
import (
	"context"
	"errors"
	"os"
	"sync"
	"time"
	"unsafe"

	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/adapter/certificate"
	"github.com/sagernet/sing-box/adapter/endpoint"
	"github.com/sagernet/sing-box/adapter/inbound"
	"github.com/sagernet/sing-box/adapter/outbound"
	services "github.com/sagernet/sing-box/adapter/service"
	"github.com/sagernet/sing-box/dns"
	"github.com/sagernet/sing-box/dns/transport"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing-box/protocol/awg"
	"github.com/sagernet/sing-box/protocol/direct"
	"github.com/sagernet/sing-box/protocol/tun"
	"github.com/sagernet/sing/common/json"
	"github.com/sagernet/sing/service"
)

func main() {}

var session struct {
	sync.Mutex
	instance *box.Box
	monitor  *androidMonitor
	cancel   context.CancelFunc
}

// A stop request must be able to interrupt a rule-set download even when
// startBox owns the session lock. Closing the TUN stays on the engine thread.
var pending struct {
	sync.Mutex
	cancel context.CancelFunc
}

//export cancelStart
func cancelStart() {
	pending.Lock()
	defer pending.Unlock()
	if pending.cancel != nil {
		pending.cancel()
	}
}

// Register only protocols that the typed configuration can produce.
func engineContext(fd int) context.Context {
	in, out, endpoints := inbound.NewRegistry(), outbound.NewRegistry(), endpoint.NewRegistry()
	tun.RegisterInbound(in)
	direct.RegisterOutbound(out)
	awg.RegisterEndpoint(endpoints)
	servers := dns.NewTransportRegistry()
	registerBootstrap(servers)
	transport.RegisterUDP(servers)
	ctx := box.Context(context.Background(), in, out, endpoints, servers, services.NewRegistry(), certificate.NewRegistry())
	return service.ContextWith[adapter.PlatformInterface](ctx, &androidPlatform{fd: fd})
}

//export startBox
func startBox(fd C.int, data unsafe.Pointer, length C.int) C.int {
	session.Lock()
	defer session.Unlock()
	if session.instance != nil {
		return 1
	}
	ctx, cancel := context.WithCancel(engineContext(int(fd)))
	pending.Lock()
	pending.cancel = cancel
	pending.Unlock()
	defer func() {
		pending.Lock()
		pending.cancel = nil
		pending.Unlock()
	}()
	deadline := time.AfterFunc(45*time.Second, cancel)
	defer deadline.Stop()
	options, err := json.UnmarshalExtendedContext[option.Options](ctx, C.GoBytes(data, length))
	if err != nil {
		cancel()
		return 2
	}
	instance, err := box.New(box.Options{Context: ctx, Options: options})
	if err != nil {
		cancel()
		return 3
	}
	if err = instance.Start(); err != nil {
		timedOut := ctx.Err() != nil
		cancel()
		return C.int(classifyStartError(err, timedOut))
	}
	if !deadline.Stop() {
		instance.Close()
		return 9
	}
	session.instance, session.cancel = instance, cancel
	session.monitor = &service.FromContext[adapter.PlatformInterface](ctx).(*androidPlatform).monitor
	return 0
}

//export stopBox
func stopBox() C.int {
	session.Lock()
	defer session.Unlock()
	if session.instance != nil {
		session.cancel()
		err := session.instance.Close()
		session.instance, session.cancel, session.monitor = nil, nil, nil
		if err != nil && !errors.Is(err, os.ErrClosed) && !errors.Is(err, context.Canceled) {
			return 1
		}
	}
	return 0
}

//export validateBox
func validateBox(data unsafe.Pointer, length C.int) C.int {
	_, err := json.UnmarshalExtendedContext[option.Options](engineContext(-1), C.GoBytes(data, length))
	if err != nil {
		return 2
	}
	return 0
}

// IpcGet contains secret fields and its peer order is unspecified. Keys stay
// inside Go. A fixed session has a stable sort order even if the map changes.
func readPeers() (*awg.Endpoint, []peerSample) {
	if session.instance == nil {
		return nil, nil
	}
	endpoint, ok := session.instance.Endpoint().Get("vpn")
	if !ok {
		return nil, nil
	}
	dev, ok := endpoint.(*awg.Endpoint)
	if !ok {
		return nil, nil
	}
	status, err := dev.IpcGet()
	if err != nil {
		return nil, nil
	}
	return dev, parseSamples(status)
}

//export peerStats
func peerStats(out *C.longlong, capacity C.int) C.int {
	session.Lock()
	defer session.Unlock()
	_, samples := readPeers()
	if len(samples) == 0 || len(samples)*3 > int(capacity) {
		return 0
	}
	values := unsafe.Slice(out, int(capacity))
	for i, peer := range samples {
		values[i*3], values[i*3+1], values[i*3+2] = C.longlong(peer.handshake), C.longlong(peer.rx), C.longlong(peer.tx)
	}
	return C.int(len(samples) * 3)
}

//export updateInterface
func updateInterface(name *C.char, index, mtu, notify C.int) C.int {
	session.Lock()
	defer session.Unlock()
	if session.monitor != nil && session.monitor.update(C.GoString(name), int(index), int(mtu), notify != 0) {
		return 1
	}
	return 0
}

//export refreshTransport
func refreshTransport(rebind C.int, mask C.ulonglong) C.int {
	session.Lock()
	defer session.Unlock()
	dev, samples := readPeers()
	if len(samples) == 0 {
		return 0
	}
	var keys []string
	for i, p := range samples {
		if uint64(mask)&(uint64(1)<<i) != 0 {
			keys = append(keys, p.key)
		}
	}
	if rebind == 1 {
		session.instance.Network().ResetNetwork(context.Background())
	}
	if err := dev.RefreshTransport(rebind != 0, keys); err != nil {
		return 0
	}
	return 1
}
