package com.csen503.model;

import java.util.List;

/**
 * FROZEN. ONE record is used for every frame of BOTH protocols.
 * Unused fields are null (objects) or 0 (numbers); Gson omits nulls on the wire.
 */
public record Message(
        String type,            // one of MessageType
        String msgId,           // client-generated, MUST start with "<username>-", reused unchanged on every retry
        long serverSeq,         // 0 until stored; global, strictly increasing, assigned by the server
        String from,            // ALWAYS set by the server from the authenticated user (client value ignored)
        String to,              // 1-on-1 recipient username (null for group messages)
        String groupId,         // group id (null for 1-on-1)
        String body,            // chat text, delivered exactly as typed (never trimmed/escaped/changed)
        long timestampMs,       // sender's clock when "send" was pressed
        String username,        // REGISTER / LOGIN / LOGIN_OK
        String password,        // REGISTER / LOGIN only — never stored, logged or forwarded
        String token,           // LOGIN (reconnect), LOGIN_OK, every Protocol B request
        long lastSeq,           // LOGIN: highest serverSeq the client already has (0 = new device)
        List<String> members,   // GROUP_CREATE / GROUP_INFO
        List<Message> messages, // SYNC_BATCH
        String error            // ERROR
) {
    public static Message ack(String msgId, long serverSeq) {
        return new Message(MessageType.ACK, msgId, serverSeq, null, null, null, null, 0L,
                null, null, null, 0L, null, null, null);
    }
    public static Message error(String msgId, String error) {
        return new Message(MessageType.ERROR, msgId, 0L, null, null, null, null, 0L,
                null, null, null, 0L, null, null, error);
    }
    public static Message ping() {
        return new Message(MessageType.PING, null, 0L, null, null, null, null, System.currentTimeMillis(),
                null, null, null, 0L, null, null, null);
    }
    public static Message pong() {
        return new Message(MessageType.PONG, null, 0L, null, null, null, null, System.currentTimeMillis(),
                null, null, null, 0L, null, null, null);
    }
    public static Message loginOk(String username, String token) {
        return new Message(MessageType.LOGIN_OK, null, 0L, null, null, null, null, 0L,
                username, null, token, 0L, null, null, null);
    }
    public static Message syncBatch(List<Message> messages) {
        return new Message(MessageType.SYNC_BATCH, null, 0L, null, null, null, null, 0L,
                null, null, null, 0L, null, messages, null);
    }
    public static Message groupInfo(String msgId, String creator, String groupId, List<String> members, long timestampMs) {
        return new Message(MessageType.GROUP_INFO, msgId, 0L, creator, null, groupId, null, timestampMs,
                null, null, null, 0L, members, null, null);
    }
    public Message withFrom(String newFrom) {
        return new Message(type, msgId, serverSeq, newFrom, to, groupId, body, timestampMs,
                username, password, token, lastSeq, members, messages, error);
    }
    public Message withSeq(long newSeq) {
        return new Message(type, msgId, newSeq, from, to, groupId, body, timestampMs,
                username, password, token, lastSeq, members, messages, error);
    }
    /** Removes password, token, username and lastSeq — call before storing or forwarding anything. */
    public Message withoutSecrets() {
        return new Message(type, msgId, serverSeq, from, to, groupId, body, timestampMs,
                null, null, null, 0L, members, messages, error);
    }
}
