package client

import (
	"context"
	"crypto/subtle"
	"crypto/tls"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"os"
	"strings"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun/netstack"
	"github.com/ignotusnemo/paramo1d/tunnel/internal/idleconn"
)

// UserConfig is a WireGuard (or AmneziaWG) configuration the person imported from their own VPN provider.
// Only the wallet's own connections use it. There is no fallback to any other server: if the person's VPN
// is unreachable, connections through it fail and the app decides what to do (see the Android side).
type UserConfig struct {
	PrivateKey   string            `json:"private_key"` // hex, 32 bytes
	Addresses    []string          `json:"addresses"`   // the interface's own addresses (CIDR or bare IP)
	DNS          []string          `json:"dns"`         // resolvers reached through the tunnel
	PeerKey      string            `json:"peer_public_key"`
	PresharedKey string            `json:"preshared_key"` // hex, optional
	Endpoint     string            `json:"endpoint"`      // IP:port (the app resolves a host name before starting)
	Keepalive    int               `json:"keepalive"`     // seconds, 0 = off
	MTU          int               `json:"mtu"`           // 0 = 1280
	Parameters   map[string]string `json:"parameters"`    // AmneziaWG obfuscation values, if the provider uses them
}

func hexKey(value string, optional bool) (string, error) {
	if optional && value == "" {
		return "", nil
	}
	b, e := hex.DecodeString(value)
	if e != nil || len(b) != 32 {
		return "", errors.New("invalid VPN key")
	}
	return value, nil
}

// ValidateUser checks everything that can be checked without a network.
func ValidateUser(u UserConfig) ([]netip.Addr, []netip.Addr, netip.AddrPort, error) {
	var zero netip.AddrPort
	if _, e := hexKey(u.PrivateKey, false); e != nil {
		return nil, nil, zero, e
	}
	if _, e := hexKey(u.PeerKey, false); e != nil {
		return nil, nil, zero, e
	}
	if _, e := hexKey(u.PresharedKey, true); e != nil {
		return nil, nil, zero, e
	}
	if len(u.Addresses) == 0 || len(u.Addresses) > 8 {
		return nil, nil, zero, errors.New("invalid VPN address")
	}
	var addresses []netip.Addr
	for _, raw := range u.Addresses {
		text := strings.TrimSpace(raw)
		if prefix, e := netip.ParsePrefix(text); e == nil {
			addresses = append(addresses, prefix.Addr())
		} else if addr, e := netip.ParseAddr(text); e == nil {
			addresses = append(addresses, addr)
		} else {
			return nil, nil, zero, errors.New("invalid VPN address")
		}
	}
	if len(u.DNS) == 0 || len(u.DNS) > 4 {
		return nil, nil, zero, errors.New("the VPN configuration needs a DNS server")
	}
	var dns []netip.Addr
	for _, raw := range u.DNS {
		addr, e := netip.ParseAddr(strings.TrimSpace(raw))
		if e != nil {
			return nil, nil, zero, errors.New("invalid VPN DNS server")
		}
		dns = append(dns, addr)
	}
	endpoint, e := netip.ParseAddrPort(u.Endpoint)
	if e != nil || endpoint.Port() == 0 || !endpoint.Addr().IsGlobalUnicast() {
		return nil, nil, zero, errors.New("invalid VPN endpoint")
	}
	if u.Keepalive < 0 || u.Keepalive > 600 || u.MTU != 0 && (u.MTU < 1100 || u.MTU > 1500) {
		return nil, nil, zero, errors.New("invalid VPN settings")
	}
	if _, e := Parameters(u.Parameters); e != nil {
		return nil, nil, zero, e
	}
	return addresses, dns, endpoint, nil
}

// StartUser runs the person's own VPN inside the app: a userspace network stack with all of the wallet's
// connections going through their server. Nothing else on the phone uses it.
func StartUser(u UserConfig, network uint64, token string, rootsEncoded []string) (*Client, error) {
	addresses, dns, endpoint, e := ValidateUser(u)
	if e != nil {
		return nil, e
	}
	if b, e := hex.DecodeString(token); e != nil || len(b) != 32 {
		return nil, errors.New("invalid tunnel key or token")
	}
	roots, e := x509.SystemCertPool()
	if e != nil || roots == nil {
		roots = x509.NewCertPool()
	}
	if len(rootsEncoded) > 2000 {
		return nil, errors.New("too many trust anchors")
	}
	for _, encoded := range rootsEncoded {
		der, e := base64.StdEncoding.DecodeString(encoded)
		if e != nil || len(der) > 32768 {
			return nil, errors.New("invalid trust anchor")
		}
		certificate, e := x509.ParseCertificate(der)
		if e != nil {
			return nil, errors.New("invalid trust anchor")
		}
		roots.AddCert(certificate)
	}
	parameters, _ := Parameters(u.Parameters)
	mtu := u.MTU
	if mtu == 0 {
		mtu = 1280
	}
	tun, stack, e := netstack.CreateNetTUN(addresses, dns, mtu)
	if e != nil {
		return nil, errors.New("could not create application tunnel")
	}
	level := device.LogLevelSilent
	if os.Getenv("PARAMO1D_TUNNEL_DIAGNOSTICS") == "1" {
		level = device.LogLevelError // never verbose here: the person's own keys and endpoint stay out of logs
	}
	dev := device.NewDevice(tun, &networkBind{Bind: conn.NewDefaultBind(), network: network}, device.NewLogger(level, "user tunnel: "))
	settings := "private_key=" + u.PrivateKey + "\n" + parameters + "public_key=" + u.PeerKey + "\n"
	if u.PresharedKey != "" {
		settings += "preshared_key=" + u.PresharedKey + "\n"
	}
	settings += "endpoint=" + endpoint.String() + "\nallowed_ip=0.0.0.0/0\nallowed_ip=::/0\n"
	if u.Keepalive > 0 {
		settings += fmt.Sprintf("persistent_keepalive_interval=%d\n", u.Keepalive)
	}
	if e = dev.IpcSet(settings); e != nil {
		dev.Close()
		return nil, errors.New("your VPN configuration was rejected")
	}
	if e = dev.Up(); e != nil {
		dev.Close()
		return nil, errors.New("could not start your VPN")
	}
	listener, e := net.Listen("tcp4", "127.0.0.1:0")
	if e != nil {
		dev.Close()
		return nil, e
	}
	ctx, cancel := context.WithCancel(context.Background())
	c := &Client{ctx: ctx, cancel: cancel, dev: dev, listener: listener, port: listener.Addr().(*net.TCPAddr).Port, token: token, slots: make(chan struct{}, 12), connections: map[net.Conn]bool{}, user: true}
	dial := func(ctx context.Context, _, target string) (net.Conn, error) {
		if _, _, e := net.SplitHostPort(target); e != nil {
			return nil, errors.New("invalid tunnel target")
		}
		ctx, cancel := context.WithTimeout(ctx, 15*time.Second)
		defer cancel()
		stream, e := stack.DialContext(ctx, "tcp", target) // names are resolved by the VPN's own DNS, inside the tunnel
		if e != nil {
			return nil, errors.New("your VPN is unavailable")
		}
		return stream, nil
	}
	c.transport = &http.Transport{DialContext: dial, ForceAttemptHTTP2: true, MaxIdleConns: 6, MaxIdleConnsPerHost: 2, IdleConnTimeout: 45 * time.Second, TLSClientConfig: &tls.Config{RootCAs: roots, MinVersion: tls.VersionTLS12}}
	c.server = &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		expected := "Basic " + base64.StdEncoding.EncodeToString([]byte("paramo1d:"+c.token))
		if subtle.ConstantTimeCompare([]byte(r.Header.Get("Proxy-Authorization")), []byte(expected)) != 1 {
			http.Error(w, "Authentication required", 407)
			return
		}
		if r.Method != http.MethodConnect {
			http.Error(w, "CONNECT required", 405)
			return
		}
		select {
		case c.slots <- struct{}{}:
			defer func() { <-c.slots }()
		default:
			http.Error(w, "Connection limit", 503)
			return
		}
		remote, e := dial(r.Context(), "tcp", r.Host)
		if e != nil {
			http.Error(w, "Your VPN is unavailable", 502)
			return
		}
		remote = idleconn.New(remote, 8*time.Minute)
		defer remote.Close()
		local, buffer, e := w.(http.Hijacker).Hijack()
		if e != nil {
			return
		}
		defer local.Close()
		c.mu.Lock()
		c.connections[local] = true
		c.mu.Unlock()
		defer func() { c.mu.Lock(); delete(c.connections, local); c.mu.Unlock() }()
		fmt.Fprint(buffer, "HTTP/1.1 200 Connection Established\r\n\r\n")
		buffer.Flush()
		done := make(chan struct{})
		go func() { io.Copy(remote, buffer); remote.Close(); close(done) }()
		io.Copy(local, remote)
		local.Close()
		<-done
	}), ReadHeaderTimeout: 8 * time.Second, IdleTimeout: 20 * time.Second, MaxHeaderBytes: 8192}
	go c.server.Serve(listener)
	return c, nil
}
