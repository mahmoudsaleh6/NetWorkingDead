// OWNER: M3
package com.csen503.routing;

import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import com.csen503.groups.GroupService;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Delivers a stored message to exactly the sessions allowed to see it.
 * PRIVACY: there is no broadcast anywhere. We build the set of allowed users and send only to their sessions.
 */
public class DefaultMessageRouter implements MessageRouter {
    private static final Logger LOG = LoggerFactory.getLogger(DefaultMessageRouter.class);
    private final SessionRegistry registry;
    private final GroupService groups;

    public DefaultMessageRouter(SessionRegistry registry, GroupService groups) {
        this.registry = registry;
        this.groups = groups;
    }

    @Override
    public void route(Message stored) {
        // A Set of users, and a session belongs to one user, so every session gets the message at most once.
        for (String user : new TreeSet<>(targets(stored))) {
            for (ClientSession s : registry.sessionsFor(user)) s.send(stored); // only enqueues
        }
    }

    private Collection<String> targets(Message m) {
        boolean chat = MessageType.CHAT.equals(m.type());
        if (chat && m.to() != null) {
            Set<String> pair = new TreeSet<>(List.of(m.to()));
            pair.add(m.from()); // the sender's other devices show the sent message too
            return pair;
        }
        if (m.groupId() != null && (chat || MessageType.GROUP_INFO.equals(m.type()))) {
            return groups.members(m.groupId());
        }
        LOG.warn("not routable: {}", m.type());
        return List.of();
    }
}
