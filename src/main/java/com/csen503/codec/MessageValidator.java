// OWNER: M4
package com.csen503.codec;

import com.csen503.core.ChatException;
import com.csen503.model.Message;

/** Rejects malformed requests before they reach the server logic. */
public class MessageValidator {

    public static void validateInbound(Message m) throws ChatException {
        throw new UnsupportedOperationException("TODO M4");
    }

    public static void validateLogin(Message m) throws ChatException {
        throw new UnsupportedOperationException("TODO M4");
    }
}
