// Isolated AWG peer for emulator tests. It has no forwarding or external HTTP access.
package main

import (
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"log"
	"net"
	"net/http"
	"net/netip"
	"os"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun/netstack"
)

func check(err error) {
	if err != nil {
		log.Fatal(err)
	}
}

func main() {
	serverKey, err := ecdh.X25519().GenerateKey(rand.Reader)
	check(err)
	clientKey, err := ecdh.X25519().GenerateKey(rand.Reader)
	check(err)
	tun, stack, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.55.0.1")}, nil, 1376)
	check(err)
	dev := device.NewDevice(tun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, ""))
	check(dev.IpcSet(fmt.Sprintf("private_key=%x\nlisten_port=52181\npublic_key=%x\nallowed_ip=10.55.0.2/32\n", serverKey.Bytes(), clientKey.PublicKey().Bytes())))
	check(dev.Up())
	listener, err := stack.ListenTCP(&net.TCPAddr{Port: 8080})
	check(err)
	httpServer := &http.Server{ReadHeaderTimeout: 5 * time.Second, Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { fmt.Fprintln(w, "AwgRoute wake OK") })}
	go func() { check(httpServer.Serve(listener)) }()
	server := &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 52181}
	sock, err := net.ListenUDP("udp4", &net.UDPAddr{IP: server.IP, Port: 52182})
	check(err)
	profile := fmt.Sprintf("[Interface]\nPrivateKey = %s\nAddress = 10.55.0.2/32\nDNS = 10.55.0.1\n[Peer]\nPublicKey = %s\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = 10.0.2.2:52182\nPersistentKeepalive = 10\n", base64.StdEncoding.EncodeToString(clientKey.Bytes()), base64.StdEncoding.EncodeToString(serverKey.PublicKey().Bytes()))
	check(os.WriteFile("Wake.conf", []byte(profile), 0600))
	var client *net.UDPAddr
	expired := 0
	buf := make([]byte, 65535)
	log.Println("ready", os.Getpid())
	for {
		n, src, err := sock.ReadFromUDP(buf)
		check(err)
		if _, err := os.Stat("expire"); err == nil && client != nil {
			expired = client.Port
			check(os.Remove("expire"))
			log.Println("expired", expired)
		}
		if src.Port == 52181 {
			if client != nil && client.Port != expired {
				_, err = sock.WriteToUDP(buf[:n], client)
				check(err)
			}
			continue
		}
		if src.Port == expired {
			continue
		}
		if client == nil || client.Port != src.Port {
			log.Println("client", src.Port)
		}
		client = src
		_, err = sock.WriteToUDP(buf[:n], server)
		check(err)
	}
}
