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

    private static Message groupChat(String msgId, String from, String groupId, String body) {
        return new Message(MessageType.CHAT, msgId, 0L, from, null, groupId, body,
                System.currentTimeMillis(), null, null, null, 0L, null, null, null);
    }

    @Test
    void syncOnConnectReturnsAllForAfterSeqZeroAndOnlyNewerAfterSeq5() {
        FakeMessageStore store = new FakeMessageStore();
        store.saveGroup("g1", "alice", List.of("alice", "bob"));
        store.saveGroup("g2", "carol", List.of("carol", "dave"));
        DefaultReliabilityEngine engine = new DefaultReliabilityEngine(store);

        // 1..3: alice <-> bob 1-on-1
        engine.accept(chat("alice-1-1", "alice", "bob", "m1"));
        engine.accept(chat("bob-1-2", "bob", "alice", "m2"));
        engine.accept(chat("alice-1-3", "alice", "bob", "m3"));
        // 4..5: carol <-> dave 1-on-1 (must NEVER be visible to bob)
        engine.accept(chat("carol-1-4", "carol", "dave", "secret4"));
        engine.accept(chat("dave-1-5", "dave", "carol", "secret5"));
        // 6: group g1 (bob IS a member)
        engine.accept(groupChat("alice-1-6", "alice", "g1", "g1-msg"));
        // 7: group g2 (bob is NOT a member)
        engine.accept(groupChat("carol-1-7", "carol", "g2", "g2-secret"));
        // 8: alice -> bob
        engine.accept(chat("alice-1-8", "alice", "bob", "m8"));

        // afterSeq = 0 (new device): bob sees seq 1, 2, 3, 6, 8 in ascending order.
        FakeSession bobFresh = new FakeSession("s-fresh", "bob");
        engine.syncOnConnect(bobFresh, 0L);
        assertEquals(1, bobFresh.sent.size());
        Message batchAll = bobFresh.sent.get(0);
        assertEquals(MessageType.SYNC_BATCH, batchAll.type());
        assertEquals(List.of(1L, 2L, 3L, 6L, 8L),
                batchAll.messages().stream().map(Message::serverSeq).toList());

        // afterSeq = 5 (reconnecting phone): bob sees only seq > 5 -> 6 and 8.
        FakeSession bobResume = new FakeSession("s-resume", "bob");
        engine.syncOnConnect(bobResume, 5L);
        assertEquals(1, bobResume.sent.size());
        Message batchAfter5 = bobResume.sent.get(0);
        assertEquals(MessageType.SYNC_BATCH, batchAfter5.type());
        assertEquals(List.of(6L, 8L),
                batchAfter5.messages().stream().map(Message::serverSeq).toList());

        // Negative afterSeq is clamped to 0.
        FakeSession bobNeg = new FakeSession("s-neg", "bob");
        engine.syncOnConnect(bobNeg, -10L);
        assertEquals(List.of(1L, 2L, 3L, 6L, 8L),
                bobNeg.sent.get(0).messages().stream().map(Message::serverSeq).toList());
    }

    @Test
    void syncOnConnectAlwaysSendsSyncBatchEvenWhenEmpty() {
        FakeMessageStore store = new FakeMessageStore();
        DefaultReliabilityEngine engine = new DefaultReliabilityEngine(store);
        engine.accept(chat("carol-1-1", "carol", "dave", "private"));

        // Alice has no messages at all, yet MUST receive an empty SYNC_BATCH so the client finishes syncing.
        FakeSession alice = new FakeSession("s-alice", "alice");
        engine.syncOnConnect(alice, 0L);
        assertEquals(1, alice.sent.size());
        assertEquals(MessageType.SYNC_BATCH, alice.sent.get(0).type());
        assertTrue(alice.sent.get(0).messages().isEmpty());

        // Carol already has up to seq 1, so afterSeq=1 also sends an empty SYNC_BATCH.
        FakeSession carol = new FakeSession("s-carol", "carol");
        engine.syncOnConnect(carol, 1L);
        assertEquals(1, carol.sent.size());
        assertEquals(MessageType.SYNC_BATCH, carol.sent.get(0).type());
        assertTrue(carol.sent.get(0).messages().isEmpty());
    }
}
