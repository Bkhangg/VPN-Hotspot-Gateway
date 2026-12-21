// Userspace datapath for VPN Hotspot: reads IP packets from a test TUN fd
// passed over a Unix socket, terminates TCP/UDP flows with gVisor netstack,
// and relays them through ordinary sockets (which follow Android's VPN).
package main

import (
	"bufio"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/fdbased"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/icmp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
	"gvisor.dev/gvisor/pkg/waiter"
)

const nicID tcpip.NICID = 1

type counters struct {
	up   atomic.Uint64
	down atomic.Uint64
	tcp  atomic.Uint64
	udp  atomic.Uint64
}

// countWriter credits bytes as they are copied, so the UI shows live traffic
// on long-lived TCP flows instead of only after the connection closes.
type countWriter struct {
	w io.Writer
	n *atomic.Uint64
}

func (c countWriter) Write(p []byte) (int, error) {
	n, err := c.w.Write(p)
	if n > 0 {
		c.n.Add(uint64(n))
	}
	return n, err
}

type netState struct {
	mu   sync.RWMutex
	ctl  *net.TCPConn
	udp  *net.UDPConn
}

func (s *netState) setTCP(c *net.TCPConn, err error) {
	s.mu.Lock()
	s.ctl = c
	s.mu.Unlock()
}
func (s *netState) setUDP(c *net.UDPConn, err error) {
	s.mu.Lock()
	s.udp = c
	s.mu.Unlock()
}

func main() {
	if len(os.Args) >= 3 && os.Args[1] == "--proxy-only" {
		runProxyOnly(os.Args[2])
		return
	}
	if len(os.Args) < 3 {
		fmt.Fprintln(os.Stderr, "usage: datapath <unix-socket-path> <mtu>\n       datapath --proxy-only <unix-socket-path>")
		os.Exit(2)
	}
	sockPath := os.Args[1]
	mtu, err := strconv.Atoi(os.Args[2])
	if err != nil || mtu < 576 || mtu > 9000 {
		mtu = 1500
	}

	conn, err := net.Dial("unix", sockPath)
	if err != nil {
		fmt.Fprintln(os.Stderr, "connect control:", err)
		os.Exit(1)
	}
	_ = conn.SetDeadline(time.Time{})

	fd, err := recvFD(conn)
	if err != nil {
		fmt.Fprintln(os.Stderr, "recv tun fd:", err)
		os.Exit(1)
	}
	syscall.CloseOnExec(fd)

	st := &counters{}
	stk, err := startStack(fd, mtu, st)
	if err != nil {
		fmt.Fprintln(os.Stderr, "start stack:", err)
		os.Exit(1)
	}

	// Tell the helper we are ready.
	_, _ = conn.Write([]byte("READY\n"))

	// Report simple traffic stats when asked ("STATS\n") and exit on EOF.
	go func() {
		sc := bufio.NewScanner(conn)
		for sc.Scan() {
			msg := sc.Text()
			if msg == "STATS" {
				reply := fmt.Sprintf("STATS %d %d %d %d\n", st.up.Load(), st.down.Load(), st.tcp.Load(), st.udp.Load())
				_, _ = conn.Write([]byte(reply))
			} else if msg == "STOP" {
				break
			}
		}
		stk.Close()
		os.Exit(0)
	}()

	select {}
}

// runProxyOnly serves the manual proxy without touching the hotspot. It is
// launched by GatewayService when the user turns on "Proxy thủ công".
func runProxyOnly(sockPath string) {
	conn, err := net.Dial("unix", sockPath)
	if err != nil {
		fmt.Fprintln(os.Stderr, "connect control:", err)
		os.Exit(1)
	}
	_ = conn.SetDeadline(time.Time{})
	_, _ = conn.Write([]byte("READY\n"))

	sc := bufio.NewScanner(conn)
	for sc.Scan() {
		msg := strings.TrimSpace(sc.Text())
		switch {
		case msg == "STOP":
			proxyState.stop()
			return
		case msg == "STATS":
			_, _ = conn.Write([]byte(fmt.Sprintf("STATS %d %d 0 0\n",
				proxyState.up.Load(), proxyState.down.Load())))
		case strings.HasPrefix(msg, "PROXY"):
			_, _ = conn.Write([]byte(proxyCommand(msg) + "\n"))
		}
	}
	proxyState.stop()
}

func recvFD(conn net.Conn) (int, error) {
	uc, ok := conn.(*net.UnixConn)
	if !ok {
		return -1, errors.New("not a unix connection")
	}
	buf := make([]byte, 16)
	oob := make([]byte, 256)
	uc.SetReadDeadline(time.Now().Add(15 * time.Second))
	n, oobn, _, _, err := uc.ReadMsgUnix(buf, oob)
	_ = uc.SetReadDeadline(time.Time{})
	if err != nil {
		return -1, err
	}
	if n == 0 && oobn == 0 {
		return -1, errors.New("no data or fd")
	}
	msgs, err := syscall.ParseSocketControlMessage(oob[:oobn])
	if err != nil {
		return -1, err
	}
	for _, m := range msgs {
		fds, err := syscall.ParseUnixRights(&m)
		if err == nil && len(fds) > 0 {
			return fds[0], nil
		}
	}
	return -1, errors.New("no file descriptor in message")
}

func startStack(tunFD, mtu int, st *counters) (*stack.Stack, error) {
	s := stack.New(stack.Options{
		NetworkProtocols: []stack.NetworkProtocolFactory{
			ipv4.NewProtocol,
			ipv6.NewProtocol,
		},
		TransportProtocols: []stack.TransportProtocolFactory{
			tcp.NewProtocol,
			udp.NewProtocol,
			icmp.NewProtocol4,
			icmp.NewProtocol6,
		},
	})
	ep, err := fdbased.New(&fdbased.Options{
		FDs:                []int{tunFD},
		MTU:                uint32(mtu),
		RXChecksumOffload:  true,
		TXChecksumOffload:  false,
	})
	if err != nil {
		s.Close()
		return nil, fmt.Errorf("fdbased: %w", err)
	}
	if e := s.CreateNIC(nicID, ep); e != nil {
		s.Close()
		return nil, fmt.Errorf("CreateNIC: %v", e)
	}
	s.SetPromiscuousMode(nicID, true)
	s.SetSpoofing(nicID, true)
	s.SetRouteTable([]tcpip.Route{
		{Destination: header.IPv4EmptySubnet, NIC: nicID},
		{Destination: header.IPv6EmptySubnet, NIC: nicID},
	})

	dialer := &net.Dialer{Timeout: 12 * time.Second}
	tcpForwarder := tcp.NewForwarder(s, 0, 512, func(r *tcp.ForwarderRequest) {
		st.tcp.Add(1)
		go forwardTCP(r, dialer, st)
	})
	s.SetTransportProtocolHandler(tcp.ProtocolNumber, tcpForwarder.HandlePacket)

	udpForwarder := udp.NewForwarder(s, func(r *udp.ForwarderRequest) bool {
		st.udp.Add(1)
		return forwardUDP(r, dialer, st)
	})
	s.SetTransportProtocolHandler(udp.ProtocolNumber, udpForwarder.HandlePacket)
	return s, nil
}

func destOf(id stack.TransportEndpointID) string {
	return net.JoinHostPort(id.LocalAddress.String(), strconv.Itoa(int(id.LocalPort)))
}

func forwardTCP(r *tcp.ForwarderRequest, d *net.Dialer, st *counters) {
	id := r.ID()
	up, err := d.Dial("tcp", destOf(id))
	if err != nil {
		r.Complete(true)
		return
	}
	var q waiter.Queue
	ep, e := r.CreateEndpoint(&q)
	if e != nil {
		up.Close()
		r.Complete(true)
		return
	}
	r.Complete(false)
	client := gonet.NewTCPConn(&q, ep)
	go relayTCP(client, up.(*net.TCPConn), st)
}

type closeWriter interface{ CloseWrite() error }

func relayTCP(client *gonet.TCPConn, up *net.TCPConn, st *counters) {
	defer client.Close()
	defer up.Close()
	done := make(chan struct{}, 2)
	go func() {
		_, _ = io.Copy(countWriter{up, &st.up}, client)
		if cw, ok := interface{}(client).(closeWriter); ok {
			cw.CloseWrite()
		} else if cw, ok := interface{}(up).(closeWriter); ok {
			cw.CloseWrite()
		}
		done <- struct{}{}
	}()
	go func() {
		_, _ = io.Copy(countWriter{client, &st.down}, up)
		if cw, ok := interface{}(up).(closeWriter); ok {
			cw.CloseWrite()
		}
		done <- struct{}{}
	}()
	<-done
	<-done
}

func forwardUDP(r *udp.ForwarderRequest, d *net.Dialer, st *counters) bool {
	id := r.ID()
	up, err := d.Dial("udp", destOf(id))
	if err != nil {
		return false
	}
	var q waiter.Queue
	ep, e := r.CreateEndpoint(&q)
	if e != nil {
		up.Close()
		return false
	}
	client := gonet.NewUDPConn(&q, ep)
	go relayUDP(client, up.(*net.UDPConn), st)
	return true
}

func relayUDP(client *gonet.UDPConn, up *net.UDPConn, st *counters) {
	defer client.Close()
	defer up.Close()
	done := make(chan struct{}, 2)
	go func() {
		buf := make([]byte, 65535)
		for {
			_ = client.SetReadDeadline(time.Now().Add(60 * time.Second))
			n, err := client.Read(buf)
			if n > 0 {
				if _, werr := up.Write(buf[:n]); werr != nil {
					break
				}
				st.up.Add(uint64(n))
			}
			if err != nil {
				break
			}
		}
		done <- struct{}{}
	}()
	go func() {
		buf := make([]byte, 65535)
		for {
			_ = up.SetReadDeadline(time.Now().Add(60 * time.Second))
			n, err := up.Read(buf)
			if n > 0 {
				if _, werr := client.Write(buf[:n]); werr != nil {
					break
				}
				st.down.Add(uint64(n))
			}
			if err != nil {
				break
			}
		}
		done <- struct{}{}
	}()
	<-done
}
