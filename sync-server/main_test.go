package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/gorilla/websocket"
)

func TestFullE2EERelaySyncPairingAndWebSocketPush(t *testing.T) {
	dbPath := filepath.Join(t.TempDir(), "sync.db")
	store, err := OpenStore(dbPath)
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	defer store.Close()

	srv := NewServer(store, true)
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

	// 1. Register Desktop Device A
	regResp := postJSON(t, ts.URL+"/v1/auth/register", "", map[string]any{
		"username":    "alice",
		"kdf_salt":    "c2FsdDEyMzQ1Njc4OTAxMjM0NTY",
		"auth_proof":  "auth_proof_derived_via_hkdf_123456",
		"device_name": "Windows PC",
	}, http.StatusCreated)
	tokenA := regResp["access_token"].(string)
	devA := regResp["device_id"].(string)

	// 2. Desktop A creates one-time QR pairing bundle, Mobile B claims it
	pairResp := postJSON(t, ts.URL+"/v1/pair/create", tokenA, map[string]any{
		"encrypted_bundle": "opaque_encrypted_data_key_bundle_xyz",
	}, http.StatusCreated)
	pairID := pairResp["pair_id"].(string)

	claimResp := postJSON(t, ts.URL+"/v1/pair/claim", "", map[string]any{
		"pair_id":     pairID,
		"device_name": "vivo X200 Pro",
	}, http.StatusOK)
	tokenB := claimResp["access_token"].(string)
	if claimResp["encrypted_bundle"] != "opaque_encrypted_data_key_bundle_xyz" {
		t.Fatalf("unexpected bundle: %v", claimResp["encrypted_bundle"])
	}

	// Second claim with same pair_id MUST fail (single-use)
	postJSON(t, ts.URL+"/v1/pair/claim", "", map[string]any{
		"pair_id":     pairID,
		"device_name": "attacker",
	}, http.StatusNotFound)

	// 3. Desktop A opens WebSocket listener
	wsURL := "ws" + strings.TrimPrefix(ts.URL, "http") + "/v1/ws?token=" + tokenA
	wsConn, _, err := websocket.DefaultDialer.Dial(wsURL, nil)
	if err != nil {
		t.Fatalf("ws dial: %v", err)
	}
	defer wsConn.Close()

	var hello map[string]any
	if err := wsConn.ReadJSON(&hello); err != nil {
		t.Fatalf("ws hello: %v", err)
	}
	if hello["type"] != "hello" || int(hello["seq"].(float64)) != 0 {
		t.Fatalf("unexpected hello: %v", hello)
	}

	// 4. Mobile B pushes an encrypted task -> Desktop A must receive instant WS push!
	pushB := postJSON(t, ts.URL+"/v1/sync/push", tokenB, map[string]any{
		"changes": []map[string]any{
			{
				"item_id":      "task-001",
				"base_version": 0,
				"version":      1,
				"deleted":      false,
				"ciphertext":   "v1:encrypted_blob_from_phone",
			},
		},
	}, http.StatusOK)
	if int(pushB["cursor"].(float64)) != 1 {
		t.Fatalf("expected cursor 1, got %v", pushB["cursor"])
	}

	_ = wsConn.SetReadDeadline(time.Now().Add(2 * time.Second))
	var evt map[string]any
	if err := wsConn.ReadJSON(&evt); err != nil {
		t.Fatalf("expected WS changed event: %v", err)
	}
	if evt["type"] != "changed" || int(evt["seq"].(float64)) != 1 {
		t.Fatalf("unexpected ws event: %v", evt)
	}

	// 5. Desktop A pulls since=0 and gets task-001
	req, _ := http.NewRequest("GET", ts.URL+"/v1/sync/pull?since=0", nil)
	req.Header.Set("Authorization", "Bearer "+tokenA)
	resp, err := http.DefaultClient.Do(req)
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("pull failed: %v", err)
	}
	var pullA map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&pullA)
	resp.Body.Close()
	items := pullA["items"].([]any)
	if len(items) != 1 {
		t.Fatalf("expected 1 item, got %d", len(items))
	}

	// 6. Optimistic concurrency check: Desktop A pushes with stale base_version=0 -> conflict!
	conflictPush := postJSON(t, ts.URL+"/v1/sync/push", tokenA, map[string]any{
		"changes": []map[string]any{
			{
				"item_id":      "task-001",
				"base_version": 0,
				"version":      1,
				"deleted":      false,
				"ciphertext":   "v1:stale_write_from_pc",
			},
		},
	}, http.StatusOK)
	conflicts := conflictPush["conflicts"].([]any)
	if len(conflicts) != 1 {
		t.Fatalf("expected 1 conflict, got %v", conflictPush)
	}

	// 7. Device listing & revocation works
	reqDev, _ := http.NewRequest("GET", ts.URL+"/v1/devices", nil)
	reqDev.Header.Set("Authorization", "Bearer "+tokenA)
	respDev, err := http.DefaultClient.Do(reqDev)
	if err != nil || respDev.StatusCode != http.StatusOK {
		t.Fatalf("list devices failed: %v", err)
	}
	var devBody map[string]any
	_ = json.NewDecoder(respDev.Body).Decode(&devBody)
	respDev.Body.Close()
	if devBody["current_device_id"] != devA || len(devBody["devices"].([]any)) != 2 {
		t.Fatalf("unexpected devices: %v", devBody)
	}
}

func postJSON(t *testing.T, url, bearer string, body any, wantStatus int) map[string]any {
	t.Helper()
	b, _ := json.Marshal(body)
	req, err := http.NewRequest("POST", url, bytes.NewReader(b))
	if err != nil {
		t.Fatalf("new request: %v", err)
	}
	req.Header.Set("Content-Type", "application/json")
	if bearer != "" {
		req.Header.Set("Authorization", "Bearer "+bearer)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("http post %s: %v", url, err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != wantStatus {
		t.Fatalf("POST %s: want %d got %d", url, wantStatus, resp.StatusCode)
	}
	var out map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&out)
	return out
}
