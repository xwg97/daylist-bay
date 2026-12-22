package main

import (
	"database/sql"
	"fmt"
	"os"
	"path/filepath"
	"sync"
	"time"

	_ "modernc.org/sqlite"
)

type Store struct {
	db *sql.DB
	mu sync.Mutex
}

type User struct {
	ID       int64
	Username string
	KdfSalt  string
	AuthHash string
	Seq      int64
}

type SyncItem struct {
	ItemID     string `json:"item_id"`
	Version    int64  `json:"version"`
	Seq        int64  `json:"seq"`
	Deleted    bool   `json:"deleted"`
	Ciphertext string `json:"ciphertext"`
	UpdatedAt  int64  `json:"updated_at"`
}

type PushChange struct {
	ItemID      string `json:"item_id"`
	BaseVersion int64  `json:"base_version"`
	Version     int64  `json:"version"`
	Deleted     bool   `json:"deleted"`
	Ciphertext  string `json:"ciphertext"`
}

type PushConflict struct {
	ItemID        string `json:"item_id"`
	ServerVersion int64  `json:"server_version"`
	ServerSeq     int64  `json:"server_seq"`
	Deleted       bool   `json:"deleted"`
	Ciphertext    string `json:"ciphertext"`
}

type DeviceInfo struct {
	DeviceID   string `json:"device_id"`
	DeviceName string `json:"device_name"`
	CreatedAt  int64  `json:"created_at"`
	LastSeenAt int64  `json:"last_seen_at"`
}

type PairRecord struct {
	PairID          string
	UserID          int64
	Username        string
	EncryptedBundle string
	ExpiresAt       int64
}

func OpenStore(dbPath string) (*Store, error) {
	if err := os.MkdirAll(filepath.Dir(dbPath), 0o755); err != nil {
		return nil, err
	}
	dsn := fmt.Sprintf("file:%s?_pragma=journal_mode(WAL)&_pragma=busy_timeout(5000)&_pragma=foreign_keys(ON)", dbPath)
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1) // SQLite WAL serialized writer guarantees zero lock contention
	if err := initSchema(db); err != nil {
		_ = db.Close()
		return nil, err
	}
	return &Store{db: db}, nil
}

func (s *Store) Close() error {
	return s.db.Close()
}

func initSchema(db *sql.DB) error {
	ddl := `
CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT NOT NULL UNIQUE,
    kdf_salt TEXT NOT NULL,
    auth_hash TEXT NOT NULL,
    seq INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS devices (
    device_id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    device_name TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    created_at INTEGER NOT NULL,
    last_seen_at INTEGER NOT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS items (
    user_id INTEGER NOT NULL,
    item_id TEXT NOT NULL,
    version INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    deleted INTEGER NOT NULL DEFAULT 0,
    ciphertext TEXT NOT NULL,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, item_id),
    FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_items_user_seq ON items(user_id, seq);

CREATE TABLE IF NOT EXISTS pairings (
    pair_id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    encrypted_bundle TEXT NOT NULL,
    expires_at INTEGER NOT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
);
`
	_, err := db.Exec(ddl)
	return err
}

func (s *Store) CreateUser(username, kdfSalt, authHash string) (*User, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	now := time.Now().UnixMilli()
	res, err := s.db.Exec(
		`INSERT INTO users(username, kdf_salt, auth_hash, seq, created_at) VALUES (?, ?, ?, 0, ?)`,
		username, kdfSalt, authHash, now,
	)
	if err != nil {
		return nil, err
	}
	id, err := res.LastInsertId()
	if err != nil {
		return nil, err
	}
	return &User{ID: id, Username: username, KdfSalt: kdfSalt, AuthHash: authHash, Seq: 0}, nil
}

func (s *Store) GetUserByUsername(username string) (*User, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	u := &User{}
	err := s.db.QueryRow(
		`SELECT id, username, kdf_salt, auth_hash, seq FROM users WHERE username = ?`,
		username,
	).Scan(&u.ID, &u.Username, &u.KdfSalt, &u.AuthHash, &u.Seq)
	if err != nil {
		return nil, err
	}
	return u, nil
}

func (s *Store) GetUserSeq(userID int64) (int64, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	var seq int64
	err := s.db.QueryRow(`SELECT seq FROM users WHERE id = ?`, userID).Scan(&seq)
	return seq, err
}

func (s *Store) CreateDevice(userID int64, deviceID, deviceName, tokenHash string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	now := time.Now().UnixMilli()
	_, err := s.db.Exec(
		`INSERT INTO devices(device_id, user_id, device_name, token_hash, created_at, last_seen_at) VALUES (?, ?, ?, ?, ?, ?)`,
		deviceID, userID, deviceName, tokenHash, now, now,
	)
	return err
}

func (s *Store) AuthenticateToken(tokenHash string) (userID int64, username string, deviceID string, err error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	err = s.db.QueryRow(
		`SELECT d.user_id, u.username, d.device_id
		 FROM devices d JOIN users u ON u.id = d.user_id
		 WHERE d.token_hash = ?`,
		tokenHash,
	).Scan(&userID, &username, &deviceID)
	if err == nil {
		_, _ = s.db.Exec(`UPDATE devices SET last_seen_at = ? WHERE device_id = ?`, time.Now().UnixMilli(), deviceID)
	}
	return
}

func (s *Store) ListDevices(userID int64) ([]DeviceInfo, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	rows, err := s.db.Query(
		`SELECT device_id, device_name, created_at, last_seen_at FROM devices WHERE user_id = ? ORDER BY last_seen_at DESC`,
		userID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]DeviceInfo, 0)
	for rows.Next() {
		var d DeviceInfo
		if err := rows.Scan(&d.DeviceID, &d.DeviceName, &d.CreatedAt, &d.LastSeenAt); err != nil {
			return nil, err
		}
		out = append(out, d)
	}
	return out, nil
}

func (s *Store) DeleteDevice(userID int64, deviceID string) (bool, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	res, err := s.db.Exec(`DELETE FROM devices WHERE user_id = ? AND device_id = ?`, userID, deviceID)
	if err != nil {
		return false, err
	}
	n, _ := res.RowsAffected()
	return n > 0, nil
}

func (s *Store) CreatePairing(pairID string, userID int64, encryptedBundle string, ttl time.Duration) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	now := time.Now().UnixMilli()
	_, _ = s.db.Exec(`DELETE FROM pairings WHERE expires_at < ?`, now)
	_, err := s.db.Exec(
		`INSERT INTO pairings(pair_id, user_id, encrypted_bundle, expires_at) VALUES (?, ?, ?, ?)`,
		pairID, userID, encryptedBundle, now+ttl.Milliseconds(),
	)
	return err
}

func (s *Store) ClaimPairing(pairID string) (*PairRecord, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	now := time.Now().UnixMilli()
	tx, err := s.db.Begin()
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback() }()

	rec := &PairRecord{PairID: pairID}
	err = tx.QueryRow(
		`SELECT p.user_id, u.username, p.encrypted_bundle, p.expires_at
		 FROM pairings p JOIN users u ON u.id = p.user_id
		 WHERE p.pair_id = ?`,
		pairID,
	).Scan(&rec.UserID, &rec.Username, &rec.EncryptedBundle, &rec.ExpiresAt)
	if err != nil {
		return nil, err
	}
	// Always consume immediately (single-use)
	if _, err := tx.Exec(`DELETE FROM pairings WHERE pair_id = ?`, pairID); err != nil {
		return nil, err
	}
	if err := tx.Commit(); err != nil {
		return nil, err
	}
	if rec.ExpiresAt < now {
		return nil, sql.ErrNoRows
	}
	return rec, nil
}

func (s *Store) Pull(userID int64, since int64, limit int) (items []SyncItem, cursor int64, hasMore bool, err error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if limit <= 0 || limit > 1000 {
		limit = 500
	}
	if err = s.db.QueryRow(`SELECT seq FROM users WHERE id = ?`, userID).Scan(&cursor); err != nil {
		return nil, 0, false, err
	}
	rows, err := s.db.Query(
		`SELECT item_id, version, seq, deleted, ciphertext, updated_at
		 FROM items WHERE user_id = ? AND seq > ? ORDER BY seq ASC LIMIT ?`,
		userID, since, limit+1,
	)
	if err != nil {
		return nil, cursor, false, err
	}
	defer rows.Close()
	items = make([]SyncItem, 0)
	for rows.Next() {
		var it SyncItem
		var del int
		if err := rows.Scan(&it.ItemID, &it.Version, &it.Seq, &del, &it.Ciphertext, &it.UpdatedAt); err != nil {
			return nil, cursor, false, err
		}
		it.Deleted = del != 0
		items = append(items, it)
	}
	if len(items) > limit {
		hasMore = true
		items = items[:limit]
		cursor = items[len(items)-1].Seq
	}
	return items, cursor, hasMore, nil
}

func (s *Store) Push(userID int64, changes []PushChange) (accepted []SyncItem, conflicts []PushConflict, latestSeq int64, err error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	tx, err := s.db.Begin()
	if err != nil {
		return nil, nil, 0, err
	}
	defer func() { _ = tx.Rollback() }()

	if err := tx.QueryRow(`SELECT seq FROM users WHERE id = ?`, userID).Scan(&latestSeq); err != nil {
		return nil, nil, 0, err
	}

	accepted = make([]SyncItem, 0, len(changes))
	conflicts = make([]PushConflict, 0)
	now := time.Now().UnixMilli()

	for _, ch := range changes {
		if ch.ItemID == "" || ch.Ciphertext == "" || ch.Version <= 0 {
			continue
		}
		var curVer, curSeq int64
		var curDel int
		var curCipher string
		scanErr := tx.QueryRow(
			`SELECT version, seq, deleted, ciphertext FROM items WHERE user_id = ? AND item_id = ?`,
			userID, ch.ItemID,
		).Scan(&curVer, &curSeq, &curDel, &curCipher)

		if scanErr == sql.ErrNoRows {
			if ch.BaseVersion != 0 {
				conflicts = append(conflicts, PushConflict{
					ItemID:        ch.ItemID,
					ServerVersion: 0,
					ServerSeq:     latestSeq,
					Deleted:       true,
					Ciphertext:    "",
				})
				continue
			}
		} else if scanErr != nil {
			return nil, nil, 0, scanErr
		} else if curVer != ch.BaseVersion {
			conflicts = append(conflicts, PushConflict{
				ItemID:        ch.ItemID,
				ServerVersion: curVer,
				ServerSeq:     curSeq,
				Deleted:       curDel != 0,
				Ciphertext:    curCipher,
			})
			continue
		}

		nextVer := curVer + 1
		if ch.Version > nextVer {
			nextVer = ch.Version
		}
		latestSeq++
		delInt := 0
		if ch.Deleted {
			delInt = 1
		}
		if _, err := tx.Exec(
			`INSERT INTO items(user_id, item_id, version, seq, deleted, ciphertext, updated_at)
			 VALUES (?, ?, ?, ?, ?, ?, ?)
			 ON CONFLICT(user_id, item_id) DO UPDATE SET
			   version = excluded.version,
			   seq = excluded.seq,
			   deleted = excluded.deleted,
			   ciphertext = excluded.ciphertext,
			   updated_at = excluded.updated_at`,
			userID, ch.ItemID, nextVer, latestSeq, delInt, ch.Ciphertext, now,
		); err != nil {
			return nil, nil, 0, err
		}
		accepted = append(accepted, SyncItem{
			ItemID:     ch.ItemID,
			Version:    nextVer,
			Seq:        latestSeq,
			Deleted:    ch.Deleted,
			Ciphertext: ch.Ciphertext,
			UpdatedAt:  now,
		})
	}

	if len(accepted) > 0 {
		if _, err := tx.Exec(`UPDATE users SET seq = ? WHERE id = ?`, latestSeq, userID); err != nil {
			return nil, nil, 0, err
		}
	}

	if err := tx.Commit(); err != nil {
		return nil, nil, 0, err
	}
	return accepted, conflicts, latestSeq, nil
}
