package main

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"os"
	"strconv"
	"strings"
	"time"

	"github.com/gorilla/websocket"
	"golang.org/x/crypto/bcrypt"
)

const appVersion = "2.1.1"

type Server struct {
	store         *Store
	hub           *Hub
	allowRegister bool
	upgrader      websocket.Upgrader
}

func NewServer(store *Store, allowRegister bool) *Server {
	return &Server{
		store:         store,
		hub:           NewHub(),
		allowRegister: allowRegister,
		upgrader: websocket.Upgrader{
			ReadBufferSize:  1024,
			WriteBufferSize: 1024,
			CheckOrigin:     func(r *http.Request) bool { return true },
		},
	}
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", s.handleHealth)
	mux.HandleFunc("POST /v1/auth/register", s.handleRegister)
	mux.HandleFunc("POST /v1/auth/challenge", s.handleChallenge)
	mux.HandleFunc("POST /v1/auth/login", s.handleLogin)
	mux.HandleFunc("GET /v1/devices", s.withAuth(s.handleListDevices))
	mux.HandleFunc("DELETE /v1/devices/{id}", s.withAuth(s.handleDeleteDevice))
	mux.HandleFunc("POST /v1/pair/create", s.withAuth(s.handlePairCreate))
	mux.HandleFunc("POST /v1/pair/claim", s.handlePairClaim)
	mux.HandleFunc("GET /v1/sync/pull", s.withAuth(s.handlePull))
	mux.HandleFunc("POST /v1/sync/push", s.withAuth(s.handlePush))
	mux.HandleFunc("GET /v1/ws", s.handleWS)
	return mux
}

type authCtx struct {
	userID   int64
	username string
	deviceID string
}

func (s *Server) withAuth(fn func(http.ResponseWriter, *http.Request, authCtx)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		ctx, ok := s.extractAuth(r)
		if !ok {
			writeErr(w, http.StatusUnauthorized, "unauthorized")
			return
		}
		fn(w, r, ctx)
	}
}

func (s *Server) extractAuth(r *http.Request) (authCtx, bool) {
	token := ""
	authHeader := r.Header.Get("Authorization")
	if strings.HasPrefix(authHeader, "Bearer ") {
		token = strings.TrimSpace(strings.TrimPrefix(authHeader, "Bearer "))
	} else if q := r.URL.Query().Get("token"); q != "" {
		token = strings.TrimSpace(q)
	}
	if token == "" {
		return authCtx{}, false
	}
	uid, uname, devID, err := s.store.AuthenticateToken(hashToken(token))
	if err != nil {
		return authCtx{}, false
	}
	return authCtx{userID: uid, username: uname, deviceID: devID}, true
}

func (s *Server) handleHealth(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":             true,
		"service":        "daylist-sync",
		"version":        appVersion,
		"allow_register": s.allowRegister,
	})
}

func (s *Server) handleRegister(w http.ResponseWriter, r *http.Request) {
	if !s.allowRegister {
		writeErr(w, http.StatusForbidden, "registration is disabled on this server")
		return
	}
	var req struct {
		Username   string `json:"username"`
		KdfSalt    string `json:"kdf_salt"`
		AuthProof  string `json:"auth_proof"`
		DeviceName string `json:"device_name"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid json")
		return
	}
	username := normalizeUsername(req.Username)
	if len(username) < 2 || len(username) > 64 || len(req.KdfSalt) < 12 || len(req.AuthProof) < 16 {
		writeErr(w, http.StatusBadRequest, "invalid username, salt, or auth_proof")
		return
	}
	authHashBytes, err := bcrypt.GenerateFromPassword([]byte(req.AuthProof), bcrypt.DefaultCost)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "hash error")
		return
	}
	user, err := s.store.CreateUser(username, req.KdfSalt, string(authHashBytes))
	if err != nil {
		if strings.Contains(strings.ToLower(err.Error()), "unique") {
			writeErr(w, http.StatusConflict, "username already exists")
			return
		}
		writeErr(w, http.StatusInternalServerError, "could not create user")
		return
	}
	token, deviceID, err := s.issueDevice(user.ID, req.DeviceName)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "could not issue device token")
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{
		"access_token": token,
		"device_id":    deviceID,
		"username":     user.Username,
		"kdf_salt":     user.KdfSalt,
	})
}

func (s *Server) handleChallenge(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Username string `json:"username"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid json")
		return
	}
	u, err := s.store.GetUserByUsername(normalizeUsername(req.Username))
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			writeErr(w, http.StatusNotFound, "user not found")
			return
		}
		writeErr(w, http.StatusInternalServerError, "db error")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"username": u.Username,
		"kdf_salt": u.KdfSalt,
	})
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Username   string `json:"username"`
		AuthProof  string `json:"auth_proof"`
		DeviceName string `json:"device_name"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid json")
		return
	}
	u, err := s.store.GetUserByUsername(normalizeUsername(req.Username))
	if err != nil {
		writeErr(w, http.StatusUnauthorized, "invalid credentials")
		return
	}
	if bcrypt.CompareHashAndPassword([]byte(u.AuthHash), []byte(req.AuthProof)) != nil {
		writeErr(w, http.StatusUnauthorized, "invalid credentials")
		return
	}
	token, deviceID, err := s.issueDevice(u.ID, req.DeviceName)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "could not issue token")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"access_token": token,
		"device_id":    deviceID,
		"username":     u.Username,
		"kdf_salt":     u.KdfSalt,
	})
}

func (s *Server) handleListDevices(w http.ResponseWriter, _ *http.Request, ctx authCtx) {
	devs, err := s.store.ListDevices(ctx.userID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "db error")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"current_device_id": ctx.deviceID,
		"devices":           devs,
	})
}

func (s *Server) handleDeleteDevice(w http.ResponseWriter, r *http.Request, ctx authCtx) {
	targetID := r.PathValue("id")
	deleted, err := s.store.DeleteDevice(ctx.userID, targetID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "db error")
		return
	}
	if !deleted {
		writeErr(w, http.StatusNotFound, "device not found")
		return
	}
	s.hub.DisconnectDevice(ctx.userID, targetID)
	writeJSON(w, http.StatusOK, map[string]any{"deleted": true})
}

func (s *Server) handlePairCreate(w http.ResponseWriter, r *http.Request, ctx authCtx) {
	var req struct {
		EncryptedBundle string `json:"encrypted_bundle"`
	}
	if err := decodeJSON(r, &req); err != nil || len(req.EncryptedBundle) < 16 || len(req.EncryptedBundle) > 8192 {
		writeErr(w, http.StatusBadRequest, "invalid encrypted_bundle")
		return
	}
	pairID := randomToken(18)
	ttl := 120 * time.Second
	if err := s.store.CreatePairing(pairID, ctx.userID, req.EncryptedBundle, ttl); err != nil {
		writeErr(w, http.StatusInternalServerError, "could not create pairing")
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{
		"pair_id":    pairID,
		"expires_in": int(ttl.Seconds()),
	})
}

func (s *Server) handlePairClaim(w http.ResponseWriter, r *http.Request) {
	var req struct {
		PairID     string `json:"pair_id"`
		DeviceName string `json:"device_name"`
	}
	if err := decodeJSON(r, &req); err != nil || req.PairID == "" {
		writeErr(w, http.StatusBadRequest, "invalid pair_id")
		return
	}
	rec, err := s.store.ClaimPairing(req.PairID)
	if err != nil {
		writeErr(w, http.StatusNotFound, "pairing code expired or invalid")
		return
	}
	token, deviceID, err := s.issueDevice(rec.UserID, req.DeviceName)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "could not issue device token")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"access_token":     token,
		"device_id":        deviceID,
		"username":         rec.Username,
		"encrypted_bundle": rec.EncryptedBundle,
	})
}

func (s *Server) handlePull(w http.ResponseWriter, r *http.Request, ctx authCtx) {
	since, _ := strconv.ParseInt(r.URL.Query().Get("since"), 10, 64)
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	items, cursor, hasMore, err := s.store.Pull(ctx.userID, since, limit)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "pull failed")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"cursor":   cursor,
		"has_more": hasMore,
		"items":    items,
	})
}

func (s *Server) handlePush(w http.ResponseWriter, r *http.Request, ctx authCtx) {
	var req struct {
		Changes []PushChange `json:"changes"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid json")
		return
	}
	if len(req.Changes) > 500 {
		writeErr(w, http.StatusBadRequest, "too many changes in one batch (max 500)")
		return
	}
	accepted, conflicts, latestSeq, err := s.store.Push(ctx.userID, req.Changes)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "push failed")
		return
	}
	if len(accepted) > 0 {
		s.hub.BroadcastChange(ctx.userID, ctx.deviceID, latestSeq)
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"cursor":    latestSeq,
		"accepted":  accepted,
		"conflicts": conflicts,
	})
}

func (s *Server) handleWS(w http.ResponseWriter, r *http.Request) {
	ctx, ok := s.extractAuth(r)
	if !ok {
		writeErr(w, http.StatusUnauthorized, "unauthorized")
		return
	}
	seq, err := s.store.GetUserSeq(ctx.userID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "db error")
		return
	}
	conn, err := s.upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	s.hub.Register(ctx.userID, ctx.deviceID, conn, seq)
}

func (s *Server) issueDevice(userID int64, deviceName string) (token string, deviceID string, err error) {
	name := strings.TrimSpace(deviceName)
	if name == "" {
		name = "DayList Device"
	}
	if len(name) > 80 {
		name = name[:80]
	}
	token = randomToken(32)
	deviceID = "dev-" + randomToken(9)
	if err = s.store.CreateDevice(userID, deviceID, name, hashToken(token)); err != nil {
		return "", "", err
	}
	return token, deviceID, nil
}

func normalizeUsername(u string) string {
	return strings.ToLower(strings.TrimSpace(u))
}

func randomToken(nBytes int) string {
	b := make([]byte, nBytes)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return base64.RawURLEncoding.EncodeToString(b)
}

func hashToken(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}

func decodeJSON(r *http.Request, dst any) error {
	defer r.Body.Close()
	dec := json.NewDecoder(http.MaxBytesReader(nil, r.Body, 4<<20))
	return dec.Decode(dst)
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeErr(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]string{"error": msg})
}

func main() {
	addr := envOr("DAYLIST_ADDR", ":8444")
	dbPath := envOr("DAYLIST_DB", "./data/daylist-sync.db")
	allowReg := strings.ToLower(envOr("DAYLIST_ALLOW_REGISTER", "true")) != "false"
	tlsCert := os.Getenv("DAYLIST_TLS_CERT")
	tlsKey := os.Getenv("DAYLIST_TLS_KEY")

	store, err := OpenStore(dbPath)
	if err != nil {
		log.Fatalf("open sqlite db failed: %v", err)
	}
	defer store.Close()

	srv := NewServer(store, allowReg)
	httpSrv := &http.Server{
		Addr:              addr,
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	log.Printf("daylist-sync v%s listening on %s (db=%s, allow_register=%v)", appVersion, addr, dbPath, allowReg)
	if tlsCert != "" && tlsKey != "" {
		reloader, err := newCertReloader(tlsCert, tlsKey)
		if err != nil {
			log.Fatalf("load tls certificate failed: %v", err)
		}
		httpSrv.TLSConfig = &tls.Config{
			MinVersion:     tls.VersionTLS12,
			GetCertificate: reloader.GetCertificate,
		}
		log.Fatal(httpSrv.ListenAndServeTLS("", ""))
	} else {
		log.Fatal(httpSrv.ListenAndServe())
	}
}

func envOr(k, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(k)); v != "" {
		return v
	}
	return fallback
}
