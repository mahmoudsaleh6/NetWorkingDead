package com.csen503.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatClientTest {
    private static Message chat(long seq) {
        return new Message(MessageType.CHAT, "bob-1-" + seq, seq, "bob", "alice", null, "m" + seq, 1,
                null, null, null, 0, null, null, null);
    }

    @Test
    void dedupLastSeqAndOutbox() {
        try (ChatClient c = new ChatClient("http://127.0.0.1:1", "A")) {
            c.handleIncoming(Message.loginOk("alice", "t"));
            c.handleIncoming(chat(5));
            c.handleIncoming(Message.syncBatch(List.of(chat(4), chat(5), chat(6))));
            assertEquals(List.of(4L, 5L, 6L), c.received().stream().map(Message::serverSeq).toList());
            assertEquals(6, c.lastSeq());

            String id = c.sendTo("bob", "hi");
            assertTrue(id.startsWith("alice-"));
            assertEquals(1, c.pendingCount());
            c.handleIncoming(Message.ack(id, 9));
            assertEquals(0, c.pendingCount());
            assertEquals(6, c.lastSeq(), "an ACK must not move lastSeq");
        }
    }
}
