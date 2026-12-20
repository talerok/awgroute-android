package main

import (
	"context"
	"crypto/x509"
	"errors"
	"net"
	"slices"
	"strconv"
	"strings"
)

// Some upstream rule-set errors expose only a formatted status. Keep the
// compatibility fallback here, after checking typed causes.
func classifyStartError(err error, timedOut bool) int {
	var networkError net.Error
	var unknown x509.UnknownAuthorityError
	var invalid x509.CertificateInvalidError
	var mismatch x509.HostnameError
	if errors.As(err, &unknown) || errors.As(err, &invalid) || errors.As(err, &mismatch) {
		return 5
	}
	if timedOut || errors.Is(err, context.DeadlineExceeded) {
		return 9
	}
	message := err.Error()
	if strings.Contains(message, "rule-set") {
		switch {
		case strings.Contains(message, "certificate"):
			return 5
		case strings.Contains(message, "status: 5"), strings.Contains(message, "status: 429"):
			return 9
		case strings.Contains(message, "status:"):
			return 6
		case errors.As(err, &networkError), strings.Contains(message, "lookup"), strings.Contains(message, "resolve"):
			return 7
		default:
			return 8
		}
	}
	if errors.As(err, &networkError) {
		return 9
	}
	return 4
}

type peerSample struct {
	key               string
	handshake, rx, tx int64
}

func parseSamples(status string) []peerSample {
	var samples []peerSample
	for line := range strings.SplitSeq(status, "\n") {
		name, raw, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		if name == "public_key" {
			samples = append(samples, peerSample{key: raw})
			continue
		}
		if len(samples) == 0 {
			continue
		}
		peer := &samples[len(samples)-1]
		switch name {
		case "last_handshake_time_sec":
			peer.handshake, _ = strconv.ParseInt(raw, 10, 64)
		case "rx_bytes":
			peer.rx, _ = strconv.ParseInt(raw, 10, 64)
		case "tx_bytes":
			peer.tx, _ = strconv.ParseInt(raw, 10, 64)
		}
	}
	slices.SortFunc(samples, func(a, b peerSample) int { return strings.Compare(a.key, b.key) })
	return samples
}
