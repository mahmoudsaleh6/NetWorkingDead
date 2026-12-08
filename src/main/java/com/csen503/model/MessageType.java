package com.csen503.model;

/** FROZEN. All message types used by both protocols. */
public final class MessageType {
    private MessageType() {}
    // client -> server
    public static final String REGISTER     = "REGISTER";     // username, password
    public static final String LOGIN        = "LOGIN";        // (username + password) OR token; lastSeq
    public static final String CHAT         = "CHAT";         // msgId, (to XOR groupId), body, timestampMs
    public static final String GROUP_CREATE = "GROUP_CREATE"; // msgId, groupId, members, timestampMs
    public static final String PONG         = "PONG";         // reply to PING (Protocol A)
    // server -> client
    public static final String LOGIN_OK     = "LOGIN_OK";     // username, token
    public static final String ACK          = "ACK";          // msgId, serverSeq  (message is stored)
    public static final String SYNC_BATCH   = "SYNC_BATCH";   // messages (all stored messages for user with serverSeq > lastSeq)
    public static final String GROUP_INFO   = "GROUP_INFO";   // msgId, serverSeq, from(creator), groupId, members
    public static final String PING         = "PING";         // heartbeat
    public static final String ERROR        = "ERROR";        // msgId (if known), error
    // CHAT is also server -> client (with serverSeq and from filled in)
}
