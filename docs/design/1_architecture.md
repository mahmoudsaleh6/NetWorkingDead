## 1. Architecture

### Network / link layer
- **Network:** one phone runs a Wi-Fi hotspot. The laptop running the server and every client phone join it, so all devices share one local network and no internet is needed.
- **Finding the server:** on start-up, `Main` lists every up, non-loopback, site-local IPv4 address of the laptop and prints `Join: http://<ip>:8080/`. A phone joins by typing that URL in its browser, with nothing to install or configure.
- **Port:** 8080 by default (`--port` changes it). The Windows firewall must allow Java on private networks.
- **Client isolation warning:** some hotspots block device-to-device traffic. If phones cannot open the join URL, turn off "client/AP isolation" or use another phone as the hotspot.

### Transport layer
- **TCP for everything:** both protocols run over TCP on one port, served by Javalin (Jetty). TCP gives ordered, reliable byte delivery on a single connection. Our own `msgId`/ACK/`serverSeq` layer covers what TCP cannot: a connection that drops and comes back.
- **Protocol A:** an HTTP/1.1 `GET /ws` request is upgraded to a WebSocket, a persistent full-duplex connection that carries JSON text frames both ways.
- **Protocol B:** the client sends with short HTTP/1.1 `POST /api/b/send` requests and receives with one long-lived Server-Sent Events stream (`GET /api/b/stream`, `text/event-stream`).
- **Per-session sender threads:** every connection is a `QueuedSession` with its own outbound queue and its own virtual thread that writes to the socket. One slow or dead phone fills only its own queue, and the other users never wait for it.
- **Heartbeat:** the server pings every session every 3 s and checks every 1 s. A session with no traffic for 8 s is closed and unregistered, so "online" status and `/metrics` stay correct after a phone loses Wi-Fi.

### Components (text diagram)
```
 phone browser / CliClient / Bench
   |  Protocol A: /ws (WebSocket)        |  Protocol B: /api/b/* (REST + SSE)
   v                                     v
 WebSocketAdapter -> WebSocketSession    RestSseAdapter -> SseSession
              \     (both are QueuedSession: queue + sender thread)
               v                         v
              InboundDispatcher (one core for both protocols)
     |-> MessageValidator          |-> AuthService (BCrypt, tokens)
     |-> ReliabilityEngine (dedup msgId, serverSeq, persist before ACK)
     |      `-> MessageStore (SQLite or in-memory)
     `-> Router + GroupService -> SessionRegistry -> recipients' sessions
 HeartbeatMonitor -> SessionRegistry      Metrics -> /metrics, /metrics/stream
 CoreRoutes: /api/config, /api/users, /metrics, static GUI files
```

### How we verified
- **Abrupt disconnect (loopback, one laptop):** started `chat-server.jar --port 18090 --store memory`, connected 4 `CliClient`s on Protocol A (`alice`, `bob`, `carol`, `dave`), and `/metrics` showed `activeConnections: 4`. Killed `dave`'s process with `taskkill /F`; `/metrics` showed `3` within 2 s and stayed at 3, while the other three clients stayed connected.
- **Why so fast:** killing a process makes the OS close its TCP connection, so the server sees the close at once. The 8 s heartbeat timeout is for the case where no close ever arrives (a phone walks out of Wi-Fi range); we check that one on the hotspot by turning a phone's Wi-Fi off.
