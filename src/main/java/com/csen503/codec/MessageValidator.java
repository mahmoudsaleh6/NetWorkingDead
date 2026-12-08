// OWNER: M4
package com.csen503.codec;

import com.csen503.core.ChatException;
import com.csen503.model.Message;
import com.csen503.model.MessageType;

/**
 * Rejects malformed requests before they reach the server logic.
 * It only accepts or rejects. It NEVER trims or changes the body: text must arrive exactly as typed.
 */
public class MessageValidator {
    private MessageValidator() {
    }

    public static void validateInbound(Message m) throws ChatException {
        boolean chat = MessageType.CHAT.equals(m.type());
        require(chat || MessageType.GROUP_CREATE.equals(m.type()), "unsupported type");
        require(m.msgId() != null && !m.msgId().isEmpty() && m.msgId().length() <= 100, "bad msgId");
        if (chat) {
            require((m.to() == null) != (m.groupId() == null), "need exactly one of to / groupId");
            // Only spaces or new lines = nothing to read, so reject it. isBlank() only looks; it does not change the body.
            require(m.body() != null && !m.body().isBlank(), "empty message");
            // Code points, not chars: an emoji is 2 Java chars but 1 character for the user.
            require(m.body().codePointCount(0, m.body().length()) <= 5000, "message too long (max 5000)");
            require(m.timestampMs() > 0, "bad timestamp");
        } else {
            require(m.groupId() != null && !m.groupId().isBlank(), "missing groupId");
            require(m.members() != null && !m.members().isEmpty(), "missing members");
        }
    }

    public static void validateLogin(Message m) throws ChatException {
        boolean register = MessageType.REGISTER.equals(m.type());
        require(register || MessageType.LOGIN.equals(m.type()), "expected LOGIN or REGISTER");
        require(m.lastSeq() >= 0, "bad lastSeq");
        if (register) {
            validateCredentials(m.username(), m.password());
        } else if (m.token() != null) {
            require(!m.token().isBlank(), "invalid token");
        } else {
            require(m.username() != null && m.password() != null, "missing username or password");
        }
    }

    /** Shared with DefaultAuthService so the rule exists in one place only. */
    public static void validateCredentials(String username, String password) throws ChatException {
        require(username != null && username.matches("[A-Za-z0-9_]{3,20}"), "username: 3-20 letters, digits or _");
        require(password != null && password.length() >= 4 && password.length() <= 100, "password: 4-100 characters");
    }

    private static void require(boolean ok, String error) throws ChatException {
        if (!ok) throw new ChatException(error);
    }
}
