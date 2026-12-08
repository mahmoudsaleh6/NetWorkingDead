// OWNER: Mahmoud
package com.csen503.app;

import java.util.Set;

/** Server settings, read once from the command line. */
public record Config(int port, Set<String> protocols, String store, String dbPath) {

    public static Config parse(String[] args) {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }

    public static Config defaults() {
        throw new UnsupportedOperationException("TODO Mahmoud");
    }
}
