// OWNER: M3
package com.csen503.routing;

import com.csen503.core.SessionRegistry;
import com.csen503.groups.GroupService;
import com.csen503.model.Message;

/** Delivers a stored message to exactly the sessions allowed to see it. */
public class DefaultMessageRouter implements MessageRouter {
    private final SessionRegistry registry;
    private final GroupService groups;

    public DefaultMessageRouter(SessionRegistry registry, GroupService groups) {
        this.registry = registry;
        this.groups = groups;
    }

    @Override
    public void route(Message stored) {
        throw new UnsupportedOperationException("TODO M3");
    }
}
