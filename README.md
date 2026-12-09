# CSEN 503 Real-Time Messaging System

## What This Project Is
- A Java 21 real-time messaging server that lets phones and laptops on the same Wi-Fi/hotspot register, log in, and chat 1-on-1 or in groups through a browser UI (`http://<laptop-LAN-IP>:8080/`) or Java CLI client.
- Speaks **two application-layer protocols simultaneously** over one shared core: **Protocol A** (JSON over WebSocket at `/ws`) and **Protocol B** (HTTP REST for sending + Server-Sent Events for receiving under `/api/b`).
- Guarantees **zero message loss, zero duplication, and automatic gap-free reconnect sync** using client-generated `msgId` idempotency keys, server-assigned monotonic `serverSeq` numbers, and persist-before-ACK storage in SQLite.

## Requirements
- **JDK 21** (LTS — uses Java 21 virtual threads)
- **Maven 3.9+**

## Build
```bash
mvn -q package
```
This compiles the project, runs all unit tests (excluding `@Tag("integration")`), and builds the runnable fat JAR at `target/chat-server.jar`.

## Run the Server
```bash
java -jar target/chat-server.jar [--port 8080] [--protocols A,B] [--store sqlite|memory] [--db data/chat.db]
```
Defaults: `--port 8080 --protocols A,B --store sqlite --db data/chat.db`.

## How Phones Join (Hotspot / LAN Demo)
1. Connect the server laptop and all team phones to the **same Wi-Fi network or mobile hotspot**.
2. Start the server; note the printed LAN URL (e.g., `http://<laptop-LAN-IP>:8080/`).
3. **Disable hotspot client isolation / AP isolation** (otherwise phones cannot reach the laptop's IP).
4. **Allow Java (`java.exe` / JDK 21) through the laptop firewall** on Private/Public networks for port `8080`.
5. **Set phone auto-lock / screen timeout to 10 minutes or more** so mobile browsers do not suspend sockets during the live demo.
6. Open `http://<laptop-LAN-IP>:8080/` in each phone's browser to register or log in.

## How to Switch Protocols
- **Server-side:** pass `--protocols A`, `--protocols B`, or `--protocols A,B` (default, both active at once; `GET /api/config` advertises enabled protocols with `A` preferred as default).
- **Browser UI:** select **Protocol A (WebSocket)** or **Protocol B (REST + SSE)** in the UI protocol selector before connecting (or reconnect with the other protocol — both share the same accounts, groups, and history).
- **Java CLI / Bench:** pass `--protocol A` or `--protocol B`.

## CLI Client & Benchmark Commands

### Terminal CLI Client (`CliClient`)
Register a new user and chat over Protocol A or B:
```bash
java -cp target/chat-server.jar com.csen503.tools.CliClient \
  --server http://127.0.0.1:8080 --protocol A --user alice --password pass123 --register
```
Log in as an existing user over Protocol B:
```bash
java -cp target/chat-server.jar com.csen503.tools.CliClient \
  --server http://127.0.0.1:8080 --protocol B --user bob --password pass123
```
Interactive commands: `@user text` (1-on-1), `#group text` (group chat), `/group id user1 user2` (create group), `/history`, `/offline` (simulate airplane mode), `/online` (reconnect & auto-sync), `/pending`, `/quit`.

### Latency Benchmark (`Bench`)
Run Protocol A vs. Protocol B latency benchmarks (1 pair, ≥30 messages, 100 B and 1000 B payloads):
```bash
java -cp target/chat-server.jar com.csen503.tools.Bench \
  --server http://127.0.0.1:8080 --protocol A --pairs 1 --messages 30 --size 100 \
  --interval-ms 50 --label protoA_100 --out benchmarks/results/protocol_A_100.csv

java -cp target/chat-server.jar com.csen503.tools.Bench \
  --server http://127.0.0.1:8080 --protocol B --pairs 1 --messages 30 --size 100 \
  --interval-ms 50 --label protoB_100 --out benchmarks/results/protocol_B_100.csv
```
Flags: `--server`, `--protocol A|B`, `--pairs`, `--messages`, `--size`, `--interval-ms`, `--label`, `--out`.

## Tests
- **Unit tests + fat JAR build** (excludes `@Tag("integration")`):
  ```bash
  mvn -q package
  ```
- **Integration tests** (runs `@Tag("integration")` tests after full merge):
  ```bash
  mvn -q verify -Pintegration
  ```

## Repository Layout & Ownership
```text
.
├── pom.xml                                        (M1)
├── README.md                                      (M2)
├── .gitignore                                     (M1)
├── docs/
│   ├── Design_Document.pdf                        (M3 assembles, ≤3 pages)
│   ├── Design_Document.md                         (M3, source of the PDF)
│   ├── build_pdf.py                               (M3, rebuilds the PDF)
│   └── design/
│       ├── 1_architecture.md                      (M1)
│       ├── 2_protocols.md                         (M2)
│       ├── 3a_group_chat.md                       (M3)
│       ├── 3b_registration_persistence.md         (M4)
│       └── 4_performance.md                       (M1 + M2 + M4 subsections)
├── benchmarks/
│   ├── results/                                   (owner of each metric)
│   └── charts/                                    (owner of each metric)
└── src/
    ├── main/
    │   ├── java/com/csen503/
    │   │   ├── app/          Main, Config, ServerApp, CoreRoutes          (M1)
    │   │   ├── core/         Interfaces (FROZEN), QueuedSession           (M1)
    │   │   ├── model/        Message, MessageType                         (FROZEN)
    │   │   ├── codec/        JsonCodec (FROZEN), MessageValidator         (M4)
    │   │   ├── connection/   DefaultSessionRegistry, HeartbeatMonitor     (M1)
    │   │   ├── metrics/      Metrics/Snapshot (FROZEN), DefaultMetrics    (M1)
    │   │   ├── protocol/a/   WebSocketAdapter, WebSocketSession           (M1)
    │   │   ├── protocol/b/   RestSseAdapter, SseSession                   (M2)
    │   │   ├── reliability/  Interfaces (FROZEN), DefaultReliabilityEngine,
    │   │   │                 InboundDispatcher                            (M2)
    │   │   ├── routing/      MessageRouter (FROZEN), DefaultMessageRouter (M3)
    │   │   ├── groups/       GroupService (FROZEN), DefaultGroupService   (M3)
    │   │   ├── auth/         AuthService (FROZEN), DefaultAuthService     (M4)
    │   │   ├── storage/      MessageStore (FROZEN), InMemoryMessageStore,
    │   │   │                 SqliteMessageStore                           (M4)
    │   │   └── tools/        ChatClient, CliClient, Bench                 (M3)
    │   └── resources/public/ Chat GUI (index.html, app.js) + metrics.html (GUI)
    └── test/java/com/csen503/
        ├── <package>/        Unit tests with package-local fakes          (package owner)
        └── integration/      RubricScenarioTest (@Tag("integration"))     (M4)
```

## Design Document
See [docs/Design_Document.pdf](docs/Design_Document.pdf), condensed from the full sections in `docs/design/*.md`. Rebuild it with `python3 docs/build_pdf.py`.
