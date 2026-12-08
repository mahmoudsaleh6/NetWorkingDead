package com.csen503.codec;

import com.csen503.core.ChatException;
import com.csen503.model.Message;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

/**
 * FROZEN. Compact JSON (never pretty-printed): one Message = one JSON object on ONE line.
 * Gson escapes quotes, backslashes, control characters and real newlines inside strings,
 * so an encoded message never contains a raw newline (required for SSE) and decodes
 * back to exactly the same text (Arabic and all Unicode preserved as UTF-8).
 */
public final class JsonCodec {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private JsonCodec() {}

    public static String encode(Message m) {
        return GSON.toJson(m);
    }

    public static Message decode(String json) throws ChatException {
        try {
            Message m = GSON.fromJson(json, Message.class);
            if (m == null || m.type() == null) throw new ChatException("missing type");
            return m;
        } catch (JsonParseException e) {
            throw new ChatException("bad JSON: " + e.getMessage());
        }
    }
}
