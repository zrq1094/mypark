// Package hostmon exposes only host CPU ticks and physical memory counters.
// An ephemeral pinned certificate authenticates the collector; a random bearer
// credential is sent only after the TLS handshake has verified that certificate.
package hostmon

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"crypto/x509"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"time"
)

type Counters struct{ Total, Idle, Memory, Available uint64 }

func private(host string) bool {
	ip, e := netip.ParseAddr(host)
	return e == nil && ip.Is4() && (ip.IsPrivate() || ip.IsLoopback())
}
func Collector() (server *http.Server, pair string, err error) {
	pub, key, e := ed25519.GenerateKey(rand.Reader)
	if e != nil {
		return nil, "", e
	}
	cert := &x509.Certificate{SerialNumber: big.NewInt(1), NotBefore: time.Now().Add(-time.Minute), NotAfter: time.Now().AddDate(1, 0, 0), KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}}
	der, e := x509.CreateCertificate(rand.Reader, cert, cert, pub, key)
	if e != nil {
		return nil, "", e
	}
	pin := sha256.Sum256(der)
	secret := make([]byte, 16)
	rand.Read(secret)
	token := hex.EncodeToString(secret)
	mux := http.NewServeMux()
	mux.HandleFunc("GET /v1/host", func(w http.ResponseWriter, r *http.Request) {
		peer, _, _ := net.SplitHostPort(r.RemoteAddr)
		if !private(peer) || subtle.ConstantTimeCompare([]byte("Bearer "+token), []byte(r.Header.Get("Authorization"))) != 1 {
			http.Error(w, "Forbidden", 403)
			return
		}
		c, e := Read()
		if e != nil {
			http.Error(w, "Unavailable", 503)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		w.Header().Set("Cache-Control", "no-store")
		json.NewEncoder(w).Encode(c)
	})
	server = &http.Server{Handler: mux, ReadTimeout: 4 * time.Second, WriteTimeout: 4 * time.Second, IdleTimeout: 10 * time.Second, MaxHeaderBytes: 8192, TLSConfig: &tls.Config{MinVersion: tls.VersionTLS13, Certificates: []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: key}}}}
	return server, hex.EncodeToString(pin[:]) + token, nil
}

type Reader struct {
	client     *http.Client
	url, token string
}

func Remote(host string, port int, code string) (*Reader, error) {
	code = strings.TrimSpace(code)
	key, e := hex.DecodeString(code)
	if !private(host) || port < 1 || port > 65535 || e != nil || len(key) != 48 {
		return nil, errors.New("请填写内网采集器 IPv4、端口及完整配对码")
	}
	// Pinned ephemeral leaf replaces the public CA and hostname trust model.
	conf := &tls.Config{MinVersion: tls.VersionTLS13, InsecureSkipVerify: true, VerifyConnection: func(s tls.ConnectionState) error {
		if len(s.PeerCertificates) == 1 {
			digest := sha256.Sum256(s.PeerCertificates[0].Raw)
			if subtle.ConstantTimeCompare(digest[:], key[:32]) == 1 {
				return nil
			}
		}
		return errors.New("采集器证书不匹配")
	}}
	client := &http.Client{Transport: &http.Transport{TLSClientConfig: conf, IdleConnTimeout: 5 * time.Second}, Timeout: 1500 * time.Millisecond, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	return &Reader{client, fmt.Sprintf("https://%s:%d/v1/host", host, port), hex.EncodeToString(key[32:])}, nil
}
func (r *Reader) Read(ctx context.Context) (Counters, error) {
	if r == nil {
		return Read()
	}
	req, err := http.NewRequestWithContext(ctx, "GET", r.url, nil)
	if err != nil {
		return Counters{}, err
	}
	req.Header.Set("Authorization", "Bearer "+r.token)
	resp, e := r.client.Do(req)
	if e != nil {
		return Counters{}, errors.New("采集器连接失败，请检查地址和配对码")
	}
	defer resp.Body.Close()
	var c Counters
	if resp.StatusCode != 200 || json.NewDecoder(io.LimitReader(resp.Body, 2048)).Decode(&c) != nil || c.Memory == 0 || c.Available > c.Memory || c.Total < c.Idle {
		return Counters{}, errors.New("采集失败，请核对配对码与主机状态")
	}
	return c, nil
}
func (r *Reader) Close() {
	if r != nil {
		r.client.CloseIdleConnections()
	}
}
