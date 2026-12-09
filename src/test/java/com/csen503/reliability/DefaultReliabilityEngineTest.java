package com.csen503.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class DefaultReliabilityEngineTest {

    private static Message chat(String msgId, String from, String to, String body) {
        return new Message(MessageType.CHAT, msgId, 0L, from, to, null, body,
                System.currentTimeMillis(), null, null, null, 0L, null, null, null);
    }

    @Test
    void sequencesAreGapFreeAndPersistedBeforeReturn() {
        FakeMessageStore store = new FakeMessageStore();
        DefaultReliabilityEngine engine = new DefaultReliabilityEngine(store);

        int count = 20;
        for (int i = 1; i <= count; i++) {
            String msgId = "alice-1-" + i;
            Accepted acc = engine.accept(chat(msgId, "alice", "bob", "msg " + i));
            assertFalse(acc.duplicate());
            assertEquals(i, acc.stored().serverSeq());
            // Persist-before-ACK: the message is already durable in the store when accept() returns.
            Message fromStore = store.findByMsgId(msgId);
            assertNotNull(fromStore);
            assertEquals(i, fromStore.serverSeq());
        }
        assertEquals(count, store.size());
        assertEquals(count, store.maxSeq());
    }

    @Test
    void duplicateMsgIdReturnsSameSeqAndStoresOnlyOnce() {
        FakeMessageStore store = new FakeMessageStore();
        DefaultReliabilityEngine engine = new DefaultReliabilityEngine(store);

        Message original = chat("alice-100-1", "alice", "bob", "hello");
        Accepted first = engine.accept(original);
        Accepted retry = engine.accept(original);

        assertFalse(first.duplicate());
        assertTrue(retry.duplicate());
        assertEquals(1L, first.stored().serverSeq());
        assertEquals(first.stored().serverSeq(), retry.stored().serverSeq());
        assertEquals(1, store.size());

        // Next distinct message continues cleanly at seq 2 (no gap created by the retry).
        Accepted next = engine.accept(chat("alice-100-2", "alice", "bob", "second"));
        assertFalse(next.duplicate());
        assertEquals(2L, next.stored().serverSeq());
        assertEquals(2, store.size());
    }

    @Test
    void concurrentAcceptProduces5000UniqueGapFreeSequences() throws Exception {
        FakeMessageStore store = new FakeMessageStore();
        DefaultReliabilityEngine engine = new DefaultReliabilityEngine(store);

        int threads = 50;
        int perThread = 100;
        int total = threads * perThread;

        Set<Long> seqs = ConcurrentHashMap.newKeySet();
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                    for (int i = 0; i < perThread; i++) {
                        Accepted acc = engine.accept(chat("u" + tid + "-1-" + i, "u" + tid, "bob", "m" + i));
                        assertFalse(acc.duplicate());
                        assertTrue(seqs.add(acc.stored().serverSeq()), "duplicate serverSeq: " + acc.stored().serverSeq());
                    }
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertEquals(total, seqs.size());
        assertEquals(total, store.size());
        assertEquals(total, store.maxSeq());
        for (long expected = 1; expected <= total; expected++) {
            assertTrue(seqs.contains(expected), "missing sequence number " + expected);
        }
    }

    @Test
    void restartContinuesFromMaxSeqAndStillDeduplicatesOldMsgIds() {
        FakeMessageStore store = new FakeMessageStore();
        DefaultReliabilityEngine beforeRestart = new DefaultReliabilityEngine(store);

        Accepted m1 = beforeRestart.accept(chat("alice-1-1", "alice", "bob", "one"));
        Accepted m2 = beforeRestart.accept(chat("alice-1-2", "alice", "bob", "two"));
        assertEquals(1L, m1.stored().serverSeq());
        assertEquals(2L, m2.stored().serverSeq());

        // Simulate server restart: new engine instance over the same persisted store.
        DefaultReliabilityEngine afterRestart = new DefaultReliabilityEngine(store);

        Accepted retryOld = afterRestart.accept(chat("alice-1-1", "alice", "bob", "one"));
        assertTrue(retryOld.duplicate());
        assertEquals(1L, retryOld.stored().serverSeq());

        Accepted m3 = afterRestart.accept(chat("alice-1-3", "alice", "bob", "three"));
        assertFalse(m3.duplicate());
        assertEquals(3L, m3.stored().serverSeq());
        assertEquals(3, store.size());
    }
}
