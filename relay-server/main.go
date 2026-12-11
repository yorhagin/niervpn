package main

import (
	"crypto/rand"
	"crypto/subtle"
	"crypto/tls"
	"encoding/hex"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"strconv"
	"strings"
	"sync"
	"time"
)

type activeHost struct {
	nodeId     string
	clientPort int
	listener   net.Listener
	ctrlConn   net.Conn
}

var (
	hostsMu      sync.Mutex
	hostsByNode  = make(map[string]*activeHost)
	hostsByPort  = make(map[int]*activeHost)
	pendingConns sync.Map // connId -> net.Conn
)

func main() {
	controlAddr := flag.String("control", ":7443", "Control listener address (host:port)")
	token := flag.String("token", "", "Shared secret token required from Host nodes")
	certFile := flag.String("cert", "", "Optional TLS certificate file")
	keyFile := flag.String("key", "", "Optional TLS private key file")
	flag.Parse()

	if *token == "" {
		log.Println("WARNING: running without -token authentication; pass -token YOUR_SECRET in production")
	}

	var ln net.Listener
	var err error
	if *certFile != "" && *keyFile != "" {
		cert, err := tls.LoadX509KeyPair(*certFile, *keyFile)
		if err != nil {
			log.Fatalf("failed to load TLS keypair: %v", err)
		}
		cfg := &tls.Config{Certificates: []tls.Certificate{cert}}
		ln, err = tls.Listen("tcp", *controlAddr, cfg)
		if err != nil {
			log.Fatalf("failed to listen TLS on %s: %v", *controlAddr, err)
		}
		log.Printf("Nier VPS Relay listening (TLS) on %s", *controlAddr)
	} else {
		ln, err = net.Listen("tcp", *controlAddr)
		if err != nil {
			log.Fatalf("failed to listen on %s: %v", *controlAddr, err)
		}
		log.Printf("Nier VPS Relay listening (TCP) on %s", *controlAddr)
	}

	for {
		conn, err := ln.Accept()
		if err != nil {
			log.Printf("accept error: %v", err)
			continue
		}
		go handleControlConn(conn, *token)
	}
}

func handleControlConn(conn net.Conn, serverToken string) {
	line, err := readLineRaw(conn, 15*time.Second)
	if err != nil {
		_ = conn.Close()
		return
	}

	switch {
	case strings.HasPrefix(line, "HOST "):
		parts := strings.SplitN(line, " ", 4)
		if len(parts) != 4 {
			_, _ = io.WriteString(conn, "ERR invalid HOST command\n")
			_ = conn.Close()
			return
		}
		nodeId := strings.TrimSpace(parts[1])
		suppliedToken := parts[2]
		clientPort, err := strconv.Atoi(strings.TrimSpace(parts[3]))
		if nodeId == "" || err != nil || clientPort < 1 || clientPort > 65535 {
			_, _ = io.WriteString(conn, "ERR invalid nodeId or clientPort\n")
			_ = conn.Close()
			return
		}
		if !tokenMatches(serverToken, suppliedToken) {
			_, _ = io.WriteString(conn, "ERR unauthorized\n")
			_ = conn.Close()
			return
		}
		runHostSession(conn, nodeId, clientPort)

	case strings.HasPrefix(line, "DATA "):
		parts := strings.SplitN(line, " ", 3)
		if len(parts) != 3 {
			_, _ = io.WriteString(conn, "ERR invalid DATA command\n")
			_ = conn.Close()
			return
		}
		connId := strings.TrimSpace(parts[1])
		suppliedToken := parts[2]
		if !tokenMatches(serverToken, suppliedToken) {
			_, _ = io.WriteString(conn, "ERR unauthorized\n")
			_ = conn.Close()
			return
		}
		handleDataConn(conn, connId)

	default:
		_, _ = io.WriteString(conn, "ERR unknown command\n")
		_ = conn.Close()
	}
}

func runHostSession(ctrlConn net.Conn, nodeId string, clientPort int) {
	hostsMu.Lock()
	if prev, ok := hostsByNode[nodeId]; ok {
		delete(hostsByPort, prev.clientPort)
		delete(hostsByNode, prev.nodeId)
		_ = prev.listener.Close()
		_ = prev.ctrlConn.Close()
	}
	if prev, ok := hostsByPort[clientPort]; ok {
		delete(hostsByPort, prev.clientPort)
		delete(hostsByNode, prev.nodeId)
		_ = prev.listener.Close()
		_ = prev.ctrlConn.Close()
	}

	clientLn, err := net.Listen("tcp", fmt.Sprintf(":%d", clientPort))
	if err != nil {
		hostsMu.Unlock()
		_, _ = io.WriteString(ctrlConn, fmt.Sprintf("ERR listen :%d failed: %v\n", clientPort, err))
		_ = ctrlConn.Close()
		return
	}

	session := &activeHost{
		nodeId:     nodeId,
		clientPort: clientPort,
		listener:   clientLn,
		ctrlConn:   ctrlConn,
	}
	hostsByNode[nodeId] = session
	hostsByPort[clientPort] = session
	hostsMu.Unlock()

	log.Printf("Host '%s' registered from %s -> listening on :%d", nodeId, ctrlConn.RemoteAddr(), clientPort)

	var writeMu sync.Mutex
	writeLine := func(msg string) error {
		writeMu.Lock()
		defer writeMu.Unlock()
		_ = ctrlConn.SetWriteDeadline(time.Now().Add(10 * time.Second))
		_, err := io.WriteString(ctrlConn, msg)
		return err
	}

	if err := writeLine(fmt.Sprintf("OK %d\n", clientPort)); err != nil {
		cleanupHostSession(session)
		return
	}

	done := make(chan struct{})
	var closeDone sync.Once
	stop := func() {
		closeDone.Do(func() {
			close(done)
			cleanupHostSession(session)
		})
	}

	// Accept incoming remote peers on clientPort
	go func() {
		defer stop()
		for {
			peerConn, err := clientLn.Accept()
			if err != nil {
				return
			}
			connId := randomHex(8)
			pendingConns.Store(connId, peerConn)

			time.AfterFunc(15*time.Second, func() {
				if val, loaded := pendingConns.LoadAndDelete(connId); loaded {
					if c, ok := val.(net.Conn); ok {
						_ = c.Close()
					}
				}
			})

			if err := writeLine(fmt.Sprintf("OPEN %s\n", connId)); err != nil {
				if val, loaded := pendingConns.LoadAndDelete(connId); loaded {
					if c, ok := val.(net.Conn); ok {
						_ = c.Close()
					}
				}
				return
			}
		}
	}()

	// Periodic PING keepalive
	go func() {
		ticker := time.NewTicker(20 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-done:
				return
			case <-ticker.C:
				if err := writeLine("PING\n"); err != nil {
					stop()
					return
				}
			}
		}
	}()

	// Drain PONG / detect control disconnect
	for {
		_, err := readLineRaw(ctrlConn, 50*time.Second)
		if err != nil {
			break
		}
	}
	stop()
	log.Printf("Host '%s' disconnected (closed :%d)", nodeId, clientPort)
}

func cleanupHostSession(session *activeHost) {
	hostsMu.Lock()
	if cur, ok := hostsByNode[session.nodeId]; ok && cur == session {
		delete(hostsByNode, session.nodeId)
	}
	if cur, ok := hostsByPort[session.clientPort]; ok && cur == session {
		delete(hostsByPort, session.clientPort)
	}
	hostsMu.Unlock()
	_ = session.listener.Close()
	_ = session.ctrlConn.Close()
}

func handleDataConn(hostDataConn net.Conn, connId string) {
	val, loaded := pendingConns.LoadAndDelete(connId)
	if !loaded {
		_, _ = io.WriteString(hostDataConn, "ERR unknown or expired connId\n")
		_ = hostDataConn.Close()
		return
	}
	peerConn := val.(net.Conn)

	if _, err := io.WriteString(hostDataConn, "OK\n"); err != nil {
		_ = hostDataConn.Close()
		_ = peerConn.Close()
		return
	}

	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		_, _ = io.Copy(hostDataConn, peerConn)
		if tc, ok := hostDataConn.(interface{ CloseWrite() error }); ok {
			_ = tc.CloseWrite()
		}
	}()
	go func() {
		defer wg.Done()
		_, _ = io.Copy(peerConn, hostDataConn)
		if tc, ok := peerConn.(interface{ CloseWrite() error }); ok {
			_ = tc.CloseWrite()
		}
	}()
	wg.Wait()
	_ = hostDataConn.Close()
	_ = peerConn.Close()
}

func readLineRaw(conn net.Conn, timeout time.Duration) (string, error) {
	if timeout > 0 {
		_ = conn.SetReadDeadline(time.Now().Add(timeout))
		defer func() { _ = conn.SetReadDeadline(time.Time{}) }()
	}
	var buf [1]byte
	line := make([]byte, 0, 128)
	for {
		n, err := conn.Read(buf[:])
		if err != nil {
			return "", err
		}
		if n == 0 {
			continue
		}
		if buf[0] == '\n' {
			if len(line) > 0 && line[len(line)-1] == '\r' {
				line = line[:len(line)-1]
			}
			return string(line), nil
		}
		if len(line) >= 4096 {
			return "", fmt.Errorf("line too long")
		}
		line = append(line, buf[0])
	}
}

func tokenMatches(expected, supplied string) bool {
	if expected == "" {
		return true
	}
	return subtle.ConstantTimeCompare([]byte(expected), []byte(supplied)) == 1
}

func randomHex(nBytes int) string {
	b := make([]byte, nBytes)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}
