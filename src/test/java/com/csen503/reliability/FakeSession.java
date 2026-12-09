package com.csen503.reliability;

import com.csen503.core.ClientSession;
import com.csen503.model.Message;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Minimal fake ClientSession for M2 unit tests that records every sent frame in order. */
class FakeSession implements ClientSession {
    private final String id;
    private final String userId;
    private final String protocol;
    final List<Message> sent = new CopyOnWriteArrayList<>();
    private volatile long lastSeen = System.currentTimeMillis();
    volatile boolean closed;

    FakeSession(String id, String userId, String protocol) {
        this.id = id;
        this.userId = userId;
        this.protocol = protocol;
    }

    FakeSession(String id, String userId) {
        this(id, userId, "B");
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String userId() {
        return userId;
    }

    @Override
    public String protocol() {
        return protocol;
    }

    @Override
    public void send(Message m) {
        sent.add(m);
    }

    @Override
    public void close() {
        closed = true;
    }

    @Override
    public void touch() {
        lastSeen = System.currentTimeMillis();
    }

    @Override
    public long lastSeenMs() {
        return lastSeen;
    }
}
