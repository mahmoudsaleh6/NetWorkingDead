## 4. Performance Evaluation

### Latency: Protocol A vs B
- **Setup:** Windows 11 laptop, JDK 21.0.11, `target/chat-server.jar` (`--protocols A,B --store memory` to isolate pure protocol overhead without SQLite `fsync` jitter; with `--store sqlite`, WAL `synchronous=FULL` adds ~15–20 ms to both protocols equally), `com.csen503.tools.Bench` over Wi-Fi LAN (`192.168.1.202:18080`, same-JVM sender/receiver clock, 20-message JIT warm-up discarded).
- **Samples:** `--pairs 1 --messages 50 --interval-ms 50`, **3 runs per configuration = 150 samples each** (600 messages total; `0` lost, `0` duplicates). Raw data: `benchmarks/results/protocol_*.csv`; chart: `benchmarks/charts/protocol_latency.png`.

| Protocol | Payload | Runs × Msgs (Samples) | Mean (ms) | Median (ms) | p95 (ms) | Lost / Dup |
|---|---:|---:|---:|---:|---:|---:|
| **Protocol A (WebSocket)** | 100 B | 3 × 50 (150) | **1.55** | **2.0** | **4** | 0 / 0 |
| **Protocol B (REST + SSE)** | 100 B | 3 × 50 (150) | **2.95** | **3.0** | **5** | 0 / 0 |
| **Protocol A (WebSocket)** | 1000 B | 3 × 50 (150) | **1.59** | **1.0** | **4** | 0 / 0 |
| **Protocol B (REST + SSE)** | 1000 B | 3 × 50 (150) | **2.45** | **2.0** | **5** | 0 / 0 |

- **Cause:** Protocol A sends each message over an already-open full-duplex WebSocket with an 8-byte binary frame header, keeping mean latency at ~1.6 ms for both 100 B and 1000 B payloads. Protocol B incurs a full HTTP `POST /api/b/send` request/response cycle (~200 B request headers + ~140 B response headers + per-request `token`/`sid` auth lookup and SSE framing), adding ~0.9–1.4 ms per message (1.5×–1.9× higher mean latency).

![Protocol A vs B Latency](../../benchmarks/charts/protocol_latency.png)

### Feature comparison: persistent (SQLite) vs in-memory
- **Setup:** same laptop, JDK 21, `target/chat-server.jar --protocols A,B`, once with `--store memory` and once with `--store sqlite` (WAL, `synchronous=FULL`). `com.csen503.tools.Bench` on Protocol A over `127.0.0.1`, so only the storage changes. One warm-up run discarded per server start.
- **Samples:** `--pairs 4 --messages 30 --size 200 --interval-ms 50` (8 clients), **3 runs per store = 360 samples each**; `0` lost, `0` duplicates. Raw data: `benchmarks/results/persistence_*.csv`; chart: `benchmarks/charts/persistence.png`.

| Store | Runs × Msgs (Samples) | Mean (ms) | Median (ms) | p95 (ms) | Lost / Dup |
|---|---:|---:|---:|---:|---:|
| **In-memory** | 3 × 120 (360) | **1.81** | **2.0** | **3** | 0 / 0 |
| **SQLite (`synchronous=FULL`)** | 3 × 120 (360) | **4.80** | **5.0** | **8** | 0 / 0 |

- **Cause:** with SQLite the server writes each message to disk and waits until it is really stored (`fsync`) *before* sending the ACK and routing it (persist before ACK). That costs about **3 ms per message (2.7× the in-memory mean)**. In return, an ACKed message survives a server restart; in-memory loses everything. A few ms is far below what a person notices, so we keep SQLite as the default.

![Persistent vs in-memory latency](../../benchmarks/charts/persistence.png)

### Scalability
- **Setup:** Windows 11 laptop, JDK 21, `target/chat-server.jar --protocols A,B` with the default store (SQLite, `synchronous=FULL`). `com.csen503.tools.Bench` on Protocol A over **loopback** (`127.0.0.1`, server and all clients on the same laptop, so no radio distance). 100-byte messages, `--messages 30 --interval-ms 50`; `--pairs` 1, 2, 4 and 8 = 2, 4, 8 and 16 clients. One warm-up run discarded.
- **Samples:** **3 runs per client count**, 30 messages per sender: 90 / 180 / 360 / 720 samples; `0` lost, `0` duplicates in every run. Raw data: `benchmarks/results/scalability_*.csv`; chart: `benchmarks/charts/scalability.png`.

| Clients | Runs × Msgs (Samples) | Mean (ms) | Median (ms) | p95 (ms) | Lost / Dup |
|---:|---:|---:|---:|---:|---:|
| **2** (1 pair) | 3 × 30 (90) | **5.48** | **5.0** | **11** | 0 / 0 |
| **4** (2 pairs) | 3 × 60 (180) | **6.22** | **5.0** | **14** | 0 / 0 |
| **8** (4 pairs) | 3 × 120 (360) | **5.90** | **5.0** | **13** | 0 / 0 |
| **16** (8 pairs) | 3 × 240 (720) | **8.97** | **8.0** | **18** | 0 / 0 |

- **Trend:** latency stays flat (about 5–6 ms) from 2 to 8 clients, because every session has its own queue and virtual sender thread, so clients do not wait for each other on the way out. At 16 clients it rises by about 3 ms: all 8 senders fire at the same moment, and SQLite takes one write (`fsync`) at a time before each ACK, so the last messages in each burst queue behind the others.

![Scalability](../../benchmarks/charts/scalability.png)
