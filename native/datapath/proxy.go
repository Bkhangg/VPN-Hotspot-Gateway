// Manual proxy for the hotspot clients: HTTP (absolute-form + CONNECT) and
// SOCKS5 (CONNECT). It runs in the Shizuku shell process, so every outbound
// socket follows the phone's VPN. It is used by the "Proxy thủ công" screen.
package main

import (
	"bufio"
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

type proxyServer struct {
	mu    sync.Mutex
	ln    net.Listener
	bind  string
	port  int
	conns atomic.Int64
	total atomic.Int64
	up    atomic.Uint64
	down  atomic.Uint64
}

// countReader credits bytes sent upstream (client -> target) while the HTTP
// transport reads the request body.
type countReader struct {
	r io.Reader
	n *atomic.Uint64
}

func (c *countReader) Read(p []byte) (int, error) {
	n, err := c.r.Read(p)
	if n > 0 {
		c.n.Add(uint64(n))
	}
	return n, err
}

func (c *countReader) Close() error {
	if cl, ok := c.r.(io.Closer); ok {
		return cl.Close()
	}
	return nil
}

var proxyState = &proxyServer{}

func (p *proxyServer) start(bind string, port int, strict bool) error {
	if port < 1 || port > 65535 {
		return errors.New("cổng không hợp lệ")
	}
	if bind == "" {
		bind = "0.0.0.0"
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.ln != nil {
		_ = p.ln.Close()
		p.ln = nil
	}
	ln, err := net.Listen("tcp4", net.JoinHostPort(bind, strconv.Itoa(port)))
	if err != nil && !strict && bind != "0.0.0.0" {
		// The hotspot interface may have gone away; still let the user connect
		// through Wi-Fi/LAN instead of failing the whole feature.
		ln, err = net.Listen("tcp4", net.JoinHostPort("0.0.0.0", strconv.Itoa(port)))
		if err == nil {
			bind = "0.0.0.0"
		}
	}
	if err != nil {
		return err
	}
	p.ln = ln
	p.bind = bind
	p.port = port
	go p.acceptLoop(ln)
	return nil
}

func (p *proxyServer) stop() {
	p.mu.Lock()
	if p.ln != nil {
		_ = p.ln.Close()
		p.ln = nil
	}
	p.mu.Unlock()
}

func (p *proxyServer) info() (bool, string, int) {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.ln != nil, p.bind, p.port
}

func (p *proxyServer) acceptLoop(ln net.Listener) {
	for {
		c, err := ln.Accept()
		if err != nil {
			return
		}
		p.conns.Add(1)
		p.total.Add(1)
		go func() {
			defer p.conns.Add(-1)
			handleProxyConn(c)
		}()
	}
}

func handleProxyConn(c net.Conn) {
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(20 * time.Second))
	br := bufio.NewReader(c)
	first, err := br.Peek(1)
	if err != nil {
		return
	}
	_ = c.SetDeadline(time.Time{})
	if first[0] == 0x05 {
		handleSOCKS5(c, br)
	} else {
		handleHTTPProxy(c, br)
	}
}

// ---------- SOCKS5 ----------

func handleSOCKS5(c net.Conn, br *bufio.Reader) {
	_ = c.SetReadDeadline(time.Now().Add(10 * time.Second))
	hdr := make([]byte, 2)
	if _, err := io.ReadFull(br, hdr); err != nil || hdr[0] != 5 {
		return
	}
	methods := make([]byte, int(hdr[1]))
	if _, err := io.ReadFull(br, methods); err != nil {
		return
	}
	if _, err := c.Write([]byte{5, 0}); err != nil {
		return
	}
	req := make([]byte, 4)
	if _, err := io.ReadFull(br, req); err != nil || req[0] != 5 {
		return
	}
	var host string
	switch req[3] {
	case 1:
		ip := make([]byte, 4)
		if _, err := io.ReadFull(br, ip); err != nil {
			return
		}
		host = net.IP(ip).String()
	case 3:
		l := make([]byte, 1)
		if _, err := io.ReadFull(br, l); err != nil {
			return
		}
		name := make([]byte, int(l[0]))
		if _, err := io.ReadFull(br, name); err != nil {
			return
		}
		host = string(name)
	case 4:
		ip := make([]byte, 16)
		if _, err := io.ReadFull(br, ip); err != nil {
			return
		}
		host = net.IP(ip).String()
	default:
		return
	}
	pb := make([]byte, 2)
	if _, err := io.ReadFull(br, pb); err != nil {
		return
	}
	port := binary.BigEndian.Uint16(pb)
	if req[1] != 1 {
		writeSOCKSReply(c, 7) // command not supported
		return
	}
	up, err := dialVPN("tcp", net.JoinHostPort(host, strconv.Itoa(int(port))))
	if err != nil {
		writeSOCKSReply(c, 5) // connection refused
		return
	}
	defer up.Close()
	writeSOCKSReply(c, 0)
	_ = c.SetDeadline(time.Time{})
	proxyState.pipeConns(c, br, up)
}

func writeSOCKSReply(c net.Conn, code byte) {
	_, _ = c.Write([]byte{5, code, 0, 1, 0, 0, 0, 0, 0, 0})
}

// ---------- HTTP proxy ----------

func handleHTTPProxy(c net.Conn, br *bufio.Reader) {
	for {
		_ = c.SetReadDeadline(time.Now().Add(30 * time.Second))
		req, err := http.ReadRequest(br)
		if err != nil {
			return
		}
		_ = c.SetDeadline(time.Time{})
		if req.Method == http.MethodConnect {
			target := req.Host
			if _, _, err := net.SplitHostPort(target); err != nil {
				target = net.JoinHostPort(target, "443")
			}
			up, err := dialVPN("tcp", target)
			if err != nil {
				_, _ = io.WriteString(c, "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
				return
			}
			if _, err := io.WriteString(c, "HTTP/1.1 200 Connection Established\r\n\r\n"); err != nil {
				up.Close()
				return
			}
			proxyState.pipeConns(c, br, up)
			up.Close()
			return
		}

		if req.URL.Scheme == "" {
			req.URL.Scheme = "http"
		}
		if req.URL.Host == "" {
			req.URL.Host = req.Host
		}
		req.RequestURI = ""
		req.Header.Del("Proxy-Connection")
		req.Header.Del("Proxy-Authorization")
		if req.Body != nil {
			req.Body = &countReader{r: req.Body, n: &proxyState.up}
		}
		resp, err := proxyTransport.RoundTrip(req)
		if err != nil {
			_, _ = io.WriteString(c, "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
			return
		}
		resp.Header.Del("Proxy-Connection")
		werr := resp.Write(countWriter{c, &proxyState.down})
		_ = resp.Body.Close()
		if werr != nil || req.Close || resp.Close {
			return
		}
	}
}

// ---------- outbound sockets + DNS ----------

var proxyTransport = &http.Transport{
	Proxy:               nil,
	DialContext:         dialVPNContext,
	MaxIdleConns:        64,
	MaxIdleConnsPerHost: 8,
	IdleConnTimeout:     60 * time.Second,
	TLSHandshakeTimeout: 15 * time.Second,
	ForceAttemptHTTP2:   false,
}

func dialVPNContext(ctx context.Context, network, addr string) (net.Conn, error) {
	host, port, err := net.SplitHostPort(addr)
	if err != nil {
		return nil, err
	}
	if net.ParseIP(host) == nil {
		ip, err := resolveHost(ctx, host)
		if err != nil {
			return nil, err
		}
		addr = net.JoinHostPort(ip, port)
	}
	d := &net.Dialer{Timeout: 15 * time.Second, KeepAlive: 30 * time.Second}
	return d.DialContext(ctx, network, addr)
}

func dialVPN(network, addr string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	return dialVPNContext(ctx, network, addr)
}

// Android has no /etc/resolv.conf for static Go binaries, so resolve through
// the VPN using public DNS servers (the shell process is routed via tun0).
var vpnResolver = &net.Resolver{
	PreferGo: true,
	Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
		var lastErr error
		for _, server := range []string{"8.8.8.8:53", "1.1.1.1:53"} {
			d := &net.Dialer{Timeout: 5 * time.Second}
			conn, err := d.DialContext(ctx, "udp", server)
			if err == nil {
				return conn, nil
			}
			lastErr = err
		}
		if lastErr == nil {
			lastErr = errors.New("không có DNS")
		}
		return nil, lastErr
	},
}

func resolveHost(ctx context.Context, host string) (string, error) {
	if ip := lookupIPv4(net.DefaultResolver, ctx, host); ip != "" {
		return ip, nil
	}
	if ip := lookupIPv4(vpnResolver, ctx, host); ip != "" {
		return ip, nil
	}
	return "", fmt.Errorf("không phân giải được %s", host)
}

func lookupIPv4(r *net.Resolver, ctx context.Context, host string) string {
	lctx, cancel := context.WithTimeout(ctx, 6*time.Second)
	defer cancel()
	ips, err := r.LookupIPAddr(lctx, host)
	if err != nil {
		return ""
	}
	for _, ip := range ips {
		if ip.IP.To4() != nil {
			return ip.IP.String()
		}
	}
	if len(ips) > 0 {
		return ips[0].IP.String()
	}
	return ""
}

// ---------- byte relay ----------

func (p *proxyServer) pipeConns(client net.Conn, clientReader io.Reader, up net.Conn) {
	done := make(chan struct{}, 2)
	go func() {
		_, _ = io.Copy(countWriter{up, &p.up}, clientReader)
		if cw, ok := up.(interface{ CloseWrite() error }); ok {
			_ = cw.CloseWrite()
		}
		done <- struct{}{}
	}()
	go func() {
		_, _ = io.Copy(countWriter{client, &p.down}, up)
		if cw, ok := client.(interface{ CloseWrite() error }); ok {
			_ = cw.CloseWrite()
		}
		done <- struct{}{}
	}()
	<-done
	<-done
}

func proxyCommand(msg string) string {
	fields := strings.Fields(msg)
	if len(fields) < 2 || fields[0] != "PROXY" {
		return "ERR bad command"
	}
	switch strings.ToUpper(fields[1]) {
	case "OFF":
		proxyState.stop()
		return "OK"
	case "ON":
		if len(fields) < 4 {
			return "ERR PROXY ON needs <bind> <port>"
		}
		port, err := strconv.Atoi(fields[3])
		if err != nil {
			return "ERR " + err.Error()
		}
		strict := len(fields) >= 5 && fields[4] == "strict"
		if err := proxyState.start(fields[2], port, strict); err != nil {
			return "ERR " + strings.ReplaceAll(err.Error(), "\n", " ")
		}
		_, bind, p := proxyState.info()
		return fmt.Sprintf("OK %s %d", bind, p)
	default:
		return "ERR unknown proxy command"
	}
}
