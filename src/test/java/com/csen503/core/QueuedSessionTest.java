package com.csen503.core;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.model.Message;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

class QueuedSessionTest {
    private final FakeRegistry registry = new FakeRegistry();

    private class TestSession extends QueuedSession {
        final List<Long> out = new CopyOnWriteArrayList<>();
        final AtomicInteger transportCloses = new AtomicInteger();
        final long delay;
        final boolean fail;

        TestSession(long delay, boolean fail) {
            super("s1", "alice", "A", registry, new FakeMetrics());
            this.delay = delay;
            this.fail = fail;
            registry.register(this);
            startSender();
        }

        @Override
        protected void transmit(Message m, String json) throws Exception {
            Thread.sleep(delay);
            if (fail) throw new java.io.IOException("broken socket");
            out.add(m.serverSeq());
        }

        @Override
        protected void closeTransport() {
            transportCloses.incrementAndGet();
        }
    }

    private static void await(BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 300 && !ok.getAsBoolean(); i++) Thread.sleep(10);
        assertTrue(ok.getAsBoolean());
    }

    @Test
    void keepsOrderFor1000Messages() throws Exception {
        TestSession s = new TestSession(0, false);
        for (long i = 1; i <= 1000; i++) s.send(Message.ack("x", i));
        await(() -> s.out.size() == 1000);
        for (int i = 0; i < 1000; i++) assertEquals(i + 1, s.out.get(i));
    }

    @Test
    void slowPhoneDoesNotBlockTheCaller() {
        TestSession s = new TestSession(1000, false);
        long t0 = System.nanoTime();
        for (int i = 0; i < 10; i++) s.send(Message.ping());
        assertTrue(System.nanoTime() - t0 < 200_000_000L, "10 sends must not wait for 10 s of transmitting");
    }

    @Test
    void brokenSocketClosesOnlyThisSession() throws Exception {
        TestSession s = new TestSession(0, true);
        s.send(Message.ping());
        await(() -> registry.activeCount() == 0 && s.transportCloses.get() == 1);
    }

    @Test
    void closeIsIdempotent() throws Exception {
        TestSession s = new TestSession(0, false);
        s.close();
        s.close();
        await(() -> s.transportCloses.get() == 1);
        Thread.sleep(50);
        assertEquals(1, s.transportCloses.get());
    }
}
