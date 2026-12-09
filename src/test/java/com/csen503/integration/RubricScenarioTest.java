package com.csen503.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.csen503.app.Config;
import com.csen503.app.ServerApp;
import com.csen503.core.ChatException;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import com.csen503.tools.ChatClient;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The TA's demo checks, run automatically against a real server on both protocols. */
@Tag("integration")
class RubricScenarioTest {
    @TempDir
    Path dir;
    private ServerApp server;
    private final List<ChatClient> clients = new ArrayList<>();

    @BeforeEach
    void startServer() {
        server = new ServerApp(new Config(0, Set.of("A", "B"), "memory", null));
        server.start();
    }

    @AfterEach
    void stopAll() {
        clients.forEach(ChatClient::close);
        server.stop();
    }

    private String url() {
        return "http://127.0.0.1:" + server.port();
    }

    private ChatClient client(String protocol) {
        ChatClient c = new ChatClient(url(), protocol);
        clients.add(c);
        return c;
    }

    private ChatClient join(String user, String protocol) throws Exception {
        ChatClient c = client(protocol);
        c.register(user, "pass1");
        return c;
    }

    private static void await(String what, long ms, BooleanSupplier ok) throws Exception {
        for (long end = System.currentTimeMillis() + ms; !ok.getAsBoolean() && System.currentTimeMillis() < end; ) Thread.sleep(10);
        assertTrue(ok.getAsBoolean(), what);
    }

    private static List<String> chats(ChatClient c) {
        return c.received().stream().filter(m -> MessageType.CHAT.equals(m.type())).map(Message::body).toList();
    }

    private static List<String> numbers(int n) {
        return IntStream.rangeClosed(1, n).mapToObj(String::valueOf).toList();
    }

    private int active() {
        try {
            String json = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url() + "/metrics")).build(),
                    HttpResponse.BodyHandlers.ofString()).body();
            return JsonParser.parseString(json).getAsJsonObject().get("activeConnections").getAsInt();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t1_noLossAllOnline(String p) throws Exception {
        ChatClient alice = join("alice", p);
        ChatClient bob = join("bob", p);
        numbers(30).forEach(n -> alice.sendTo("bob", n));
        await("30 arrive", 5000, () -> chats(bob).size() >= 30);
        assertEquals(numbers(30), chats(bob));
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t2_offlineThenSyncedByItself(String p) throws Exception {
        ChatClient alice = join("alice", p);
        ChatClient bob = join("bob", p);
        List<Message> shown = new CopyOnWriteArrayList<>();
        bob.onMessage(shown::add);
        bob.disconnectAbruptly();
        numbers(10).forEach(n -> alice.sendTo("bob", n));
        await("all ACKed", 3000, () -> alice.pendingCount() == 0);
        assertTrue(shown.isEmpty());
        bob.reconnect();
        await("10 synced", 3000, () -> shown.size() >= 10);
        Thread.sleep(300);
        assertEquals(numbers(10), shown.stream().map(Message::body).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t3_retryIsNotDuplicated(String p) throws Exception {
        ChatClient alice = join("alice", p);
        ChatClient bob = join("bob", p);
        List<Message> acks = new CopyOnWriteArrayList<>();
        List<Message> raw = new CopyOnWriteArrayList<>();
        alice.onRaw(m -> { if (MessageType.ACK.equals(m.type())) acks.add(m); });
        bob.onRaw(m -> { if (MessageType.CHAT.equals(m.type())) raw.add(m); });
        Message m = new Message(MessageType.CHAT, "alice-1-1", 0, null, "bob", null, "once", 1, null, null, null, 0, null, null, null);
        for (int i = 0; i < 3; i++) alice.sendRaw(m);
        await("3 ACKs", 3000, () -> acks.size() == 3);
        Thread.sleep(200);
        assertEquals(1, acks.stream().map(Message::serverSeq).distinct().count());
        assertEquals(1, raw.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t4_specialCharactersArriveExactly(String p) throws Exception {
        String nasty = "مرحبا \"x\" '{}' | \\ \\n \\t\nline 2\r\n\ttab 😀 </script>  ";
        ChatClient alice = join("alice", p);
        ChatClient bob = join("bob", p);
        alice.sendTo("bob", nasty);
        await("arrives", 1000, () -> !chats(bob).isEmpty());
        assertEquals(nasty, chats(bob).get(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t5_circleIsPrivate(String p) throws Exception {
        List<String> names = List.of("alice", "bob", "carol", "dave");
        List<ChatClient> c = new ArrayList<>();
        for (String n : names) c.add(join(n, p));
        for (int i = 0; i < 4; i++) c.get(i).sendTo(names.get((i + 1) % 4), "from " + names.get(i));
        for (int i = 0; i < 4; i++) {
            ChatClient me = c.get(i);
            String name = names.get(i);
            await(name + " gets 1 and sent 1", 1000, () -> chats(me).size() == 2);
            Thread.sleep(100);
            assertTrue(me.received().stream().allMatch(m -> name.equals(m.to()) || name.equals(m.from())));
            assertEquals(2, me.received().size());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t6_simultaneousSend(String p) throws Exception {
        ChatClient alice = join("alice", p);
        ChatClient bob = join("bob", p);
        ChatClient carol = join("carol", p);
        CountDownLatch go = new CountDownLatch(1);
        for (ChatClient s : List.of(alice, bob)) {
            Thread.ofVirtual().start(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                s.sendTo("carol", "now");
            });
        }
        go.countDown();
        await("both arrive", 1000, () -> chats(carol).size() == 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t7_silentAndJoiningClientsDelayNobody(String p) throws Exception {
        join("silent", p);
        ChatClient alice = join("alice", p);
        ChatClient bob = join("bob", p);
        List<Long> latency = new CopyOnWriteArrayList<>();
        bob.onMessage(m -> latency.add(System.currentTimeMillis() - m.timestampMs()));
        Thread joining = Thread.ofVirtual().start(() -> {
            try {
                join("newcomer", p);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        for (String n : numbers(20)) {
            alice.sendTo("bob", n);
            Thread.sleep(20);
        }
        joining.join();
        await("20 arrive", 2000, () -> latency.size() == 20);
        assertTrue(latency.stream().allMatch(l -> l < 1000), "latencies " + latency);
        assertEquals(4, active());
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t8_groupWithOfflineMember(String p) throws Exception {
        ChatClient alice = join("alice", p);
        ChatClient bob = join("bob", p);
        ChatClient carol = join("carol", p);
        ChatClient dave = join("dave", p);
        alice.createGroup("team", List.of("bob", "carol"));
        await("carol is in the group", 1000, () -> carol.received().size() == 1);
        carol.disconnectAbruptly();
        numbers(5).forEach(n -> alice.sendToGroup("team", n));
        await("bob gets 5", 2000, () -> chats(bob).size() == 5);
        carol.reconnect();
        await("carol catches up", 3000, () -> chats(carol).size() >= 5);
        assertEquals(numbers(5), chats(carol));
        assertTrue(carol.received().stream().allMatch(m -> m.to() == null && "team".equals(m.groupId())));
        assertTrue(dave.received().isEmpty());
    }

    /** A phone in airplane mode: the socket stays open but nothing answers any more. */
    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t9_deadPhoneLeavesWithin10Seconds(String p) throws Exception {
        ChatClient alice = join("alice", p);
        ChatClient bob = join("bob", p);
        ChatClient phone = join("phone", p);
        List<String> token = new CopyOnWriteArrayList<>();
        phone.onRaw(m -> { if (MessageType.LOGIN_OK.equals(m.type())) token.add(m.token()); });
        phone.login("phone", "pass1");
        phone.close();
        await("phone left", 10_000, () -> active() == 2);
        HttpClient http = HttpClient.newHttpClient();
        if (p.equals("A")) {
            http.newWebSocketBuilder().buildAsync(URI.create(url().replace("http", "ws") + "/ws"), new WebSocket.Listener() { })
                    .join().sendText("{\"type\":\"LOGIN\",\"token\":\"" + token.get(0) + "\"}", true).join();
        } else {
            http.sendAsync(HttpRequest.newBuilder(URI.create(url() + "/api/b/stream?sid=x&token=" + token.get(0)))
                    .header("Accept", "text/event-stream").build(),
                    HttpResponse.BodyHandlers.ofInputStream());
        }
        await("dead phone joined", 3000, () -> active() == 3);
        await("count drops by 1", 10_000, () -> active() == 2);
        alice.sendTo("bob", "still works");
        await("others keep chatting", 1000, () -> chats(bob).size() == 1);
        http.shutdownNow();
    }

    @Test
    void t10_protocolAandBUsersChat() throws Exception {
        ChatClient alice = join("alice", "A");
        ChatClient bob = join("bob", "B");
        alice.sendTo("bob", "from A");
        await("B receives", 1000, () -> chats(bob).contains("from A"));
        bob.sendTo("alice", "from B");
        await("A receives", 1000, () -> chats(alice).contains("from B"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "B"})
    void t11_restartKeepsHistory(String p) throws Exception {
        server.stop();
        Config cfg = new Config(0, Set.of("A", "B"), "sqlite", dir.resolve("chat.db").toString());
        server = new ServerApp(cfg);
        server.start();
        ChatClient alice = join("alice", p);
        join("bob", p);
        numbers(5).forEach(n -> alice.sendTo("bob", n));
        await("all ACKed", 5000, () -> alice.pendingCount() == 0);
        clients.forEach(ChatClient::close);
        server.stop();

        server = new ServerApp(cfg);
        server.start();
        ChatClient newPhone = client(p);
        assertThrows(ChatException.class, () -> newPhone.login("bob", "wrong"));
        newPhone.login("bob", "pass1");
        assertEquals(numbers(5), chats(newPhone));
        ChatClient alice2 = client(p);
        alice2.login("alice", "pass1");
        alice2.sendTo("bob", "6");
        await("new message works", 2000, () -> chats(newPhone).contains("6"));
    }
}
