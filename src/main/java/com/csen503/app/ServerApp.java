// OWNER: Mahmoud
package com.csen503.app;

import com.csen503.auth.AuthService;
import com.csen503.auth.DefaultAuthService;
import com.csen503.connection.DefaultSessionRegistry;
import com.csen503.connection.HeartbeatMonitor;
import com.csen503.groups.DefaultGroupService;
import com.csen503.metrics.DefaultMetrics;
import com.csen503.protocol.a.WebSocketAdapter;
import com.csen503.protocol.b.RestSseAdapter;
import com.csen503.reliability.DefaultReliabilityEngine;
import com.csen503.reliability.InboundDispatcher;
import com.csen503.routing.DefaultMessageRouter;
import com.csen503.storage.InMemoryMessageStore;
import com.csen503.storage.MessageStore;
import com.csen503.storage.SqliteMessageStore;
import io.javalin.Javalin;

/** Creates every component and wires them together (contract 7.1). */
public class ServerApp {
    private final Config cfg;
    private MessageStore store;
    private HeartbeatMonitor heartbeat;
    private Javalin app;

    public ServerApp(Config cfg) {
        this.cfg = cfg;
    }

    /** Order matters (contract 7.1): each component only needs those built before it. */
    public void start() {
        store = "memory".equals(cfg.store()) ? new InMemoryMessageStore() : new SqliteMessageStore(cfg.dbPath());
        var auth = new DefaultAuthService(store);
        var registry = new DefaultSessionRegistry();
        var metrics = new DefaultMetrics(registry);
        var groups = new DefaultGroupService(store, auth);
        var router = new DefaultMessageRouter(registry, groups);
        var engine = new DefaultReliabilityEngine(store);
        var dispatcher = new InboundDispatcher(engine, router, groups, auth, registry, metrics);
        heartbeat = new HeartbeatMonitor(registry);
        app = Javalin.create(c -> c.staticFiles.add("/public", io.javalin.http.staticfiles.Location.CLASSPATH));
        new CoreRoutes(auth, metrics, cfg).register(app);
        if (cfg.protocols().contains("A")) new WebSocketAdapter(auth, dispatcher, registry, metrics).register(app);
        if (cfg.protocols().contains("B")) new RestSseAdapter(auth, dispatcher, registry, metrics).register(app);
        app.start("0.0.0.0", cfg.port()); // all interfaces so phones on the LAN can join
        heartbeat.start();
    }

    /** Reverse order: stop pinging, stop accepting traffic, then close the store last. */
    public void stop() {
        heartbeat.stop();
        app.stop();
        store.close();
    }

    /** Real bound port (differs from cfg.port() when that is 0, as in tests). */
    public int port() {
        return app.port();
    }
}
