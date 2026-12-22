package main

import (
	"encoding/json"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

type wsClient struct {
	userID   int64
	deviceID string
	conn     *websocket.Conn
	send     chan []byte
}

type Hub struct {
	mu      sync.RWMutex
	clients map[int64]map[*wsClient]struct{}
}

func NewHub() *Hub {
	return &Hub{clients: make(map[int64]map[*wsClient]struct{})}
}

func (h *Hub) Register(userID int64, deviceID string, conn *websocket.Conn, currentSeq int64) *wsClient {
	c := &wsClient{
		userID:   userID,
		deviceID: deviceID,
		conn:     conn,
		send:     make(chan []byte, 32),
	}
	h.mu.Lock()
	if h.clients[userID] == nil {
		h.clients[userID] = make(map[*wsClient]struct{})
	}
	h.clients[userID][c] = struct{}{}
	h.mu.Unlock()

	// Send immediate hello frame with current latest seq so reconnecting devices catch up right away
	hello, _ := json.Marshal(map[string]any{
		"type": "hello",
		"seq":  currentSeq,
	})
	c.trySend(hello)

	go h.writeLoop(c)
	go h.readLoop(c)
	return c
}

func (h *Hub) Unregister(c *wsClient) {
	h.mu.Lock()
	if set, ok := h.clients[c.userID]; ok {
		if _, exists := set[c]; exists {
			delete(set, c)
			close(c.send)
			if len(set) == 0 {
				delete(h.clients, c.userID)
			}
		}
	}
	h.mu.Unlock()
	_ = c.conn.Close()
}

func (h *Hub) DisconnectDevice(userID int64, deviceID string) {
	h.mu.RLock()
	var targets []*wsClient
	for c := range h.clients[userID] {
		if c.deviceID == deviceID {
			targets = append(targets, c)
		}
	}
	h.mu.RUnlock()
	for _, c := range targets {
		h.Unregister(c)
	}
}

func (h *Hub) BroadcastChange(userID int64, senderDeviceID string, seq int64) {
	payload, _ := json.Marshal(map[string]any{
		"type":             "changed",
		"seq":              seq,
		"sender_device_id": senderDeviceID,
	})
	h.mu.RLock()
	defer h.mu.RUnlock()
	for c := range h.clients[userID] {
		if c.deviceID == senderDeviceID {
			continue
		}
		c.trySend(payload)
	}
}

func (c *wsClient) trySend(msg []byte) {
	defer func() { _ = recover() }()
	select {
	case c.send <- msg:
	default:
	}
}

func (h *Hub) writeLoop(c *wsClient) {
	ticker := time.NewTicker(30 * time.Second)
	defer func() {
		ticker.Stop()
		h.Unregister(c)
	}()
	for {
		select {
		case msg, ok := <-c.send:
			_ = c.conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
			if !ok {
				_ = c.conn.WriteMessage(websocket.CloseMessage, []byte{})
				return
			}
			if err := c.conn.WriteMessage(websocket.TextMessage, msg); err != nil {
				return
			}
		case <-ticker.C:
			_ = c.conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
			if err := c.conn.WriteMessage(websocket.PingMessage, nil); err != nil {
				return
			}
		}
	}
}

func (h *Hub) readLoop(c *wsClient) {
	defer h.Unregister(c)
	c.conn.SetReadLimit(4096)
	_ = c.conn.SetReadDeadline(time.Now().Add(75 * time.Second))
	c.conn.SetPongHandler(func(string) error {
		return c.conn.SetReadDeadline(time.Now().Add(75 * time.Second))
	})
	for {
		if _, _, err := c.conn.ReadMessage(); err != nil {
			return
		}
		_ = c.conn.SetReadDeadline(time.Now().Add(75 * time.Second))
	}
}
