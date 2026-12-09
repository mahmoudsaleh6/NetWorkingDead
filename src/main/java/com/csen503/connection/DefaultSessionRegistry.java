// OWNER: Mahmoud
package com.csen503.connection;

import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Thread-safe list of who is connected right now. One user can have several sessions (phone + laptop). */
public class DefaultSessionRegistry implements SessionRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(DefaultSessionRegistry.class);
    private final Map<String, Set<ClientSession>> byUser = new ConcurrentHashMap<>();

    public DefaultSessionRegistry() {
    }

    /** compute() is atomic per user, so a concurrent unregister cannot drop the set we are adding to. */
    @Override
    public void register(ClientSession s) {
        byUser.compute(s.userId(), (user, set) -> {
            if (set == null) set = ConcurrentHashMap.newKeySet();
            set.add(s);
            return set;
        });
        LOG.info("CONNECT user={} proto={} sid={} active={}", s.userId(), s.protocol(), s.id(), activeCount());
    }

    @Override
    public void unregister(ClientSession s) {
        boolean[] removed = {false};
        byUser.computeIfPresent(s.userId(), (user, set) -> {
            removed[0] = set.remove(s);
            return set.isEmpty() ? null : set; // null removes the empty entry
        });
        if (removed[0]) {
            LOG.info("DISCONNECT user={} proto={} sid={} active={}", s.userId(), s.protocol(), s.id(), activeCount());
        }
    }

    @Override
    public List<ClientSession> sessionsFor(String userId) {
        Set<ClientSession> set = byUser.get(userId);
        return set == null ? List.of() : new ArrayList<>(set);
    }

    @Override
    public List<ClientSession> all() {
        List<ClientSession> out = new ArrayList<>();
        byUser.values().forEach(out::addAll);
        return out;
    }

    /** Computed from the sets, so it can never drift away from reality. */
    @Override
    public int activeCount() {
        return byUser.values().stream().mapToInt(Set::size).sum();
    }
}
