// OWNER: Mahmoud
package com.csen503.app;

import java.util.LinkedHashSet;
import java.util.Set;

/** Server settings, read once from the command line. */
public record Config(int port, Set<String> protocols, String store, String dbPath) {

    public static final String USAGE =
            "Usage: --port <0-65535> --protocols A,B --store sqlite|memory --db <file>";

    /** Thrown for bad input so tests can check it; {@link #parseOrExit} turns it into "print usage and exit". */
    public static class BadArgsException extends RuntimeException {
        public BadArgsException(String msg) { super(msg); }
    }

    /** Parses flags strictly: any unknown flag, missing value or bad value throws. */
    public static Config parse(String[] args) {
        Config d = defaults();
        int port = d.port;
        Set<String> protocols = d.protocols;
        String store = d.store;
        String db = d.dbPath;
        for (int i = 0; i < args.length; i += 2) {
            String flag = args[i];
            if (i + 1 >= args.length) throw new BadArgsException("Missing value for " + flag);
            String v = args[i + 1];
            switch (flag) {
                case "--port" -> {
                    try { port = Integer.parseInt(v); }
                    catch (NumberFormatException e) { throw new BadArgsException("Bad port: " + v); }
                    if (port < 0 || port > 65535) throw new BadArgsException("Bad port: " + v);
                }
                case "--protocols" -> {
                    protocols = new LinkedHashSet<>();
                    for (String p : v.split(",")) {
                        String t = p.trim().toUpperCase();
                        if (!t.equals("A") && !t.equals("B")) throw new BadArgsException("Bad protocol: " + p);
                        protocols.add(t);
                    }
                }
                case "--store" -> {
                    if (!v.equals("sqlite") && !v.equals("memory")) throw new BadArgsException("Bad store: " + v);
                    store = v;
                }
                case "--db" -> {
                    if (v.isBlank()) throw new BadArgsException("Empty --db");
                    db = v;
                }
                default -> throw new BadArgsException("Unknown flag: " + flag);
            }
        }
        // Immutable copy that keeps A before B, so "default protocol = first" is stable.
        return new Config(port, orderedCopy(protocols), store, db);
    }

    private static Set<String> orderedCopy(Set<String> in) {
        Set<String> out = new LinkedHashSet<>();
        if (in.contains("A")) out.add("A");
        if (in.contains("B")) out.add("B");
        return java.util.Collections.unmodifiableSet(out);
    }

    /** Used by Main: spec says bad input prints a usage line and exits. */
    public static Config parseOrExit(String[] args) {
        try {
            return parse(args);
        } catch (BadArgsException e) {
            System.err.println(e.getMessage());
            System.err.println(USAGE);
            System.exit(2);
            return null;
        }
    }

    public static Config defaults() {
        return new Config(8080, orderedCopy(Set.of("A", "B")), "sqlite", "chat.db");
    }
}
