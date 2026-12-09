package com.csen503.protocol.b;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.util.List;
import org.junit.jupiter.api.Test;

class SseSessionTest {

    private static Message chat(long seq, String body) {
        return new Message(MessageType.CHAT, "alice-1-" + seq, seq, "alice", "bob", null,
                body, System.currentTimeMillis(), null, null, null, 0L, null, null, null);
    }

    @Test
    void eventIdForChatAndGroupInfoUsesServerSeq() {
        assertEquals("42", SseSession.eventIdFor(chat(42L, "hello\nworld")));
        Message groupInfo = Message.groupInfo("alice-1-7", "alice", "g1", List.of("alice", "bob", "carol"), 1000L)
                .withSeq(7L);
        assertEquals("7", SseSession.eventIdFor(groupInfo));
    }

    @Test
    void eventIdForNonEmptySyncBatchUsesMaxServerSeq() {
        Message batch = Message.syncBatch(List.of(chat(3L, "a"), chat(15L, "b"), chat(9L, "c")));
        assertEquals("15", SseSession.eventIdFor(batch));
    }

    @Test
    void eventIdForEmptySyncBatchAndControlFramesIsNull() {
        assertNull(SseSession.eventIdFor(Message.syncBatch(List.of())));
        assertNull(SseSession.eventIdFor(Message.ping()));
        assertNull(SseSession.eventIdFor(Message.pong()));
        assertNull(SseSession.eventIdFor(Message.ack("alice-1-1", 1L)));
        assertNull(SseSession.eventIdFor(Message.error("alice-1-1", "bad")));
        assertNull(SseSession.eventIdFor(Message.loginOk("alice", "tok")));
        assertNull(SseSession.eventIdFor(null));
    }
}
