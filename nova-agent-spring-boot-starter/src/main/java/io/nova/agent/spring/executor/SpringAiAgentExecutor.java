package io.nova.agent.spring.executor;

import io.nova.agent.annotation.ErrorPolicy;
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
import io.nova.agent.spring.executor.llm.ToolCallDto;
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
        String lastContent = "";
        while (turn < maxTurns) {
            turn++;
            List<ToolSpec> tools = visibleToolSpecs(ctx);
            LlmResponse resp = llm.call(systemPrompt, session.messages(), req.prompt(), tools);
            inputTokens += resp.inputTokens();
            outputTokens += resp.outputTokens();
            if (!resp.content().isEmpty()) {
                lastContent = resp.content();
                publish(sink, new AgentEvent.TokenDelta(resp.content()), ctx);
            }
            if (!resp.wantsTools()) {
                publish(sink, new AgentEvent.Finished(resp.content(), turn, new TokenUsage(inputTokens, outputTokens)), ctx);
                session.add(new Message(Role.ASSISTANT, resp.content()));
                sessions.save(session);
                return;
            }
            List<ToolCallDto> calls = resp.toolCalls();
            java.util.concurrent.ExecutorService pool =
                    java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, Math.min(parallelToolCalls, calls.size())));
            List<java.util.concurrent.Future<ToolCallOutcome>> futures = new ArrayList<>();
            List<Long> deadlines = new ArrayList<>();
            long nowNanos = System.nanoTime();
            for (ToolCallDto tc : calls) {
                long timeoutMs = perSkillTimeoutMs(tc);
                deadlines.add(nowNanos + timeoutMs * 1_000_000L);
                futures.add(pool.submit(() -> invokeSkill(tc, ctx)));
            }
            pool.shutdown();

            ToolCallOutcome failFast = null;
            String failFastSkillName = null;
            List<Message.ToolObservation> observations = new ArrayList<>();
            for (int idx = 0; idx < calls.size(); idx++) {
                ToolCallDto tc = calls.get(idx);
                ToolCallOutcome outcome;
                long remaining = deadlines.get(idx) - System.nanoTime();
                if (remaining < 0) remaining = 0;
                try {
                    outcome = futures.get(idx).get(remaining, java.util.concurrent.TimeUnit.NANOSECONDS);
                } catch (java.util.concurrent.TimeoutException te) {
                    // Reflective calls cannot be truly interrupted — spec §6.3 — the underlying
                    // thread may keep running until completion.
                    futures.get(idx).cancel(true);
                    outcome = new ToolCallOutcome(null, te, 0L, ToolObservation.timeout(tc.name()));
                } catch (Exception e) {
                    outcome = new ToolCallOutcome(null, e, 0L, ToolObservation.skillException(tc.name(), e));
                }
                publish(sink, new AgentEvent.ToolCallStart(tc.id(), tc.name(), tc.args()), ctx);
                publish(sink, new AgentEvent.ToolCallEnd(tc.id(), tc.name(), outcome.resultForEvent(),
                        outcome.error(), outcome.durationMs()), ctx);
                observations.add(new Message.ToolObservation(tc.id(), tc.name(),
                        outcome.observation().render(), outcome.observation().error()));
                if (outcome.error() != null) {
                    var found = registry.find(tc.name());
                    if (found.isPresent() && found.get().onError() == ErrorPolicy.FAIL_FAST) {
                        failFast = outcome;
                        failFastSkillName = tc.name();
                        break;
                    }
                }
            }
            // Cancel any still-pending futures so the pool can terminate.
            for (var f : futures) f.cancel(true);
            if (failFast != null) {
                publish(sink, new AgentEvent.Failed("FAIL_FAST:" + failFastSkillName, failFast.error()), ctx);
                return;
            }
            session.add(new Message(Role.ASSISTANT, resp.content(), observations));
            sessions.save(session);
        }
        publish(sink, new AgentEvent.Failed("MAX_TURNS", null), ctx);
        if (!lastContent.isEmpty()) {
            publish(sink, new AgentEvent.Finished(lastContent, turn, new TokenUsage(inputTokens, outputTokens)), ctx);
        }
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

    private record ToolCallOutcome(Object resultForEvent, Throwable error, long durationMs, ToolObservation observation) {}

    private long perSkillTimeoutMs(ToolCallDto tc) {
        var found = registry.find(tc.name());
        if (found.isPresent() && found.get().timeoutMs() > 0) return found.get().timeoutMs();
        return defaultTimeoutMs;
    }

    private ToolCallOutcome invokeSkill(ToolCallDto tc, AgentContext ctx) {
        long start = System.nanoTime();
        var found = registry.find(tc.name());
        if (found.isEmpty()) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(null, new IllegalStateException("unknown skill: " + tc.name()), dur,
                    ToolObservation.invalidArgs(tc.name(), new IllegalStateException("Unknown skill: " + tc.name())));
        }
        SkillDescriptor d = found.get();
        try {
            guard.checkInvoke(d, tc.args(), ctx);
        } catch (io.nova.agent.skill.SkillDeniedException ex) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(null, ex, dur, ToolObservation.denied(tc.name(), ex.getMessage()));
        }
        // Timeout is enforced at the caller via Future.get(timeout, ...) in runLoop.
        // Reflective calls cannot be truly interrupted (spec §6.3) — the underlying
        // thread may keep running until completion even after the timeout returns.
        try {
            Object result = d.invoker().invoke(tc.args());
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(result, null, dur, ToolObservation.ok(tc.name(), result));
        } catch (RuntimeException ex) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            Throwable cause = (ex.getCause() != null) ? ex.getCause() : ex;
            ToolObservation obs = (cause instanceof IllegalArgumentException || ex instanceof IllegalArgumentException)
                    ? ToolObservation.invalidArgs(tc.name(), cause) : ToolObservation.skillException(tc.name(), cause);
            return new ToolCallOutcome(null, ex, dur, obs);
        }
    }
}
