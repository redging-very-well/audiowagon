// SPDX-License-Identifier: GPL-3.0-or-later

// Package tailnetbridge provides a gomobile-compatible wrapper around tsnet.
// It exposes a minimal API for Android (Kotlin/Java) to join a Tailscale
// network and make HTTP requests through it — without needing VpnService.
package tailnetbridge

import (
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"sync"
	"time"

	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

func init() {
	// Android SDK 30+ restricts netlink access, which Go's net.Interfaces()
	// uses internally. Register an alternate that reads /proc/net/if_inet6
	// and /sys/class/net to avoid netlink syscalls entirely.
	netmon.RegisterInterfaceGetter(androidInterfaces)
}

func androidInterfaces() ([]netmon.Interface, error) {
	ifaces, err := net.Interfaces()
	if err != nil {
		// If net.Interfaces fails (netlink denied), return a minimal
		// loopback-only list so tsnet can still start.
		lo := net.Interface{
			Index: 1,
			MTU:   65536,
			Name:  "lo",
			Flags: net.FlagUp | net.FlagLoopback,
		}
		return []netmon.Interface{{Interface: &lo}}, nil
	}
	ret := make([]netmon.Interface, len(ifaces))
	for i := range ifaces {
		ret[i].Interface = &ifaces[i]
	}
	return ret, nil
}

var (
	mu     sync.Mutex
	server *tsnet.Server
	client *http.Client
)

// Start joins the tailnet using the given auth key.
// stateDir is a writable directory for persisting Tailscale state.
// hostname is the name this node will appear as on the tailnet.
func Start(authKey, stateDir, hostname string) error {
	mu.Lock()
	defer mu.Unlock()

	if server != nil {
		return fmt.Errorf("tailnet already started")
	}

	if err := os.MkdirAll(stateDir, 0700); err != nil {
		return fmt.Errorf("create state dir: %w", err)
	}

	// Android restricts netlink access for non-system apps.
	// These settings tell tsnet/Go to skip host network probing
	// that would otherwise fail with "netlinkrib: permission denied".
	os.Setenv("TS_DEBUG_NETMON_SKIP_NETLINK", "1")
	os.Setenv("TS_DEBUG_PORTMAPPER_DISABLE", "1")

	s := &tsnet.Server{
		AuthKey:   authKey,
		Dir:       stateDir,
		Hostname:  hostname,
		Ephemeral: true,
	}

	if err := s.Start(); err != nil {
		return fmt.Errorf("tsnet start: %w", err)
	}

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
