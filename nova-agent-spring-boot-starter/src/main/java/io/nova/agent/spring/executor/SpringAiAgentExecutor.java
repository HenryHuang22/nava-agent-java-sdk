package io.nova.agent.spring.executor;

import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentEventListener;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.service.TokenUsage;
import io.nova.agent.session.Message;
import io.nova.agent.session.Role;
import io.nova.agent.session.Session;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spi.SkillGuard;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolSpec;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.ArrayList;
import java.util.List;

public class SpringAiAgentExecutor implements AgentExecutor {
    private final LlmClient llm;
    private final SkillRegistry registry;
    private final SessionStore sessions;
    private final SkillGuard guard;
    private final List<AgentEventListener> listeners;
    private final String systemPrompt;
    private final int maxTurns;
    private final int parallelToolCalls;
    private final long defaultTimeoutMs;

    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs) {
        this.llm = llm; this.registry = registry; this.sessions = sessions;
        this.guard = guard; this.listeners = listeners;
        this.systemPrompt = systemPrompt; this.maxTurns = maxTurns;
        this.parallelToolCalls = parallelToolCalls; this.defaultTimeoutMs = defaultTimeoutMs;
    }

    @Override
    public Flux<AgentEvent> execute(AgentRequest req) {
        Session session = sessions.load(req.sessionId());
        AgentContext ctx = req.context() != null ? req.context()
                : new AgentContext(req.sessionId(), java.util.Map.of());
        Sinks.Many<AgentEvent> sink = Sinks.many().unicast().onBackpressureBuffer();
        return Flux.defer(() -> {
            try {
                runLoop(req, session, ctx, sink);
            } catch (Throwable t) {
                publish(sink, new AgentEvent.Failed("executor-error", t), ctx);
            }
            sink.tryEmitComplete();
            return sink.asFlux();
        });
    }

    private void runLoop(AgentRequest req, Session session, AgentContext ctx, Sinks.Many<AgentEvent> sink) {
        long inputTokens = 0, outputTokens = 0;
        int turn = 0;
        while (turn < maxTurns) {
            turn++;
            List<ToolSpec> tools = visibleToolSpecs(ctx);
            LlmResponse resp = llm.call(systemPrompt, session.messages(), req.prompt(), tools);
            inputTokens += resp.inputTokens();
            outputTokens += resp.outputTokens();
            if (!resp.content().isEmpty()) publish(sink, new AgentEvent.TokenDelta(resp.content()), ctx);
            if (!resp.wantsTools()) {
                publish(sink, new AgentEvent.Finished(resp.content(), turn, new TokenUsage(inputTokens, outputTokens)), ctx);
                session.add(new Message(Role.ASSISTANT, resp.content()));
                sessions.save(session);
                return;
            }
            // Tool handling added in Task 13.
            publish(sink, new AgentEvent.Failed("tool-handling-not-implemented", null), ctx);
            return;
        }
        publish(sink, new AgentEvent.Failed("MAX_TURNS", null), ctx);
    }

    private List<ToolSpec> visibleToolSpecs(AgentContext ctx) {
        List<ToolSpec> out = new ArrayList<>();
        for (SkillDescriptor d : guard.visibleSkills(ctx, registry.all())) {
            out.add(new ToolSpec(d.name(), d.description(), d.inputSchema().toString()));
        }
        return out;
    }

    private void publish(Sinks.Many<AgentEvent> sink, AgentEvent e, AgentContext ctx) {
        for (AgentEventListener l : listeners) {
            try { l.onEvent(e, ctx); } catch (Throwable ignored) {}
        }
        sink.tryEmitNext(e);
    }
}
