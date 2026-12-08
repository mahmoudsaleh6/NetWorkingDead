// OWNER: M2
package com.csen503.reliability;

import com.csen503.auth.AuthService;
import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import com.csen503.groups.GroupService;
import com.csen503.metrics.Metrics;
import com.csen503.model.Message;
import com.csen503.routing.MessageRouter;

/** Single entry point for authenticated traffic of both protocols (contract 9). */
public class InboundDispatcher {
    private final ReliabilityEngine engine;
    private final MessageRouter router;
    private final GroupService groups;
    private final AuthService auth;
    private final SessionRegistry registry;
    private final Metrics metrics;

    public InboundDispatcher(ReliabilityEngine engine, MessageRouter router, GroupService groups, AuthService auth, SessionRegistry registry, Metrics metrics) {
        this.engine = engine;
        this.router = router;
        this.groups = groups;
        this.auth = auth;
        this.registry = registry;
        this.metrics = metrics;
    }

    public void onAuthenticated(ClientSession s, long lastSeq) {
        throw new UnsupportedOperationException("TODO M2");
    }

    public Message onMessage(String userId, Message m) {
        throw new UnsupportedOperationException("TODO M2");
    }
}
