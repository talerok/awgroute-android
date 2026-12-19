package main

import (
	"context"
	"net"
	"os"
	"strings"

	wire "github.com/miekg/dns"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/constant"
	"github.com/sagernet/sing-box/dns"
	"github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing-box/option"
)

// Use Android's resolver (cgo) for bootstrap hosts. There is no resolv.conf
// on Android. DNS captured from client apps uses the separate VPN transport.
type bootstrap struct{ dns.TransportAdapter }

func registerBootstrap(registry *dns.TransportRegistry) {
	dns.RegisterTransport[option.LocalDNSServerOptions](registry, constant.DNSTypeLocal,
		func(_ context.Context, _ log.ContextLogger, tag string, options option.LocalDNSServerOptions) (adapter.DNSTransport, error) {
			return &bootstrap{dns.NewTransportAdapterWithLocalOptions(constant.DNSTypeLocal, tag, options)}, nil
		})
}

func (*bootstrap) Start(adapter.StartStage) error { return nil }
func (*bootstrap) Close() error                   { return nil }
func (*bootstrap) Reset()                         {}

func (*bootstrap) Exchange(ctx context.Context, msg *wire.Msg) (*wire.Msg, error) {
	if len(msg.Question) != 1 {
		return nil, os.ErrInvalid
	}
	q := msg.Question[0]
	var family string
	switch q.Qtype {
	case wire.TypeA:
		family = "ip4"
	case wire.TypeAAAA:
		family = "ip6"
	default:
		return nil, os.ErrInvalid
	}
	addresses, err := net.DefaultResolver.LookupNetIP(ctx, family, strings.TrimSuffix(q.Name, "."))
	if err != nil {
		return nil, err
	}
	return dns.FixedResponse(msg.Id, q, addresses, constant.DefaultDNSTTL), nil
}

func (b *bootstrap) ExchangeAsync(ctx context.Context, msg *wire.Msg, done func(*wire.Msg, error)) {
	go func() { done(b.Exchange(ctx, msg)) }()
}
