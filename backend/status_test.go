package main

import (
	"context"
	"crypto/x509"
	"errors"
	"fmt"
	"testing"
)

func TestStartErrorContract(t *testing.T) {
	for _, tc := range []struct {
		cause error
		code  int
	}{
		{fmt.Errorf("fetch: %w", context.DeadlineExceeded), 9},
		{fmt.Errorf("tls: %w", x509.UnknownAuthorityError{}), 5},
		{errors.New("rule-set: unexpected status: 429 Too Many Requests"), 9},
		{errors.New("rule-set: unexpected status: 503 Service Unavailable"), 9},
		{errors.New("rule-set: unexpected status: 404 Not Found"), 6},
		{errors.New("rule-set: invalid payload"), 8},
		{errors.New("invalid data"), 4},
	} {
		if got := classifyStartError(tc.cause, false); got != tc.code {
			t.Errorf("want %d got %d", tc.code, got)
		}
	}
}
func TestPeerOrderAndIsolation(t *testing.T) {
	a := "public_key=a\nlast_handshake_time_sec=20\nrx_bytes=40\ntx_bytes=60\n"
	b := "public_key=b\nlast_handshake_time_sec=0\nrx_bytes=0\ntx_bytes=75\n"
	for _, input := range []string{a + b, b + a} {
		p := parseSamples("private_key=ignored\n" + input)
		if len(p) != 2 || p[0].handshake != 20 || p[0].rx != 40 || p[1].rx != 0 || p[1].tx != 75 {
			t.Fatal("unstable peer sample")
		}
	}
}
