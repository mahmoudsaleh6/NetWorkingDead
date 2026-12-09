package com.csen503.reliability;

import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Fake SessionRegistry for M2 unit tests. */
class FakeRegistry implements SessionRegistry {
    final List<ClientSession> sessions = new CopyOnWriteArrayList<>();

    @Override
    public void register(ClientSession s) {
        if (!sessions.contains(s)) sessions.add(s);
    }

    @Override
    public void unregister(ClientSession s) {
        sessions.remove(s);
    }

    @Override
    public List<ClientSession> sessionsFor(String userId) {
        return sessions.stream().filter(s -> userId.equals(s.userId())).toList();
    }

    @Override
    public List<ClientSession> all() {
        return List.copyOf(sessions);
    }

    @Override
    public int activeCount() {
        return sessions.size();
    }
}
