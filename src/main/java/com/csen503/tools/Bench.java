// OWNER: M3
package com.csen503.tools;

import static com.csen503.tools.CliClient.opt;

import com.csen503.core.ChatException;
import com.csen503.model.Message;
import com.csen503.model.MessageType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Latency benchmark tool. N senders each send M messages to their own receiver.
 * Senders and receivers run in ONE JVM, so both timestamps come from the same clock. On two devices the clocks
 * differ by many milliseconds, which would be more than the latency we want to measure.
 */
public class Bench {

    public static void main(String[] args) throws Exception {
        List<String> a = Arrays.asList(args);
        String server = opt(a, "--server", "http://127.0.0.1:8080");
        String protocol = opt(a, "--protocol", "A");
        int pairs = Integer.parseInt(opt(a, "--pairs", "1"));
        int messages = Integer.parseInt(opt(a, "--messages", "30"));
        int size = Integer.parseInt(opt(a, "--size", "100"));
        long interval = Long.parseLong(opt(a, "--interval-ms", "50"));
        String label = opt(a, "--label", "bench");
        Path out = Path.of(opt(a, "--out", "benchmarks/results/" + label + ".csv"));

        long run = System.currentTimeMillis(); // old messages from earlier runs are recognised and skipped
        List<String> rows = Collections.synchronizedList(new ArrayList<>());
        List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        Map<String, Integer> copies = Collections.synchronizedMap(new HashMap<>()); // msgId -> times received
        List<ChatClient> senders = new ArrayList<>();
        List<ChatClient> receivers = new ArrayList<>();

        for (int i = 0; i < pairs; i++) {
            int sender = i;
            ChatClient r = new ChatClient(server, protocol);
            r.onRaw(m -> {
                long arrival = System.currentTimeMillis();
                if (!MessageType.CHAT.equals(m.type()) || m.timestampMs() < run) return;
                if (copies.merge(m.msgId(), 1, Integer::sum) > 1) return;
                long latency = arrival - m.timestampMs();
                latencies.add(latency);
                rows.add(String.join(",", label, protocol, "" + pairs, "" + 2 * pairs, "" + size, "" + sender,
                        m.body().substring(0, m.body().indexOf('|')), "" + latency));
            });
            join(r, "b_" + label + "_r" + i);
            receivers.add(r);
            ChatClient s = new ChatClient(server, protocol);
            join(s, "b_" + label + "_s" + i);
            senders.add(s);
        }

        for (int n = 1; n <= messages; n++) {
            String head = n + "|";
            String body = head + "x".repeat(Math.max(0, size - head.length()));
            for (int i = 0; i < pairs; i++) senders.get(i).sendTo("b_" + label + "_r" + i, body);
            Thread.sleep(interval);
        }
        int expected = pairs * messages;
        for (long end = System.currentTimeMillis() + 15_000; latencies.size() < expected && System.currentTimeMillis() < end; ) {
            Thread.sleep(50);
        }
        senders.forEach(ChatClient::close);
        receivers.forEach(ChatClient::close);

        rows.add(0, "label,protocol,pairs,clients,size,sender,msg_index,latency_ms");
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        Files.write(out, rows);
        List<Long> l = latencies.stream().sorted().toList();
        if (l.isEmpty()) {
            System.out.println("nothing arrived");
            return;
        }
        System.out.printf(Locale.ROOT, "count=%d mean=%.1f median=%d p95=%d min=%d max=%d lost=%d duplicates=%d -> %s%n",
                l.size(), l.stream().mapToLong(Long::longValue).average().orElse(0), l.get(l.size() / 2),
                l.get((int) Math.ceil(l.size() * 0.95) - 1), l.get(0), l.get(l.size() - 1), expected - l.size(),
                copies.values().stream().mapToInt(c -> c - 1).sum(), out);
    }

    private static void join(ChatClient c, String user) throws Exception {
        try {
            c.register(user, "benchpass");
        } catch (ChatException alreadyExists) {
            c.login(user, "benchpass");
        }
    }
}
