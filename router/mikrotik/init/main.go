package main

import (
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"os/exec"
	"os/signal"
	"runtime"
	"strconv"
	"syscall"
	"time"

	nl "github.com/vishvananda/netlink"
	"golang.org/x/sys/unix"
)

const table = 123

const engineDNS = "192.0.2.53"

func env(k, d string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return d
}

func logf(f string, a ...any) { fmt.Fprintf(os.Stderr, "init: "+f+"\n", a...) }

func sysctl(path, v string) {
	if err := os.WriteFile("/proc/sys/"+path, []byte(v), 0); err != nil {
		logf("sysctl %s: %v", path, err)
	}
}

func rule(r *nl.Rule) {
	if err := nl.RuleAdd(r); err != nil && !errors.Is(err, unix.EEXIST) {
		logf("rule %d: %v", r.Priority, err)
	}
}

func uplink() string {
	links, err := nl.LinkList()
	if err == nil {
		for _, l := range links {
			if a := l.Attrs(); a.Name != "lo" && l.Type() != "tuntap" && a.Name != "ry0" {
				return a.Name
			}
		}
	}
	return "eth0"
}

func diag(up string) {
	rules, err := nl.RuleList(unix.AF_INET)
	if err != nil {
		logf("rules: %v", err)
	}
	for _, r := range rules {
		logf("rule %d iif=%s proto=%d dport=%v table=%d type=%d", r.Priority, r.IifName, r.IPProto, r.Dport, r.Table, r.Type)
	}
	for _, k := range []string{"ip_forward", "conf/all/rp_filter", "conf/" + up + "/rp_filter", "conf/ry0/rp_filter", "conf/all/accept_local", "conf/ry0/accept_local"} {
		b, err := os.ReadFile("/proc/sys/net/ipv4/" + k)
		logf("%s=%q %v", k, string(b), err)
	}
}

func main() {
	up := uplink()
	logf("uplink %s", up)
	sysctl("net/ipv4/ip_forward", "1")
	for _, i := range []string{"all", "default", up} {
		sysctl("net/ipv4/conf/"+i+"/rp_filter", "0")
		sysctl("net/ipv4/conf/"+i+"/accept_local", "1")
	}
	if b, _ := os.ReadFile("/proc/sys/net/ipv4/ip_forward"); len(b) == 0 || b[0] != '1' {
		logf("ip_forward is off: transit cannot reach the TUN")
		os.Exit(1)
	}
	if link, err := nl.LinkByName(up); err == nil {
		addrs, _ := nl.AddrList(link, unix.AF_INET)
		for _, a := range addrs {
			own := nl.NewRule()
			own.Priority = 10
			own.Dst = &net.IPNet{IP: a.IP.To4(), Mask: net.CIDRMask(32, 32)}
			own.Table = unix.RT_TABLE_LOCAL
			rule(own)
		}
	} else {
		logf("uplink %s: %v", up, err)
	}
	transit := nl.NewRule()
	transit.Priority = 110
	transit.IifName = up
	transit.Table = table
	rule(transit)
	block := nl.NewRule()
	block.Priority = 120
	block.IifName = up
	block.Type = unix.RTN_UNREACHABLE
	block.Table = unix.RT_TABLE_UNSPEC
	rule(block)

	bin, conf := env("RYNET_BIN", "/rynet-router"), env("RYNET_CONFIG", "/data/router.json")
	go serveUDP()
	go serveTCP()

	workers := env("RYNET_WORKERS", strconv.Itoa(min(runtime.NumCPU(), 4)))
	args := append([]string{"--config", conf, "--tun", "ry0", "--mtu", "1500", "--workers", workers}, os.Args[1:]...)
	cmd := exec.Command(bin, args...)
	cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
	cmd.Env = append(os.Environ(), "RUST_LOG=warn,rynet=info")
	if err := cmd.Start(); err != nil {
		logf("start: %v", err)
		os.Exit(1)
	}
	sig := make(chan os.Signal, 2)
	signal.Notify(sig, syscall.SIGTERM, syscall.SIGINT)
	done := make(chan error, 1)
	go func() { done <- cmd.Wait() }()
	go func() {
		for i := 0; i < 3000; i++ {
			if l, err := nl.LinkByName("ry0"); err == nil {
				if err := nl.LinkSetUp(l); err != nil {
					logf("ry0 up: %v", err)
				}
				rt := &nl.Route{LinkIndex: l.Attrs().Index, Table: table, Dst: &net.IPNet{IP: net.IPv4zero.To4(), Mask: net.CIDRMask(0, 32)}, Scope: nl.SCOPE_LINK}
				for _, k := range []string{"rp_filter", "accept_local"} {
					sysctl("net/ipv4/conf/ry0/"+k, map[string]string{"rp_filter": "0", "accept_local": "1"}[k])
				}
				if err := nl.RouteReplace(rt); err != nil {
					logf("route: %v", err)
				} else {
					logf("ry0 is up, transit goes through it")
				}
				hop := &nl.Route{LinkIndex: l.Attrs().Index, Dst: &net.IPNet{IP: net.ParseIP(engineDNS).To4(), Mask: net.CIDRMask(32, 32)}, Scope: nl.SCOPE_LINK}
				if err := nl.RouteReplace(hop); err != nil {
					logf("dns route: %v", err)
				}
				diag(up)
				return
			}
			time.Sleep(100 * time.Millisecond)
		}
		logf("no ry0 after 5 minutes")
	}()
	select {
	case s := <-sig:
		cmd.Process.Signal(s)
		select {
		case <-done:
		case <-time.After(8 * time.Second):
			cmd.Process.Kill()
		}
		os.Exit(0)
	case err := <-done:
		logf("rynet-router exited: %v", err)
		os.Exit(1)
	}
}

func ask(q []byte) ([]byte, error) {
	c, err := net.DialTimeout("udp4", engineDNS+":53", 2*time.Second)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(6 * time.Second))
	if _, err := c.Write(q); err != nil {
		return nil, err
	}
	b := make([]byte, 65535)
	n, err := c.Read(b)
	return b[:n], err
}

func serveUDP() {
	pc, err := net.ListenPacket("udp4", ":53")
	if err != nil {
		logf("dns udp: %v", err)
		return
	}
	for {
		b := make([]byte, 4096)
		n, from, err := pc.ReadFrom(b)
		if err != nil {
			continue
		}
		go func(q []byte, from net.Addr) {
			if a, err := ask(q); err == nil {
				pc.WriteTo(a, from)
			}
		}(b[:n], from)
	}
}

func serveTCP() {
	l, err := net.Listen("tcp4", ":53")
	if err != nil {
		logf("dns tcp: %v", err)
		return
	}
	for {
		c, err := l.Accept()
		if err != nil {
			continue
		}
		go func(c net.Conn) {
			defer c.Close()
			for {
				c.SetDeadline(time.Now().Add(10 * time.Second))
				var h [2]byte
				if _, err := io.ReadFull(c, h[:]); err != nil {
					return
				}
				q := make([]byte, int(h[0])<<8|int(h[1]))
				if _, err := io.ReadFull(c, q); err != nil {
					return
				}
				a, err := ask(q)
				if err != nil {
					return
				}
				if _, err := c.Write(append([]byte{byte(len(a) >> 8), byte(len(a))}, a...)); err != nil {
					return
				}
			}
		}(c)
	}
}
