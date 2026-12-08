// OWNER: Mahmoud
package com.csen503.app;

import com.csen503.auth.AuthService;
import com.csen503.metrics.Metrics;
import io.javalin.Javalin;

/** Protocol-independent HTTP routes: config, users, metrics (contract 8.3). */
public class CoreRoutes {
    private final AuthService auth;
    private final Metrics metrics;
    private final Config cfg;

    public CoreRoutes(AuthService auth, Metrics metrics, Config cfg) {
        this.auth = auth;
        this.metrics = metrics;
        this.cfg = cfg;
    }

    public void register(Javalin app) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }
}
