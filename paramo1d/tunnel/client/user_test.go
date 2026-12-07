package client

import (
	"strings"
	"testing"
)

func validUser() UserConfig {
	return UserConfig{
		PrivateKey: strings.Repeat("11", 32), PeerKey: strings.Repeat("22", 32),
		Addresses: []string{"10.66.0.2/32", "fd00::2/128"}, DNS: []string{"10.66.0.1"},
		Endpoint: "203.0.113.7:51820", Keepalive: 25,
	}
}

func TestUserConfigIsCheckedBeforeStarting(t *testing.T) {
	if _, _, _, e := ValidateUser(validUser()); e != nil {
		t.Fatalf("valid config refused: %v", e)
	}
	cases := map[string]func(*UserConfig){
		"short key":        func(u *UserConfig) { u.PrivateKey = "11" },
		"bad peer key":     func(u *UserConfig) { u.PeerKey = strings.Repeat("zz", 32) },
		"bad preshared":    func(u *UserConfig) { u.PresharedKey = "abc" },
		"no address":       func(u *UserConfig) { u.Addresses = nil },
		"bad address":      func(u *UserConfig) { u.Addresses = []string{"not-an-ip"} },
		"no dns":           func(u *UserConfig) { u.DNS = nil },
		"host name":        func(u *UserConfig) { u.Endpoint = "vpn.example.com:51820" },
		"private endpoint": func(u *UserConfig) { u.Endpoint = "0.0.0.0:51820" },
		"no port":          func(u *UserConfig) { u.Endpoint = "203.0.113.7:0" },
		"keepalive":        func(u *UserConfig) { u.Keepalive = 9999 },
		"mtu":              func(u *UserConfig) { u.MTU = 9000 },
		"parameters":       func(u *UserConfig) { u.Parameters = map[string]string{"evil": "1"} },
	}
	for name, change := range cases {
		u := validUser()
		change(&u)
		if _, _, _, e := ValidateUser(u); e == nil {
			t.Errorf("%s: malformed config was accepted", name)
		}
	}
}
