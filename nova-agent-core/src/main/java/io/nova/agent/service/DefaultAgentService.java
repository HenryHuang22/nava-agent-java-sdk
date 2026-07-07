package io.nova.agent.service;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.session.Message;
import io.nova.agent.session.Role;
import io.nova.agent.session.Session;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;

public class DefaultAgentService implements AgentService {
    private final AgentExecutor executor;
    private final SessionStore sessions;

    public DefaultAgentService(AgentExecutor executor, SessionStore sessions) {
        this.executor = executor;
        this.sessions = sessions;
    }

    @Override
    public ChatResponse chat(String prompt) {
        return chat(java.util.UUID.randomUUID().toString(), prompt);
    }

    @Override
    public ChatResponse chat(String sessionId, String prompt) {
        return streamChat(sessionId, prompt)
                .collectList()
                .map(this::toResponse)
                .block();
    }

    @Override
    public Flux<AgentEvent> streamChat(String sessionId, String prompt) {
        return streamChat(AgentRequest.builder().sessionId(sessionId).prompt(prompt).build());
    }

    @Override
    public Flux<AgentEvent> streamChat(AgentRequest request) {
        Session session = sessions.load(request.sessionId());
        session.add(new Message(Role.USER, request.prompt()));
        sessions.save(session);
        return executor.execute(request)
                .doFinally(signal -> sessions.save(session));
    }

    @Override
    public void clearSession(String sessionId) { sessions.delete(sessionId); }

    private ChatResponse toResponse(List<AgentEvent> events) {
        String answer = "";
        int turns = 0;
        TokenUsage usage = new TokenUsage(0, 0);
        List<ToolCallRecord> calls = new ArrayList<>();
        for (AgentEvent e : events) {
            if (e instanceof AgentEvent.Finished f) {
                answer = f.finalAnswer();
                turns = f.turns();
                usage = f.usage();
            } else if (e instanceof AgentEvent.ToolCallEnd t) {
                calls.add(new ToolCallRecord(
                        t.skillName(), java.util.Map.of(), t.error() == null, t.durationMs()));
            }
        }
        return new ChatResponse(answer, turns, calls, usage);
    }
}
