// OWNER: M2
package com.csen503.protocol.b;

import com.csen503.auth.AuthService;
import com.csen503.core.ProtocolAdapter;
import com.csen503.core.SessionRegistry;
import com.csen503.metrics.Metrics;
import com.csen503.reliability.InboundDispatcher;
import io.javalin.Javalin;

/** Protocol B: REST for sending, SSE for receiving, under /api/b. */
public class RestSseAdapter implements ProtocolAdapter {
    private final AuthService auth;
    private final InboundDispatcher dispatcher;
    private final SessionRegistry registry;
    private final Metrics metrics;

    public RestSseAdapter(AuthService auth, InboundDispatcher dispatcher, SessionRegistry registry, Metrics metrics) {
        this.auth = auth;
        this.dispatcher = dispatcher;
        this.registry = registry;
        this.metrics = metrics;
    }

    @Override
    public String name() {
        throw new UnsupportedOperationException("TODO M2");
    }

    @Override
    public void register(Javalin app) {
        throw new UnsupportedOperationException("TODO M2");
    }
}
