package com.csen503.app;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ConfigTest {
    @Test void noArgsGivesDefaults() {
        assertEquals(Config.defaults(), Config.parse(new String[0]));
    }

    @Test void everyFlag() {
        Config c = Config.parse(new String[]{"--port", "9000", "--protocols", "B", "--store", "memory", "--db", "x.db"});
        assertEquals(9000, c.port());
        assertEquals(List.of("B"), List.copyOf(c.protocols()));
        assertEquals("memory", c.store());
        assertEquals("x.db", c.dbPath());
    }

    @Test void protocolsAreOrderedAFirst() {
        assertEquals(List.of("A", "B"), List.copyOf(Config.parse(new String[]{"--protocols", "B,A"}).protocols()));
    }

    @Test void badInputThrows() {
        for (String[] bad : new String[][]{
                {"--nope", "1"}, {"--port"}, {"--port", "abc"}, {"--port", "70000"},
                {"--protocols", "C"}, {"--store", "mongo"}, {"--db", " "}}) {
            assertThrows(Config.BadArgsException.class, () -> Config.parse(bad), String.join(" ", bad));
        }
    }
}
