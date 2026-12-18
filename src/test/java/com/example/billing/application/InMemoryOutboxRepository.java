package com.example.billing.application;

import com.example.billing.domain.OutboxEntry;
import com.example.billing.domain.OutboxEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Outbox in memory: entries keep their write order, publication moments are recorded per event id.
 */
public final class InMemoryOutboxRepository implements OutboxRepository {

    private final List<OutboxEntry> entries = new ArrayList<>();
    private final Map<String, Instant> publishedAt = new HashMap<>();

    @Override
    public void append(OutboxEvent event) {
        entries.add(new OutboxEntry(entries.size() + 1L, event));
    }

    @Override
    public List<OutboxEntry> findUnpublished(int limit) {
        return entries.stream().filter(e -> !publishedAt.containsKey(e.event().id())).limit(limit).toList();
    }

    @Override
    public void markPublished(String id, Instant at) {
        publishedAt.putIfAbsent(id, at);
    }

    public List<OutboxEvent> events() {
        return entries.stream().map(OutboxEntry::event).toList();
    }

    public Instant publishedAt(String id) {
        return publishedAt.get(id);
    }
}
