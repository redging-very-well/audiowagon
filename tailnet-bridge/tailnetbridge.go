// SPDX-License-Identifier: GPL-3.0-or-later

// Package tailnetbridge provides a gomobile-compatible wrapper around tsnet.
// It exposes a minimal API for Android (Kotlin/Java) to join a Tailscale
// network and make HTTP requests through it — without needing VpnService.
package tailnetbridge

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

func init() {
	// Android SDK 30+ blocks netlink syscalls (used by Go's net.Interfaces()).
	// Register a callback that returns interface data provided by the Kotlin side
	// via SetNetworkInfo(), which uses Android's ConnectivityManager API.
	netmon.RegisterInterfaceGetter(androidInterfaces)

	// Disable Tailscale subsystems that probe the host network via netlink
	os.Setenv("TS_DEBUG_NETMON_SKIP_NETLINK", "1")
	os.Setenv("TS_DEBUG_PORTMAPPER_DISABLE", "1")
}

// networkInfoJSON stores interface data provided by the Kotlin/Java side.
// Must be set via SetNetworkInfo() before calling Start().
var (
	networkInfoMu   sync.Mutex
	networkInfoData []androidIfaceJSON
)

// androidIfaceJSON is the JSON structure Kotlin sends for each network interface.
type androidIfaceJSON struct {
	Name  string   `json:"name"`
	Index int      `json:"index"`
	MTU   int      `json:"mtu"`
	Flags []string `json:"flags"`
	MAC   string   `json:"mac"`
	Addrs []string `json:"addrs"` // CIDR notation: "10.0.2.16/24"
}

// SetNetworkInfo receives network interface data from the Kotlin side as JSON.
// Call this before Start(). The JSON should be an array of objects:
// [{"name":"wlan0","index":16,"mtu":1500,"flags":["up","broadcast","multicast"],"mac":"02:15:b2:00:00:00","addrs":["10.0.2.16/24"]}]
func SetNetworkInfo(ifacesJSON string) error {
	var ifaces []androidIfaceJSON
	if err := json.Unmarshal([]byte(ifacesJSON), &ifaces); err != nil {
		return fmt.Errorf("parse network info: %w", err)
	}
	networkInfoMu.Lock()
	networkInfoData = ifaces
	networkInfoMu.Unlock()
	fmt.Printf("tsnet: received %d interfaces from Android\n", len(ifaces))
	for _, iface := range ifaces {
		fmt.Printf("tsnet:   %s flags=%v addrs=%v\n", iface.Name, iface.Flags, iface.Addrs)
	}
	return nil
}

func androidInterfaces() ([]netmon.Interface, error) {
	networkInfoMu.Lock()
	data := networkInfoData
	networkInfoMu.Unlock()

	if len(data) > 0 {
		return buildInterfacesFromJSON(data)
	}

	// Fallback: try Go's net.Interfaces() (works if netlink isn't blocked)
	ifs, err := net.Interfaces()
	if err == nil {
		ret := make([]netmon.Interface, len(ifs))
		for i := range ifs {
			ret[i].Interface = &ifs[i]
			addrs, addrErr := ifs[i].Addrs()
			if addrErr != nil {
				ret[i].AltAddrs = []net.Addr{}
			} else {
				ret[i].AltAddrs = addrs
			}
		}
		return ret, nil
	}

	fmt.Printf("tsnet: no network info from Android and net.Interfaces() failed: %v\n", err)
	// Return a synthetic interface so AnyInterfaceUp() returns true.
	// tsnet still works — it just needs to see "the network is up".
	return syntheticUpInterface(), nil
}

// buildInterfacesFromJSON converts Kotlin-provided interface data into netmon.Interface slice.
func buildInterfacesFromJSON(data []androidIfaceJSON) ([]netmon.Interface, error) {
	var result []netmon.Interface
	for _, d := range data {
		flags := net.Flags(0)
		for _, f := range d.Flags {
			switch strings.ToLower(f) {
			case "up":
				flags |= net.FlagUp
			case "broadcast":
				flags |= net.FlagBroadcast
			case "loopback":
				flags |= net.FlagLoopback
			case "pointtopoint":
				flags |= net.FlagPointToPoint
			case "multicast":
				flags |= net.FlagMulticast
			}
		}

		iface := net.Interface{
			Index: d.Index,
			MTU:   d.MTU,
			Name:  d.Name,
			Flags: flags,
		}
		if d.MAC != "" {
			if hw, err := net.ParseMAC(d.MAC); err == nil {
				iface.HardwareAddr = hw
			}
		}

		var addrs []net.Addr
		for _, a := range d.Addrs {
			if ipnet := parseIPNet(a); ipnet != nil {
				addrs = append(addrs, ipnet)
			}
		}

		result = append(result, netmon.Interface{
			Interface: &iface,
			AltAddrs:  addrs,
		})
	}
	if len(result) == 0 {
		return syntheticUpInterface(), nil
	}
	return result, nil
}

// syntheticUpInterface returns a fake "up" interface so tsnet's control client
// doesn't stay paused. tsnet uses userspace networking — it doesn't actually
// need accurate host interface info, just needs AnyInterfaceUp() == true.
func syntheticUpInterface() []netmon.Interface {
	iface := net.Interface{
		Index: 1,
		MTU:   1500,
		Name:  "wlan0",
		Flags: net.FlagUp | net.FlagBroadcast | net.FlagMulticast,
	}
	addr := &net.IPNet{
		IP:   net.IPv4(10, 0, 0, 1),
		Mask: net.CIDRMask(24, 32),
	}
	return []netmon.Interface{{
		Interface: &iface,
		AltAddrs:  []net.Addr{addr},
	}}
}

// parseIPNet parses "10.0.2.15/8" into a *net.IPNet with the host IP.
func parseIPNet(s string) *net.IPNet {
	parts := strings.SplitN(s, "/", 2)
	if len(parts) != 2 {
		return nil
	}
	ip := net.ParseIP(parts[0])
	if ip == nil {
		return nil
	}
	var bits int
	if _, err := fmt.Sscanf(parts[1], "%d", &bits); err != nil {
		return nil
	}
	size := 32
	if ip.To4() == nil {
		size = 128
	}
	return &net.IPNet{
		IP:   ip,
		Mask: net.CIDRMask(bits, size),
	}
}

var (
	mu     sync.Mutex
	server *tsnet.Server
	client *http.Client
)

// Start joins the tailnet using the given auth key.
// stateDir is a writable directory for persisting Tailscale state.
// hostname is the name this node will appear as on the tailnet.
// Blocks until the node is fully connected and has an IP address.
func Start(authKey, stateDir, hostname string) error {
	mu.Lock()
	defer mu.Unlock()

	if server != nil {
		return fmt.Errorf("tailnet already started")
	}

	if err := os.MkdirAll(stateDir, 0700); err != nil {
		return fmt.Errorf("create state dir: %w", err)
	}

	// Tailscale's logpolicy panics if it can't find a writable log directory.
	// On Android, standard paths (/var/lib/tailscale, UserCacheDir) are unavailable.
	// Point TS_LOGS_DIR to our writable state directory.
	logsDir := stateDir + "/logs"
	if err := os.MkdirAll(logsDir, 0700); err != nil {
		return fmt.Errorf("create logs dir: %w", err)
	}
	os.Setenv("TS_LOGS_DIR", logsDir)

	// Diagnostic: verify basic network connectivity before starting tsnet
	fmt.Println("tsnet: pre-flight DNS check for controlplane.tailscale.com")
	addrs, dnsErr := net.LookupHost("controlplane.tailscale.com")
	if dnsErr != nil {
		fmt.Printf("tsnet: DNS lookup failed: %v\n", dnsErr)
	} else {
		fmt.Printf("tsnet: DNS resolved to: %v\n", addrs)
	}

	// Try a quick TCP connect to verify routing works
	if len(addrs) > 0 {
		dialCtx, dialCancel := context.WithTimeout(context.Background(), 5*time.Second)
		conn, dialErr := (&net.Dialer{}).DialContext(dialCtx, "tcp", addrs[0]+":443")
		dialCancel()
		if dialErr != nil {
			fmt.Printf("tsnet: TCP dial to %s:443 failed: %v\n", addrs[0], dialErr)
		} else {
			fmt.Printf("tsnet: TCP dial to %s:443 succeeded\n", addrs[0])
			conn.Close()
		}
	}

	// Tell Tailscale's Android code which interface is the default route.
	// This mirrors what the official Tailscale Android app does via
	// ConnectivityManager callbacks.
	networkInfoMu.Lock()
	if len(networkInfoData) > 0 {
		for _, iface := range networkInfoData {
			isLoopback := false
			for _, f := range iface.Flags {
				if strings.ToLower(f) == "loopback" {
					isLoopback = true
				}
			}
			if !isLoopback && len(iface.Addrs) > 0 {
				netmon.UpdateLastKnownDefaultRouteInterface(iface.Name)
				fmt.Printf("tsnet: set default route interface to %s\n", iface.Name)
				break
			}
		}
	}
	networkInfoMu.Unlock()

	s := &tsnet.Server{
		AuthKey:   authKey,
		Dir:       stateDir,
		Hostname:  hostname,
		Ephemeral: true,
		Logf: func(format string, args ...any) {
			fmt.Printf("tsnet: "+format+"\n", args...)
		},
	}

	// Use Up() instead of Start() — it blocks until the node is fully
	// authenticated and has a Tailscale IP address assigned.
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	status, err := s.Up(ctx)
	if err != nil {
		s.Close()
		return fmt.Errorf("tsnet up: %w", err)
	}

	_ = status // IP available via s.TailscaleIPs() after Up returns
	client = s.HTTPClient()
	server = s
	return nil
}

// Stop disconnects from the tailnet and cleans up.
func Stop() error {
	mu.Lock()
	defer mu.Unlock()

	if server == nil {
		return nil
	}
	err := server.Close()
	server = nil
	client = nil
	return err
}

// IsRunning returns true if the tailnet node is currently active.
func IsRunning() bool {
	mu.Lock()
	defer mu.Unlock()
	return server != nil
}

// HTTPGet performs an HTTP GET request through the tailnet and returns the
// response body as bytes. This is the primary way to call Subsonic API
// endpoints on a home server.
func HTTPGet(url string) ([]byte, error) {
	mu.Lock()
	c := client
	mu.Unlock()

	if c == nil {
		return nil, fmt.Errorf("tailnet not started")
	}

	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, fmt.Errorf("create request: %w", err)
	}

	resp, err := c.Do(req)
	if err != nil {
		return nil, fmt.Errorf("http get: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		body, _ := io.ReadAll(resp.Body)
		return nil, fmt.Errorf("http %d: %s", resp.StatusCode, string(body))
	}

	return io.ReadAll(resp.Body)
}

// HTTPGetStream performs an HTTP GET and returns the response body as a byte
// slice. For audio streaming, the caller should use HTTPGetRange instead.
// This is kept for API browsing calls where the full response is needed.

// RangeResult holds the result of an HTTP range request.
// gomobile requires single return values, so we use a struct.
type RangeResult struct {
	Data      []byte
	TotalSize int64
}

// HTTPGetRange performs an HTTP GET with a Range header for partial content.
// Returns a RangeResult with the body and total content length (-1 if unknown).
func HTTPGetRange(url string, offset, length int64) (*RangeResult, error) {
	mu.Lock()
	c := client
	mu.Unlock()

	if c == nil {
		return nil, fmt.Errorf("tailnet not started")
	}

	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, fmt.Errorf("create request: %w", err)
	}
	req.Header.Set("Range", fmt.Sprintf("bytes=%d-%d", offset, offset+length-1))

	resp, err := c.Do(req)
	if err != nil {
		return nil, fmt.Errorf("http get range: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusPartialContent && resp.StatusCode != http.StatusOK {
		body, _ := io.ReadAll(resp.Body)
		return nil, fmt.Errorf("http %d: %s", resp.StatusCode, string(body))
	}

	// Parse total content length from Content-Range header
	var totalSize int64 = -1
	if resp.ContentLength > 0 && resp.StatusCode == http.StatusOK {
		totalSize = resp.ContentLength
	}
	// Content-Range: bytes 0-999/8000
	if cr := resp.Header.Get("Content-Range"); cr != "" {
		var start, end, total int64
		if n, _ := fmt.Sscanf(cr, "bytes %d-%d/%d", &start, &end, &total); n == 3 {
			totalSize = total
		}
	}

	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return nil, fmt.Errorf("read body: %w", err)
	}

	return &RangeResult{Data: body, TotalSize: totalSize}, nil
}

// GetTailscaleIP returns this node's Tailscale IPv4 address, or empty if not started.
func GetTailscaleIP() string {
	mu.Lock()
	s := server
	mu.Unlock()

	if s == nil {
		return ""
	}

	ip4, _ := s.TailscaleIPs()
	return ip4.String()
}
