package com.csen503.groups;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.core.ChatException;
import java.util.List;
import org.junit.jupiter.api.Test;

class DefaultGroupServiceTest {
    private final DefaultGroupService groups =
            new DefaultGroupService(new FakeMessageStore(), new FakeAuthService("alice", "bob", "carol", "dave"));

    private void rejected(String id, String... members) {
        assertThrows(ChatException.class, () -> groups.createGroup("alice", "alice-1-1", id, List.of(members), 1));
    }

    @Test
    void creatorIsIncludedAndRetryIsIdempotent() throws Exception {
        var first = groups.createGroup("alice", "alice-1-1", "team", List.of("carol", "bob"), 1);
        assertEquals(List.of("alice", "bob", "carol"), first.members());
        assertEquals(first, groups.createGroup("alice", "alice-1-1", "team", List.of("carol", "bob"), 1));
        assertTrue(groups.isMember("team", "alice"));
        assertFalse(groups.isMember("team", "dave"));
        rejected("team", "bob", "dave"); // same name, other members
    }

    @Test
    void badGroupsAreRejected() {
        rejected("team", "bob");
        rejected("team", "bob", "nobody");
        rejected("no spaces!", "bob", "carol");
    }
}
