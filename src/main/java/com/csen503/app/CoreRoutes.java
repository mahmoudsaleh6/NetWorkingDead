// OWNER: Mahmoud
package com.csen503.app;

import com.csen503.auth.AuthService;
import com.csen503.metrics.Metrics;
import com.google.gson.Gson;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.sse.SseClient;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Protocol-independent HTTP routes: config, users, metrics (contract 8.3). */
public class CoreRoutes {
    private static final String JSON = "application/json; charset=utf-8";
    // Gson, not ctx.json(): Jackson is not a dependency.
    private static final Gson GSON = new Gson();

    private final AuthService auth;
    private final Metrics metrics;
    private final Config cfg;

    public CoreRoutes(AuthService auth, Metrics metrics, Config cfg) {
        this.auth = auth;
        this.metrics = metrics;
        this.cfg = cfg;
    }

    public void register(Javalin app) {
        app.get("/api/config", ctx -> {
            // LinkedHashMap keeps the key order the contract shows (Map.of is unordered).
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("protocols", List.copyOf(cfg.protocols()));
            // Config keeps A before B, so the first enabled protocol is also the preferred one.
            body.put("defaultProtocol", cfg.protocols().iterator().next());
            json(ctx, body);
        });
        app.get("/api/users", ctx -> json(ctx, auth.allUsers()));
        app.get("/metrics", ctx -> json(ctx, metrics.snapshot()));

        // Thread-safe because SSE connect/close and the scheduler run on different threads.
        ConcurrentLinkedQueue<SseClient> clients = new ConcurrentLinkedQueue<>();
        app.sse("/metrics/stream", client -> {
            client.keepAlive(); // keep the connection open after the handler returns
            clients.add(client);
            client.onClose(() -> clients.remove(client));
        });

        // Daemon thread: it must never keep the JVM alive. CoreRoutes has no stop(),
        // so we hook Javalin's server-stopping event to shut it down.
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "metrics-sse");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleAtFixedRate(() -> {
            String data = GSON.toJson(metrics.snapshot());
            for (SseClient c : clients) {
                try {
                    c.sendEvent("metrics", data);
                } catch (Exception e) { // one broken client must not stop the others
                    clients.remove(c);
                }
            }
        }, 1, 1, TimeUnit.SECONDS);
        app.events(e -> e.serverStopping(scheduler::shutdownNow));
    }

    private static void json(Context ctx, Object body) {
        ctx.contentType(JSON).result(GSON.toJson(body));
    }
}
