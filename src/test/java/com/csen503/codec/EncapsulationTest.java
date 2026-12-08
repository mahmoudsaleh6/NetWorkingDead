package com.csen503.codec;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.model.Message;
import com.csen503.model.MessageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * FRAMING: a WebSocket text frame (A) or an SSE event (B) marks where a message starts and ends, so we never
 * split a byte stream on a newline or "|". SERIALIZATION: JSON escaping turns special characters into data and
 * decoding restores them exactly.
 */
class EncapsulationTest {
    private static Message chat(String body) {
        return new Message(MessageType.CHAT, "alice-1-1", 1, "alice", "bob", null, body, 1, null, null, null, 0, null, null, null);
    }

    private static void roundTrip(String body) throws Exception {
        String json = JsonCodec.encode(chat(body));
        assertFalse(json.contains("\n") || json.contains("\r"), "one message = one line");
        assertEquals(body, JsonCodec.decode(json).body());
    }

    @ParameterizedTest
    @ValueSource(strings = {"مرحبا بالعالم", "\"double\" 'single'", "{\"json\":[1,2]}", "a|b||c", "back\\slash\\",
        "typed \\n and \\t", "real\nnew\r\nline\tand tab", "😀", "</script>", "  \n ",
        "مرحبا \"x\" {} | \\ \\n \\t\nline 2\t😀"})
    void arrivesExactlyAsTyped(String body) throws Exception {
        roundTrip(body);
    }

    @Test
    void longBodyAndManyMessages() throws Exception {
        roundTrip("x".repeat(5000));
        for (int i = 0; i < 1000; i++) roundTrip("message " + i);
    }
}
