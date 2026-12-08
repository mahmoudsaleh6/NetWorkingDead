package com.csen503.metrics;
public interface Metrics {                 // FROZEN, thread-safe
    void messageIn(int bytes);             // inbound CHAT or GROUP_CREATE frame (UTF-8 byte length)
    void messageOut(int bytes);            // any outbound frame except PING
    void processingTime(long nanos);       // time from "frame received" to "routed" inside the server
    MetricsSnapshot snapshot();
}
