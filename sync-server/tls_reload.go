package main

import (
	"crypto/tls"
	"os"
	"sync"
	"time"
)

// certReloader transparently reloads TLS certificate/key files when their mtime changes,
// so automated certificate renewal (e.g. systemd timers / ACME) never requires restarting daylist-sync.
type certReloader struct {
	certPath string
	keyPath  string

	mu          sync.RWMutex
	cert        *tls.Certificate
	certModTime time.Time
	keyModTime  time.Time
}

func newCertReloader(certPath, keyPath string) (*certReloader, error) {
	r := &certReloader{certPath: certPath, keyPath: keyPath}
	if err := r.reloadIfChanged(); err != nil {
		return nil, err
	}
	return r, nil
}

func (r *certReloader) reloadIfChanged() error {
	cInfo, err := os.Stat(r.certPath)
	if err != nil {
		return err
	}
	kInfo, err := os.Stat(r.keyPath)
	if err != nil {
		return err
	}

	r.mu.RLock()
	unchanged := r.cert != nil && cInfo.ModTime().Equal(r.certModTime) && kInfo.ModTime().Equal(r.keyModTime)
	r.mu.RUnlock()
	if unchanged {
		return nil
	}

	loaded, err := tls.LoadX509KeyPair(r.certPath, r.keyPath)
	if err != nil {
		return err
	}
	r.mu.Lock()
	r.cert = &loaded
	r.certModTime = cInfo.ModTime()
	r.keyModTime = kInfo.ModTime()
	r.mu.Unlock()
	return nil
}

func (r *certReloader) GetCertificate(_ *tls.ClientHelloInfo) (*tls.Certificate, error) {
	_ = r.reloadIfChanged()
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.cert, nil
}
