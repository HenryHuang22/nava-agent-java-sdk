package io.nova.agent.spring.session;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.nova.agent.session.Session;
import io.nova.agent.spi.SessionStore;

import java.time.Duration;
import java.util.ArrayList;

public class InMemorySessionStore implements SessionStore {
    private final int maxMessages;
    private final Cache<String, Session> cache;

    public InMemorySessionStore(int maxMessages, Duration ttl) {
        this.maxMessages = maxMessages;
        this.cache = Caffeine.newBuilder().expireAfterAccess(ttl).build();
    }

    @Override
    public Session load(String sessionId) {
        return cache.get(sessionId, id -> new Session(id, new ArrayList<>(), maxMessages));
    }

    @Override
    public void save(Session session) { cache.put(session.id(), session); }

    @Override
    public void delete(String sessionId) { cache.invalidate(sessionId); }

    public long estimatedSize() { return cache.estimatedSize(); }
}
