package io.nova.agent.event;

import java.util.Map;

public record AgentContext(String sessionId, Map<String, Object> attributes) {
    @SuppressWarnings("unchecked")
    public <T> T attribute(String key) { return (T) attributes.get(key); }
}
