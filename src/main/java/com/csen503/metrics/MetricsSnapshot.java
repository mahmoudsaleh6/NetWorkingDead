package com.csen503.metrics;
/** FROZEN. Sent as JSON by GET /metrics and the /metrics/stream SSE. Rates = last 1 second window. */
public record MetricsSnapshot(int activeConnections, long totalMessagesIn, double messagesInPerSec,
                              double messagesOutPerSec, double bytesInPerSec, double bytesOutPerSec,
                              double avgProcessingMs) {}
