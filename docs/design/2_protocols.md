## 2. Application-Layer Protocols (A and B)

Both protocols share one UTF-8 compact JSON schema (`JsonCodec`: one `Message` object on one line, never modifying `body`) and route through the same `InboundDispatcher`, `DefaultReliabilityEngine`, and `DefaultMessageRouter` so Protocol A and Protocol B users chat transparently.

### Protocol A — JSON over WebSocket (`ws://<host>:<port>/ws`)
- **Transport & framing:** single persistent full-duplex WebSocket over TCP; one WebSocket text frame = one compact UTF-8 JSON `Message`.
- **Login handshake:** first client frame must be `REGISTER` (`username`, `password`, `lastSeq`) or `LOGIN` (`username`+`password` or `token`, `lastSeq`). Server replies `LOGIN_OK` (`username`, `token`), then immediately pushes `SYNC_BATCH` (always sent, even if empty). Any auth failure sends `ERROR` and closes the socket.
- **Message types:**

| Type | Direction | Key fields |
|---|---|---|
| `REGISTER` / `LOGIN` | C → S | `username`, `password` (or `token`), `lastSeq` |
| `CHAT` | C ↔ S | `msgId`, `to` XOR `groupId`, `body`, `timestampMs` (+ server sets `from`, `serverSeq`) |
| `GROUP_CREATE` | C → S | `msgId`, `groupId`, `members`, `timestampMs` |
| `GROUP_INFO` | S → C | `msgId`, `serverSeq`, `from` (creator), `groupId`, `members`, `timestampMs` |
| `LOGIN_OK` | S → C | `username`, `token` |
| `ACK` | S → C | `msgId`, `serverSeq` (sent only after durable storage) |
| `SYNC_BATCH` | S → C | `messages` (all visible stored messages with `serverSeq > lastSeq`, ascending) |
| `PING` / `PONG` | S → C / C → S | `timestampMs` (keepalive heartbeat) |
| `ERROR` | S → C | `msgId` (if known), `error` |

- **Key field semantics & reliability rules:**
  - `msgId` (`<username>-<startTimeMs>-<counter>`): client-generated idempotency key; server enforces the `<username>-` prefix to prevent cross-user collisions and deduplicates retries without re-storing or re-routing.
  - `serverSeq`: global strictly increasing sequence assigned by `DefaultReliabilityEngine`; persisted via `store.save()` **before** `ACK` is returned (persist-before-ACK).
  - `from`: always overwritten server-side from the authenticated session; secrets (`password`, `token`, `username`, `lastSeq`) are stripped via `withoutSecrets()` before storage/routing.
  - `lastSeq`: highest `serverSeq` received by the client (`0` for a new device); drives automatic gap-free `SYNC_BATCH` catch-up on connect/reconnect.
  - **Heartbeat:** server sends `PING` every 3 s; client replies `PONG`; any session silent for > 8 s is closed (checked every 1 s, removing vanished phones within ≤ 10 s).

### Protocol B — HTTP REST + Server-Sent Events (`/api/b`)
- **Endpoints:**

| Method & Path | Request | Response |
|---|---|---|
| `POST /api/b/register` | `REGISTER` JSON (`username`, `password`) | `200 LOGIN_OK` / `400 ERROR` |
| `POST /api/b/login` | `LOGIN` JSON (`username`+`password` or `token`) | `200 LOGIN_OK` / `401 ERROR` |
| `GET /api/b/stream?token=T&sid=S&lastSeq=N` | Header `Last-Event-ID` (if valid) overrides `lastSeq` | One-way SSE stream; first event is always `SYNC_BATCH`; bad token → one `ERROR` event then close |
| `POST /api/b/send` | `CHAT` or `GROUP_CREATE` JSON with `token` (and optional `sid`) | `200 ACK` (after durable save) / `400 ERROR` / `401 ERROR` |
| `POST /api/b/ping` | `{"type":"PONG","token":"T","sid":"S"}` every 3 s | `200 PONG` (touches session) / `401 ERROR` / `404 ERROR` (reopen stream) |

- **SSE framing & resume:** every event uses `event: message` and single-line compact JSON `data: <json>` (newlines inside `body` are JSON-escaped so `data:` never splits). `id:` is set to `serverSeq` for `CHAT`/`GROUP_INFO`, max `serverSeq` for a non-empty `SYNC_BATCH`, and omitted otherwise. Browser `EventSource` automatically reconnects with `Last-Event-ID`, giving gap-free resume; reconnecting with the same `sid` closes any stale Protocol B session first.
- **Synchronous ACK:** unlike Protocol A's asynchronous frame, `POST /api/b/send` returns the `ACK` directly in the HTTP `200` response body once `InboundDispatcher` persists and enqueues the message.

### Protocol A vs. Protocol B Comparison
- **Connection model:** Protocol A uses one persistent full-duplex WebSocket; Protocol B uses one long-lived HTTP response stream (server → client SSE) plus an independent HTTP `POST` per client send/ping.
- **Per-message wire overhead (100-byte UTF-8 body, `alice` → `bob`):**
  - **Protocol A:** ~221 B JSON (includes Gson's primitive `long` fields) + **8 B** client WebSocket header (2 B base + 2 B extended length + 4 B mask) ≈ **229 B** send; ~89 B `ACK` JSON + **2 B** server WS header ≈ **91 B** ACK; **4 B** server WS header on delivery (~236 B delivered JSON).
  - **Protocol B:** ~313 B JSON (~221 B + 92 B for UUID `token` and `sid`) + **~200 B** HTTP/1.1 `POST` headers ≈ **513 B** send; **~140 B** HTTP `200` headers + ~89 B `ACK` JSON ≈ **229 B** ACK; **~29 B** SSE framing (`event:`/`id:`/`data:`/`\n\n`) on delivery (~2.3× send+ACK bytes vs. A).
- **Latency:** Protocol A achieves ~1.5×–1.9× lower mean latency (`1.55–1.59 ms` mean, `4 ms` p95 vs. `2.45–2.95 ms` mean, `5 ms` p95 on Protocol B for 100 B and 1000 B payloads, 150 samples each) by avoiding per-message HTTP request/response header parsing and round-trip framing (see Section 4, *Latency: Protocol A vs B*).
- **Dead-client detection & recovery:** A detects drops via TCP close or 3 s `PING`/`PONG` (> 8 s timeout); B detects drops via SSE write failure (`SseClient.terminated()`), missed 3 s `POST /api/b/ping` (> 8 s timeout), or `404` on `/ping` prompting stream reopen. Both recover identically using `token` + `lastSeq` (`Last-Event-ID` on B) and outbox retry with the same `msgId`.
- **When to pick each:** choose **Protocol A** for low-latency, high-frequency bidirectional chat; choose **Protocol B** behind strict HTTP-only proxies/firewalls that block WebSocket upgrades or when leveraging native browser `EventSource` auto-reconnect.

### Verification Steps (M2-CP6)
- Automated end-to-end check (`mvn verify -Pintegration`, `ProtocolBEndToEndTest`) runs against the full merged `ServerApp` (`--protocols A,B --store sqlite`, real `WebSocketAdapter`, `RestSseAdapter`, `HeartbeatMonitor`, `DefaultMetrics`, `CoreRoutes`, `DefaultGroupService`, `DefaultMessageRouter`, `DefaultAuthService`, `SqliteMessageStore`) with `ChatClient` on both protocols, verifying:
  - Cross-protocol A ↔ B 1-on-1 and group chat through the shared core.
  - Protocol B offline scenario (`disconnectAbruptly()` → 1..10 sent → `reconnect()`) delivering exact 1..10 with zero loss and zero duplicates.
  - Closing a Protocol B client dropping `GET /metrics` `activeConnections` by 1 within ≤ 10 s, plus full SQLite history sync after server restart.
