package com.csen503.connection;

import com.csen503.core.ClientSession;
import com.csen503.model.Message;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Remembers what was sent to it. */
class FakeSession implements ClientSession {
    final String user;
    final List<Message> sent = new CopyOnWriteArrayList<>();
    volatile long lastSeen = System.currentTimeMillis();
    volatile boolean closed;

    FakeSession(String user) {
        this.user = user;
    }

    public String id() { return user + "-" + System.identityHashCode(this); }
    public String userId() { return user; }
    public String protocol() { return "A"; }
    public void send(Message m) { sent.add(m); }
    public void close() { closed = true; }
    public void touch() { lastSeen = System.currentTimeMillis(); }
    public long lastSeenMs() { return lastSeen; }
}
