package io.nova.agent.spi;

import io.nova.agent.session.Session;

public interface SessionStore {
    Session load(String sessionId);
    void save(Session session);
    void delete(String sessionId);
}
