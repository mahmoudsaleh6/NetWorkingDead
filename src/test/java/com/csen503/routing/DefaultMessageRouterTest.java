package com.csen503.routing;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.model.Message;
import com.csen503.model.MessageType;
import org.junit.jupiter.api.Test;

class DefaultMessageRouterTest {
    private final FakeRegistry registry = new FakeRegistry();
    private final DefaultMessageRouter router = new DefaultMessageRouter(registry, new FakeGroupService());
    private final FakeSession alice = add("alice");
    private final FakeSession bob = add("bob");
    private final FakeSession carol = add("carol");
    private final FakeSession dave = add("dave");

    private FakeSession add(String user) {
        FakeSession s = new FakeSession(user);
        registry.register(s);
        return s;
    }

    private void route(String from, String to, String group) {
        router.route(new Message(MessageType.CHAT, "x", 1, from, to, group, "hi", 1, null, null, null, 0, null, null, null));
    }

    private void assertCounts(int a, int b, int c, int d) {
        assertArrayEquals(new int[] {a, b, c, d},
                new int[] {alice.sent.size(), bob.sent.size(), carol.sent.size(), dave.sent.size()});
    }

    @Test
    void privateMessageReachesOnlySenderAndRecipient() {
        route("alice", "bob", null);
        assertCounts(1, 1, 0, 0);
        route("carol", "dave", null);
        assertCounts(1, 1, 1, 1);
    }

    @Test
    void allDevicesOfAUserGetIt() {
        FakeSession laptop = add("bob");
        route("alice", "bob", null);
        assertEquals(1, bob.sent.size());
        assertEquals(1, laptop.sent.size());
    }

    @Test
    void groupMessageReachesMembersOnly() {
        route("alice", null, "team");
        assertCounts(1, 1, 1, 0);
    }

    @Test
    void messageToMyselfArrivesOnce() {
        route("alice", "alice", null);
        assertCounts(1, 0, 0, 0);
    }
}
