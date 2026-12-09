# Real-Time LAN Messaging System: Design Document
CSEN 503 · Winter 2026 · Team NetWorkingDead · Full sections in `docs/design/`

## 1. Architecture (network, transport)
- **Network / link:** a phone runs a Wi-Fi hotspot; the laptop (server) and every phone join it, so all share one local network (no internet). At start-up `Main` prints `Join: http://<laptop-ip>:8080/`; phones open it in the browser, nothing to install. Hotspot client isolation must be off.
- **Transport:** TCP for everything, on one port (Javalin/Jetty). TCP keeps one connection ordered and reliable; our `msgId`/ACK/`serverSeq` rules cover a connection that drops and comes back.
- **No phone blocks another:** each connection is a `QueuedSession` with its own outbound queue and sender thread.
- **Closed sockets:** the server pings every 3 s and closes a session silent for 8 s, so the others keep chatting and `/metrics` drops within 10 s.
- **Path of a message:** adapter (A or B) → `InboundDispatcher` (one core for both) → validate → `ReliabilityEngine` (dedup, number, save) → `MessageRouter` → recipients' sessions. Live metrics page: `/metrics.html`.

## 2. Application-Layer Protocols
- **Format (both protocols):** every frame is one `Message`: a compact UTF-8 JSON object on one line. The body is never trimmed or changed, so Arabic, quotes, `\n` and `\t` arrive exactly as typed.

| Field | Meaning |
|---|---|
| `type` | `REGISTER`, `LOGIN`, `CHAT`, `GROUP_CREATE`, `PONG` (client); `LOGIN_OK`, `ACK`, `SYNC_BATCH`, `CHAT`, `GROUP_INFO`, `PING`, `ERROR` (server) |
| `msgId` | made by the sender, `<user>-<startMs>-<n>`; reused on every retry |
| `serverSeq` | global increasing number given by the server when it saves the message |
| `from` / `to` / `groupId` | sender (set by the server from the login) / 1-on-1 recipient / group; `to` XOR `groupId` |
| `body`, `timestampMs` | the text; the sender's clock when Send was pressed |
| `username`, `password`, `token` | login only; password and token are never stored or forwarded |
| `lastSeq` | in `LOGIN`: the highest `serverSeq` the client already has (0 on a new device) |
| `members`, `messages`, `error` | group members; the list in a `SYNC_BATCH`; the reason in an `ERROR` |

- **Rules (both protocols):**
  - The server saves a message **before** it sends the `ACK`; the client resends with the same `msgId` until ACKed → no loss.
  - The server stores each `msgId` once and ACKs a retry again without a second copy → no duplication.
  - On every (re)connect the client sends `lastSeq`; the server first sends a `SYNC_BATCH` of everything newer → missed messages appear by themselves.
- **Protocol A, JSON over WebSocket (`/ws`):** one persistent full-duplex connection; **one WebSocket text frame = one `Message`**. The first frame is `REGISTER`/`LOGIN`; the server replies `LOGIN_OK`, then always a `SYNC_BATCH`. The `ACK` comes back as a separate frame; `PING`/`PONG` frames are the heartbeat.
- **Protocol B, HTTP REST + Server-Sent Events (`/api/b`):** `POST /register`, `/login` → `LOGIN_OK`. Sending is `POST /send` with the `token`, and **the `ACK` is the HTTP response**. Receiving is one `GET /stream` SSE stream; each event is `id: <serverSeq>` + `data: <one-line JSON>`, so the browser reconnects with `Last-Event-ID` and loses nothing. `POST /ping` every 3 s.
- **How A and B differ:**
  - A uses one socket both ways; B uses a one-way stream down plus a new HTTP request for every send.
  - A 100 B message costs about 320 B on A but 742 B on B (send + ACK; HTTP headers and the token repeated every time).
  - A's ACK is a frame on the same socket; B's ACK is the reply to the `POST`.
  - A is faster (Metric 1); B works on networks that block WebSocket, and the browser's `EventSource` reconnects by itself.

## 3. Additional Features
### 3a. Group chat
- **What it does:** a user creates a group of 3 or more registered users; every member gets each message on all their devices, live or after reconnecting; non-members never see it, and group messages never appear in 1-on-1 chats.
- **How it works:** `GROUP_CREATE` → `DefaultGroupService` checks the name and members, adds the creator, and saves group and members in one SQLite transaction. It returns a `GROUP_INFO` that is stored and sent to every member. A group message is a `CHAT` with `groupId`; non-members are rejected. The web client keeps `u:bob` and `g:team` chats separate.
- **Main design decision: one stored copy, fan-out on delivery.** A group message is stored once (not once per member). `DefaultMessageRouter` sends it to every live session of each member; an offline member gets it through the normal `lastSeq` resync. One `serverSeq` per message, so all members see the same order and each message exactly once.
- **Known limits:** members are fixed at creation (no add or leave); no group admins; group names are global.

### 3b. Registration and persistent storage
- **What it does:** users register and log in from any device; a second device shows the full history; a server restart loses no accepted message.
- **How it works:** passwords are hashed with BCrypt (random salt), never stored in plain text; a wrong password is rejected. Login returns a random token, stored, so phones reconnect silently. Messages, users, groups and tokens are in one SQLite file (WAL, `synchronous=FULL`); a new device sends `lastSeq` 0 and gets everything.
- **Main design decision: persist before ACK.** A message is on disk before its `ACK`, so an ACKed message survives a restart.
- **Known limits:** one database file (single point of failure); tokens never expire; no password reset; data unencrypted on disk.

## 4. Performance Evaluation
- **Method (all metrics):** `com.csen503.tools.Bench` runs senders and receivers in one JVM, so both timestamps use one clock. Latency = receive time − send time. 3 runs per configuration; **0 lost and 0 duplicates in every run**. Raw CSVs and charts: `benchmarks/`.

**Metric 1: Protocol A vs B latency.** Message size 100 B and 1000 B · 2 clients (1 pair) · Protocols A and B · Wi-Fi LAN · in-memory store · 50 messages × 3 runs = 150 samples each.

| Protocol | Size | Mean (ms) | Median (ms) | p95 (ms) |
|---|---:|---:|---:|---:|
| A | 100 B | 1.55 | 2.0 | 4 |
| B | 100 B | 2.95 | 3.0 | 5 |
| A | 1000 B | 1.59 | 1.0 | 4 |
| B | 1000 B | 2.45 | 2.0 | 5 |

- **Why:** B pays a full HTTP request and response (about 340 B of headers plus a token lookup) for every message, so its mean is 1.5-1.9× higher.

**Metric 2: SQLite vs in-memory (additional feature).** Size 200 B · 8 clients (4 pairs) · Protocol A · loopback (one laptop) · 360 samples each.

| Store | Mean (ms) | Median (ms) | p95 (ms) |
|---|---:|---:|---:|
| In-memory | 1.81 | 2.0 | 3 |
| SQLite | 4.80 | 5.0 | 8 |

- **Why:** SQLite waits until the message is really on disk (`fsync`) before the ACK: about 3 ms more (2.7×). We keep it, because an ACKed message then survives a restart, and 3 ms is far below what a person notices.

**Metric 3: scalability.** Size 100 B · 2 to 16 clients · Protocol A · loopback (one laptop) · SQLite · 30 messages per sender × 3 runs.

| Clients | Samples | Mean (ms) | Median (ms) | p95 (ms) |
|---:|---:|---:|---:|---:|
| 2 | 90 | 5.48 | 5.0 | 11 |
| 4 | 180 | 6.22 | 5.0 | 14 |
| 8 | 360 | 5.90 | 5.0 | 13 |
| 16 | 720 | 8.97 | 8.0 | 18 |

- **Why:** flat from 2 to 8 clients, because every session has its own queue and sender thread. At 16 it rises about 3 ms: all senders fire at once and SQLite writes one message at a time, so the end of each burst waits.
