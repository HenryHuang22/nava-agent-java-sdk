package io.nova.agent.spring.executor;

import io.micrometer.context.ContextSnapshot;
import io.micrometer.context.ContextSnapshotFactory;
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
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class SpringAiAgentExecutor implements AgentExecutor {
    private static final Logger log = LoggerFactory.getLogger(SpringAiAgentExecutor.class);

    private final LlmClient llm;
    private final SkillRegistry registry;
    private final SessionStore sessions;
    private final SkillGuard guard;
    private final List<AgentEventListener> listeners;
    private final ObjectMapper mapper;
    private final String systemPrompt;
    private final int maxTurns;
    private final int parallelToolCalls;
    private final long defaultTimeoutMs;

    private static final ContextSnapshotFactory SNAPSHOT_FACTORY =
            ContextSnapshotFactory.builder().build();

    private final boolean contextPropagation;
    private final io.nova.agent.spring.pack.SkillPromptAssembler promptAssembler;
    private final io.nova.agent.spring.pack.LoadSkillTool loadSkillTool;

    /**
     * Deprecated: use the primary constructor with {@code SkillPromptAssembler} + {@code LoadSkillTool}
     * or the auto-configured executor. Callers of this constructor get an empty skill-pack registry —
     * no packs will be discoverable via {@code load_skill}.
     */
    @Deprecated(forRemoval = false, since = "0.2")
    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs) {
        this(llm, registry, sessions, guard, listeners, new ObjectMapper(),
                systemPrompt, maxTurns, parallelToolCalls, defaultTimeoutMs, false);
    }

    /**
     * Deprecated: use the primary constructor with {@code SkillPromptAssembler} + {@code LoadSkillTool}
     * or the auto-configured executor. Callers of this constructor get an empty skill-pack registry —
     * no packs will be discoverable via {@code load_skill}.
     */
    @Deprecated(forRemoval = false, since = "0.2")
    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs, boolean contextPropagation) {
        this(llm, registry, sessions, guard, listeners, new ObjectMapper(),
                systemPrompt, maxTurns, parallelToolCalls, defaultTimeoutMs, contextPropagation);
    }

    /**
     * Deprecated: use the primary constructor with {@code SkillPromptAssembler} + {@code LoadSkillTool}
     * or the auto-configured executor. Callers of this constructor get an empty skill-pack registry —
     * no packs will be discoverable via {@code load_skill}.
     */
    @Deprecated(forRemoval = false, since = "0.2")
    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 ObjectMapper mapper,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs, boolean contextPropagation) {
        this(llm, registry, sessions, guard, listeners, mapper,
                systemPrompt, maxTurns, parallelToolCalls, defaultTimeoutMs, contextPropagation,
                new io.nova.agent.spring.pack.SkillPromptAssembler(
                        new io.nova.agent.pack.InMemorySkillPackRegistry(List.of())),
                new io.nova.agent.spring.pack.LoadSkillTool(
                        new io.nova.agent.pack.InMemorySkillPackRegistry(List.of())));
    }

    /** Primary constructor. */
    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 ObjectMapper mapper,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs, boolean contextPropagation,
                                 io.nova.agent.spring.pack.SkillPromptAssembler promptAssembler,
                                 io.nova.agent.spring.pack.LoadSkillTool loadSkillTool) {
        this.llm = llm; this.registry = registry; this.sessions = sessions;
        this.guard = guard; this.listeners = listeners; this.mapper = mapper;
        this.systemPrompt = systemPrompt; this.maxTurns = maxTurns;
        this.parallelToolCalls = parallelToolCalls; this.defaultTimeoutMs = defaultTimeoutMs;
        this.contextPropagation = contextPropagation;
        this.promptAssembler = promptAssembler;
        this.loadSkillTool = loadSkillTool;
    }

    /** Package-private test seam. */
    boolean contextPropagation() { return contextPropagation; }

    @Override
    public Flux<AgentEvent> execute(AgentRequest req) {
        Session session = sessions.load(req.sessionId());
        AgentContext ctx = req.context() != null ? req.context()
                : new AgentContext(req.sessionId(), java.util.Map.of());
        Sinks.Many<AgentEvent> sink = Sinks.many().unicast().onBackpressureBuffer();
        // Captured eagerly on the calling (request) thread BEFORE the deferred runLoop, so that
        // registered thread-locals (e.g. SecurityContextHolder) ride along to the pool threads.
        final ContextSnapshot snapshot = contextPropagation ? SNAPSHOT_FACTORY.captureAll() : null;
        return Flux.defer(() -> {
            try {
                runLoop(req, session, ctx, sink, snapshot);
            } catch (Throwable t) {
                publish(sink, new AgentEvent.Failed("executor-error", t), ctx);
            }
            sink.tryEmitComplete();
            return sink.asFlux();
        });
    }

    private void runLoop(AgentRequest req, Session session, AgentContext ctx,
                         Sinks.Many<AgentEvent> sink, ContextSnapshot snapshot) {
        long inputTokens = 0, outputTokens = 0;
        int turn = 0;
        String lastContent = "";
        if (log.isInfoEnabled()) {
            log.info("[session={}] Agent chat start prompt=\"{}\" visibleSkills={}",
                    ctx.sessionId(), truncate(req.prompt(), 160),
                    registry.all().stream().map(SkillDescriptor::name).toList());
        }
        while (turn < maxTurns) {
            turn++;
            List<ToolSpec> tools = visibleToolSpecs(ctx);
            long llmStart = System.nanoTime();
            String effectiveSystemPrompt = promptAssembler.assemble(systemPrompt, session);
            LlmResponse resp = llm.call(effectiveSystemPrompt, session.messages(), req.prompt(), tools);
            long llmDurationMs = (System.nanoTime() - llmStart) / 1_000_000;
            inputTokens += resp.inputTokens();
            outputTokens += resp.outputTokens();
            if (!resp.content().isEmpty()) {
                lastContent = resp.content();
                publish(sink, new AgentEvent.TokenDelta(resp.content()), ctx);
            }
            if (!resp.wantsTools()) {
                if (log.isInfoEnabled()) {
                    log.info("[session={} turn={}] LLM final answer tokens=in:{}/out:{} duration={}ms answer=\"{}\"",
                            ctx.sessionId(), turn, resp.inputTokens(), resp.outputTokens(), llmDurationMs,
                            truncate(resp.content(), 160));
                }
                publish(sink, new AgentEvent.Finished(resp.content(), turn, new TokenUsage(inputTokens, outputTokens)), ctx);
                session.add(new Message(Role.ASSISTANT, resp.content()));
                sessions.save(session);
                return;
            }
            List<ToolCallDto> calls = resp.toolCalls();
            if (log.isInfoEnabled()) {
                log.info("[session={} turn={}] LLM requests {} tool call(s) tokens=in:{}/out:{} duration={}ms decisions={}",
                        ctx.sessionId(), turn, calls.size(), resp.inputTokens(), resp.outputTokens(), llmDurationMs,
                        calls.stream().map(c -> c.name() + "(" + c.args() + ")").collect(Collectors.toList()));
            }
            java.util.concurrent.ExecutorService pool =
                    java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, Math.min(parallelToolCalls, calls.size())));
            List<java.util.concurrent.Future<ToolCallOutcome>> futures = new ArrayList<>();
            List<Long> deadlines = new ArrayList<>();
            long nowNanos = System.nanoTime();
            for (ToolCallDto tc : calls) {
                if (io.nova.agent.spring.pack.LoadSkillTool.NAME.equals(tc.name())) {
                    String skillName = tc.args() == null ? null : String.valueOf(tc.args().get("name"));
                    String text = loadSkillTool.invoke(skillName, session);
                    futures.add(java.util.concurrent.CompletableFuture.completedFuture(
                            new ToolCallOutcome(text, null, 0L, ToolObservation.ok(tc.name(), text))));
                    deadlines.add(nowNanos);
                    continue;
                }
                long timeoutMs = perSkillTimeoutMs(tc);
                deadlines.add(nowNanos + timeoutMs * 1_000_000L);
                futures.add(pool.submit(() -> invokeSkillWithContext(tc, ctx, snapshot)));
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
                if (log.isInfoEnabled()) {
                    log.info("[session={} turn={}] Tool {} args={} -> {} duration={}ms{}",
                            ctx.sessionId(), turn, tc.name(), tc.args(),
                            outcome.error() == null ? "success" : "error:" + outcome.error().getClass().getSimpleName(),
                            outcome.durationMs(),
                            outcome.error() == null
                                    ? " result=" + truncate(String.valueOf(outcome.resultForEvent()), 200)
                                    : " observation=" + truncate(outcome.observation().render(), 200));
                }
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
                log.warn("[session={} turn={}] FAIL_FAST on skill {} -> aborting chat",
                        ctx.sessionId(), turn, failFastSkillName);
                publish(sink, new AgentEvent.Failed("FAIL_FAST:" + failFastSkillName, failFast.error()), ctx);
                return;
            }
            session.add(new Message(Role.ASSISTANT, resp.content(), observations));
            sessions.save(session);
        }
        log.warn("[session={} turn={}] MAX_TURNS (={}) reached without a final answer",
                ctx.sessionId(), turn, maxTurns);
        publish(sink, new AgentEvent.Failed("MAX_TURNS", null), ctx);
        if (!lastContent.isEmpty()) {
            publish(sink, new AgentEvent.Finished(lastContent, turn, new TokenUsage(inputTokens, outputTokens)), ctx);
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…(" + s.length() + " chars)";
    }

    private List<ToolSpec> visibleToolSpecs(AgentContext ctx) {
        List<ToolSpec> out = new ArrayList<>();
        for (SkillDescriptor d : guard.visibleSkills(ctx, registry.all())) {
            out.add(new ToolSpec(d.name(), d.description(), serializeSchema(d)));
        }
        // load_skill is a system tool: it discovers packs by name and never runs user-visible
        // skill logic, so it is intentionally NOT filtered through SkillGuard.
        SkillDescriptor ls = loadSkillTool.descriptor();
        out.add(new ToolSpec(ls.name(), ls.description(), serializeSchema(ls)));
        return out;
    }

    private String serializeSchema(SkillDescriptor d) {
        try {
            return mapper.writeValueAsString(d.inputSchema());
        } catch (JsonProcessingException e) {
            // A JsonSchema record should always serialize cleanly with the default ObjectMapper;
            // if it doesn't, that's a bug in the generator, not in user input.
            throw new IllegalStateException(
                    "Failed to serialize input schema for skill '" + d.name() + "'", e);
        }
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

    private ToolCallOutcome invokeSkillWithContext(ToolCallDto tc, AgentContext ctx,
                                                  ContextSnapshot snapshot) {
        if (snapshot == null) return invokeSkill(tc, ctx);
        // Scope.close() (try-with-resources) restores the prior thread-local state, so pool
        // threads are clean again after each task — no leakage across reused pool threads.
        try (ContextSnapshot.Scope scope = snapshot.setThreadLocals()) {
            return invokeSkill(tc, ctx);
        }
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
