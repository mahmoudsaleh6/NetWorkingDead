package com.csen503.metrics;

import com.csen503.core.ClientSession;
import com.csen503.core.SessionRegistry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

class FakeRegistry implements SessionRegistry {
    final List<ClientSession> list = new CopyOnWriteArrayList<>();

    public void register(ClientSession s) { list.add(s); }
    public void unregister(ClientSession s) { list.remove(s); }
    public List<ClientSession> sessionsFor(String u) { return list.stream().filter(s -> s.userId().equals(u)).toList(); }
    public List<ClientSession> all() { return List.copyOf(list); }
    public int activeCount() { return list.size(); }
}
