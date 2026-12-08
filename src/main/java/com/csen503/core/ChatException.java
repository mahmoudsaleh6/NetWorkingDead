package com.csen503.core;
/** FROZEN. Checked exception for any rejected request; its message is sent to the client in an ERROR. */
public class ChatException extends Exception {
    public ChatException(String message) { super(message); }
}
