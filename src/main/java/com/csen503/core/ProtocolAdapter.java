package com.csen503.core;
import io.javalin.Javalin;
/** FROZEN. A protocol plugs its endpoints into the shared Javalin server. */
public interface ProtocolAdapter {
    String name();                 // "A" or "B"
    void register(Javalin app);
}
