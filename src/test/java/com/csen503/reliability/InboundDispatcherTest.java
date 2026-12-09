package com.csen503.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InboundDispatcherTest {
    private FakeMessageStore store;
    private DefaultReliabilityEngine engine;
    private FakeRouter router;
    private FakeGroupService groups;
    private FakeAuthService auth;
    private FakeRegistry registry;
    private FakeMetrics metrics;
    private InboundDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        store = new FakeMessageStore();
        engine = new DefaultReliabilityEngine(store);
        router = new FakeRouter();
        groups = new FakeGroupService();
        auth = new FakeAuthService();
        auth.addUsers("alice", "bob", "carol");
        registry = new FakeRegistry();
        metrics = new FakeMetrics();
        dispatcher = new InboundDispatcher(engine, router, groups, auth, registry, metrics);
    }

    private static Message chatTo(String msgId, String to, String body) {
        return new Message(MessageType.CHAT, msgId, 0L, null, to, null, body,
                System.currentTimeMillis(), null, null, null, 0L, null, null, null);
    }

    private static Message chatGroup(String msgId, String groupId, String body) {
        return new Message(MessageType.CHAT, msgId, 0L, null, null, groupId, body,
                System.currentTimeMillis(), null, null, null, 0L, null, null, null);
    }

    @Test
    void validChatIsAcceptedRoutedOnceAndAcked() {
        Message reply = dispatcher.onMessage("alice", chatTo("alice-1-1", "bob", "hi bob"));

        assertEquals(MessageType.ACK, reply.type());
        assertEquals("alice-1-1", reply.msgId());
        assertEquals(1L, reply.serverSeq());
        assertEquals(1, store.size());
        assertEquals(1, router.routed.size());
        assertEquals("alice", router.routed.get(0).from());
        assertEquals("hi bob", router.routed.get(0).body());
        assertEquals(1, metrics.processingSamples.get());
    }

    @Test
    void duplicateGetsSameAckAndIsNotRoutedAgain() {
        Message msg = chatTo("alice-1-1", "bob", "retry me");
        Message ack1 = dispatcher.onMessage("alice", msg);
        Message ack2 = dispatcher.onMessage("alice", msg);

        assertEquals(MessageType.ACK, ack1.type());
        assertEquals(MessageType.ACK, ack2.type());
        assertEquals(ack1.serverSeq(), ack2.serverSeq());
        assertEquals(1, store.size());
        assertEquals(1, router.routed.size());
    }

    @Test
    void rejectsUnknownRecipientNonMemberAndBadMsgIdPrefix() {
        // Unknown recipient
        Message r1 = dispatcher.onMessage("alice", chatTo("alice-1-1", "ghost", "hello"));
        assertEquals(MessageType.ERROR, r1.type());
        assertEquals("alice-1-1", r1.msgId());

        // Non-member of group
        groups.addGroup("team", List.of("bob", "carol", "dave"));
        Message r2 = dispatcher.onMessage("alice", chatGroup("alice-1-2", "team", "intrude"));
        assertEquals(MessageType.ERROR, r2.type());
        assertEquals("alice-1-2", r2.msgId());

        // Bad msgId prefix (pretending to be bob)
        Message r3 = dispatcher.onMessage("alice", chatTo("bob-1-3", "bob", "spoof"));
        assertEquals(MessageType.ERROR, r3.type());
        assertEquals("bob-1-3", r3.msgId());

        assertEquals(0, store.size());
        assertTrue(router.routed.isEmpty());
    }

    @Test
    void stripsSecretsAndOverwritesClientSuppliedFrom() {
        Message sneaky = new Message(MessageType.CHAT, "alice-1-1", 999L, "bob", "bob", null,
                "exact body  ", System.currentTimeMillis(), "bob", "superSecret", "tok-secret",
                42L, null, null, null);

        Message ack = dispatcher.onMessage("alice", sneaky);
        assertEquals(MessageType.ACK, ack.type());
        assertEquals(1L, ack.serverSeq());

        Message stored = store.findByMsgId("alice-1-1");
        Message routed = router.routed.get(0);
        for (Message m : List.of(stored, routed)) {
            assertEquals("alice", m.from());
            assertEquals(1L, m.serverSeq());
            assertEquals("exact body  ", m.body());
            assertNull(m.password());
            assertNull(m.token());
            assertNull(m.username());
            assertEquals(0L, m.lastSeq());
        }
    }

    @Test
    void groupCreateStoresAndRoutesGroupInfoAndAllowsMemberChat() {
        Message create = new Message(MessageType.GROUP_CREATE, "alice-1-1", 0L, null, null,
                "study", null, System.currentTimeMillis(), null, null, null, 0L,
                List.of("bob", "carol"), null, null);

        Message ack = dispatcher.onMessage("alice", create);
        assertEquals(MessageType.ACK, ack.type());
        assertEquals(1L, ack.serverSeq());
        assertEquals(1, router.routed.size());
        Message routedInfo = router.routed.get(0);
        assertEquals(MessageType.GROUP_INFO, routedInfo.type());
        assertEquals("alice", routedInfo.from());
        assertEquals("study", routedInfo.groupId());
        assertEquals(List.of("alice", "bob", "carol"), routedInfo.members());
        assertEquals(1L, routedInfo.serverSeq());

        // Now bob (a member) can chat in the group
        Message chatAck = dispatcher.onMessage("bob", chatGroup("bob-1-2", "study", "hello group"));
        assertEquals(MessageType.ACK, chatAck.type());
        assertEquals(2L, chatAck.serverSeq());
        assertEquals(2, router.routed.size());
    }

    @Test
    void unsupportedTypeAndUnexpectedErrorsReturnErrorWithoutThrowing() {
        Message unsupported = dispatcher.onMessage("alice", Message.ping());
        assertEquals(MessageType.ERROR, unsupported.type());

        Message nullReply = dispatcher.onMessage("alice", null);
        assertNotNull(nullReply);
        assertEquals(MessageType.ERROR, nullReply.type());

        router.failWith = new RuntimeException("boom");
        Message serverErr = dispatcher.onMessage("alice", chatTo("alice-1-9", "bob", "test"));
        assertNotNull(serverErr);
        assertEquals(MessageType.ERROR, serverErr.type());
        assertEquals("alice-1-9", serverErr.msgId());
        assertEquals("server error", serverErr.error());
    }

    @Test
    void onAuthenticatedRegistersSessionAndSendsSyncBatch() {
        dispatcher.onMessage("alice", chatTo("alice-1-1", "bob", "one"));
        dispatcher.onMessage("alice", chatTo("alice-1-2", "bob", "two"));

        FakeSession bobSession = new FakeSession("sid-1", "bob");
        dispatcher.onAuthenticated(bobSession, 1L);

        assertEquals(1, registry.activeCount());
        assertEquals(List.of(bobSession), registry.sessionsFor("bob"));
        assertEquals(1, bobSession.sent.size());
        assertEquals(MessageType.SYNC_BATCH, bobSession.sent.get(0).type());
        assertEquals(List.of(2L),
                bobSession.sent.get(0).messages().stream().map(Message::serverSeq).toList());
    }
}
