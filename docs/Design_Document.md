# Real-Time LAN Messaging System: Design Document

## 1. Architecture (Network & Transport Layers)
- **Network / link layer:** One phone runs a Wi-Fi hotspot; the server laptop and all client phones join it on one local network (no internet required). On startup, `Main` prints `Join: http://<laptop-ip>:8080/`; phones open it in a browser with zero installation or configuration. Hotspot client/AP isolation must be off.
- **Transport layer:** TCP carries all traffic on one port (Javalin/Jetty). TCP provides ordered, reliable delivery within a single connection; our `msgId`/ACK/`serverSeq` layer handles disconnections and reconnects.
- **Per-connection isolation:** Every connection is a `QueuedSession` with its own outbound FIFO queue and virtual sender thread, so a slow or silent phone never blocks other clients.
- **Dead-socket handling:** `HeartbeatMonitor` pings every session every 3 s and closes any session silent for > 8 s (checked every 1 s), keeping other chats unaffected and dropping `/metrics` active count within ≤ 10 s.
- **Message pipeline:** Protocol adapter (A or B) → `InboundDispatcher` (shared core) → `MessageValidator` → `ReliabilityEngine` (dedup, `serverSeq`, persist) → `MessageRouter` → recipients' sessions. Live metrics page: `/metrics.html`.

## 2. Application-Layer Protocols
- **Wire format (both protocols):** Every frame is one `Message`: a compact UTF-8 JSON object on a single line (`JsonCodec`). `body` is never trimmed or altered, so Arabic, quotes, backslashes, `\n`, and `\t` arrive verbatim.

| Field | Meaning |
|---|---|
| `type` | `REGISTER`, `LOGIN`, `CHAT`, `GROUP_CREATE`, `PONG` (client → server); `LOGIN_OK`, `ACK`, `SYNC_BATCH`, `CHAT`, `GROUP_INFO`, `PING`, `ERROR` (server → client) |
| `msgId` | Client idempotency key `<user>-<startMs>-<n>`; prefix enforced server-side, reused on retries |
| `serverSeq` | Global strictly increasing sequence assigned by the server when a message is stored |
| `from` / `to` / `groupId` | Authenticated sender (always set server-side) / 1-on-1 recipient / group (`to` XOR `groupId`) |
| `body`, `timestampMs` | Exact UTF-8 message text; sender's clock when Send was pressed |
| `username`, `password`, `token` | Auth only; password is never stored (BCrypt hash only); neither password nor token is stored in messages or forwarded |
| `lastSeq` | In `LOGIN`: highest `serverSeq` the client already has (`0` on a new device) |
| `members`, `messages`, `error` | Group member list (`GROUP_CREATE`/`GROUP_INFO`); catch-up array (`SYNC_BATCH`); rejection reason (`ERROR`) |

- **Reliability rules (both protocols):**
  - **Persist-before-ACK (no loss):** Server durably saves a message before sending `ACK`; clients retry with the same `msgId` every 2 s until ACKed.
  - **Idempotency (no duplication):** Server stores each `msgId` once; a retry returns the original `ACK` (`serverSeq`) without re-storing or re-routing.
  - **Auto-sync on reconnect:** On every (re)connect, the client sends `lastSeq`; server registers the session and immediately pushes one `SYNC_BATCH` (even if empty) under one lock (`orderLock`), so missed messages appear automatically with no refresh.
- **Protocol A (JSON over WebSocket, `/ws`):** Single persistent full-duplex socket; one WebSocket text frame = one `Message`. First frame is `REGISTER` or `LOGIN` → server sends `LOGIN_OK`, then `SYNC_BATCH`. `ACK` is an async frame on the same socket; `PING`/`PONG` every 3 s maintains liveness.
- **Protocol B (HTTP REST + Server-Sent Events, `/api/b`):** `POST /register` (`200`/`400`) and `POST /login` (`200`/`401`) return `LOGIN_OK` or `ERROR`. `POST /send` carries `token` + `sid` and returns `ACK` synchronously (`200`/`400`/`401`). `GET /stream` pushes `event: message` with `id: <serverSeq>` (`CHAT`/`GROUP_INFO`) or `id: <max serverSeq>` (non-empty `SYNC_BATCH`, omitted on control frames) + single-line `data: <json>`, so browser `EventSource` auto-resumes via `Last-Event-ID`. `POST /ping` every 3 s (`200`/`404` to reopen stream).
- **How Protocol A and Protocol B differ:**
  - **Connection model:** A keeps one bidirectional socket; B pairs one server-push SSE stream with a separate HTTP `POST` per send/ping.
  - **Per-message wire cost (100 B body):** ~320 B on A (send + ACK with 2–8 B WS headers) vs. ~742 B on B (~340 B HTTP headers + repeated UUID `token`/`sid`), ~2.3× more bytes.
  - **Latency & trade-offs:** A is 1.5–1.9× faster (Metric 1); B traverses HTTP-only proxies that block WebSockets and gets native `EventSource` `Last-Event-ID` reconnect. Both share one core, so A and B users chat seamlessly.

## 3. Additional Features
### 3a. Group Chat
- **What it does:** Users create named groups of ≥ 3 registered members; every member receives all group messages across devices (live or after offline reconnect); non-members never see them, and group logs never mix with 1-on-1 chats.
- **How it works:** `GROUP_CREATE` → `DefaultGroupService` validates name (`[A-Za-z0-9_-]{3,32}`) and members, adds the creator, saves group and members in one SQLite transaction, and emits a stored `GROUP_INFO` (`serverSeq`) routed to all members. Group messages are `CHAT` frames with `groupId`; non-members are rejected. The GUI isolates logs under `u:<user>` vs. `g:<groupId>`.
- **Main design decision (one stored copy, fan-out on delivery):** Each group message is stored once (not per member). `DefaultMessageRouter` fans it out to all live sessions of each member, while offline members receive it via normal `lastSeq` resync (`messagesForUser` joins `group_members`). One `serverSeq` guarantees identical ordering and deduplication.
- **Known limits:** Membership is fixed at creation (no add/remove/leave); no group admins; group names are global.

### 3b. Registration & Persistent Storage
- **What it does:** Users register and log in from any device; logging in on a second device loads full history; restarting the server loses no accepted message.
- **How it works:** `DefaultAuthService` hashes passwords with BCrypt (random salt, cost 10) and rejects invalid credentials. Login issues a random UUID token persisted in SQLite `tokens` for silent reconnects. `SqliteMessageStore` stores messages, users, groups, and tokens in one SQLite DB (`WAL`, `synchronous=FULL`, PreparedStatements only); a new device sends `lastSeq = 0` to sync all history.
- **Main design decision (persist before ACK):** `store.save()` flushes to disk before `ACK` is sent, guaranteeing every ACKed message survives a server restart.
- **Known limits:** Single SQLite file is a single point of failure; tokens do not expire; no password reset; database is unencrypted at rest.

<!-- pagebreak -->

## 4. Performance Evaluation
- **Method (all 3 metrics):** `com.csen503.tools.Bench` runs senders and receivers in one JVM so both timestamps share one clock (`latency = receiveMs − sendMs`, eliminating cross-device clock skew). 3 runs per configuration after warm-up; **0 lost and 0 duplicates in every run**. Raw CSVs and charts: `benchmarks/`.

### Metric 1: Protocol A vs. Protocol B Latency
- **Setup:** 100 B & 1000 B payloads · 2 clients (1 pair) · Protocols A & B · Wi-Fi LAN interface (`0 m`, single laptop clock) · in-memory store (isolating protocol overhead) · 50 msgs × 3 runs = 150 samples/config.

| Protocol | Payload | Samples | Mean (ms) | Median (ms) | p95 (ms) |
|---|---:|---:|---:|---:|---:|
| Protocol A (WebSocket) | 100 B | 150 | 1.55 | 2.0 | 4 |
| Protocol B (REST + SSE) | 100 B | 150 | 2.95 | 3.0 | 5 |
| Protocol A (WebSocket) | 1000 B | 150 | 1.59 | 1.0 | 4 |
| Protocol B (REST + SSE) | 1000 B | 150 | 2.45 | 2.0 | 5 |

- **Explanation:** Protocol B pays full HTTP `POST` request/response headers (~340 B) plus per-request token lookup and SSE framing on every message, adding 0.9–1.4 ms (1.5–1.9× higher mean latency than A's persistent socket).

### Metric 2: Persistent Storage (SQLite) vs. In-Memory (Additional Feature)
- **Setup:** 200 B payload · 8 clients (4 pairs) · Protocol A · loopback (`0 m`, single laptop) · 30 msgs/sender × 3 runs = 360 samples/store.

| Store | Samples | Mean (ms) | Median (ms) | p95 (ms) |
|---|---:|---:|---:|---:|
| In-memory | 360 | 1.81 | 2.0 | 3 |
| SQLite (`synchronous=FULL`) | 360 | 4.80 | 5.0 | 8 |

- **Explanation:** SQLite waits for disk `fsync` before ACKing, adding ~3 ms (2.7× in-memory mean). We keep SQLite as default because 3 ms is imperceptible to users while ensuring zero loss across server restarts.

### Metric 3: Scalability (Active Connections)
- **Setup:** 100 B payload · 2, 4, 8, and 16 clients (1–8 pairs) · Protocol A · loopback (`0 m`, single laptop) · SQLite · 30 msgs/sender × 3 runs.

| Clients | Samples | Mean (ms) | Median (ms) | p95 (ms) |
|---:|---:|---:|---:|---:|
| 2 | 90 | 5.48 | 5.0 | 11 |
| 4 | 180 | 6.22 | 5.0 | 14 |
| 8 | 360 | 5.90 | 5.0 | 13 |
| 16 | 720 | 8.97 | 8.0 | 18 |

- **Explanation:** Latency stays flat (~5.5–6.2 ms) from 2 to 8 clients because each `QueuedSession` has its own non-blocking queue and virtual sender thread. At 16 clients it rises ~3 ms as simultaneous bursts serialize on SQLite's single writer (`fsync`).
