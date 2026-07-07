package io.nova.agent.service;

import io.nova.agent.event.AgentEvent;
import reactor.core.publisher.Flux;

public interface AgentService {
    ChatResponse chat(String prompt);
    ChatResponse chat(String sessionId, String prompt);
    Flux<AgentEvent> streamChat(String sessionId, String prompt);
    Flux<AgentEvent> streamChat(io.nova.agent.event.AgentRequest request);
    void clearSession(String sessionId);
}
