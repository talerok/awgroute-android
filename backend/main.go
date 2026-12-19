package main

import "C"
import (
	"context"
	"strconv"
	"strings"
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
		cancel()
		if strings.Contains(err.Error(), "rule-set") {
			switch {
			case strings.Contains(err.Error(), "certificate"):
				return 5
			case strings.Contains(err.Error(), "status:"):
				return 6
			case strings.Contains(err.Error(), "lookup"), strings.Contains(err.Error(), "resolve"):
				return 7
			default:
				return 8
			}
		}
		return 4
	}
	if !deadline.Stop() {
		instance.Close()
		return 4
	}
	session.instance, session.cancel = instance, cancel
	return 0
}

//export stopBox
func stopBox() {
	session.Lock()
	defer session.Unlock()
	if session.instance != nil {
		session.cancel()
		session.instance.Close()
		session.instance, session.cancel = nil, nil
	}
}

// Keep the native status (which also contains key material) inside Go.
// Only the newest peer handshake timestamp crosses the JNI boundary.
//
//export lastHandshake
func lastHandshake() C.longlong {
	session.Lock()
	defer session.Unlock()
	if session.instance == nil {
		return 0
	}
	endpoint, ok := session.instance.Endpoint().Get("vpn")
	if !ok {
		return 0
	}
	device, ok := endpoint.(*awg.Endpoint)
	if !ok {
		return 0
	}
	status, err := device.IpcGet()
	if err != nil {
		return 0
	}
	var latest int64
	for line := range strings.SplitSeq(status, "\n") {
		if raw, ok := strings.CutPrefix(line, "last_handshake_time_sec="); ok {
			stamp, _ := strconv.ParseInt(raw, 10, 64)
			latest = max(latest, stamp)
		}
	}
	return C.longlong(latest)
}
