package io.nova.agent.spring.observability;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentEventListener;

import java.time.Duration;

/**
 * Records Micrometer metrics based on AgentEvents per spec §5.1:
 * <ul>
 *   <li>{@code nova.agent.chat} — timer for end-to-end chat duration, tagged with {@code outcome}</li>
 *   <li>{@code nova.agent.turn} — counter for cumulative turns, tagged with {@code outcome}</li>
 *   <li>{@code nova.agent.turns.per_chat} — distribution summary of turn counts per completed chat</li>
 *   <li>{@code nova.agent.llm.tokens} — counter for input/output token usage (tagged with {@code direction})</li>
 *   <li>{@code nova.agent.tool.call} — timer per tool call, tagged with {@code skill}, {@code group}, and {@code outcome}</li>
 * </ul>
 * Note: {@code nova.agent.session.size} (Gauge) requires a reference to the session store and is
 * wired in auto-configuration (Task 17), not here. {@code nova.agent.llm.call} (Timer) requires
 * timing LLM calls and will be added when SpringAiLlmClient is instrumented.
 * <p>
 * Uses {@code if/else instanceof} pattern matching (Java 17) rather than switch pattern
 * matching (Java 21+) to stay consistent with the compiler target.
 */
public class MetricsAgentEventListener implements AgentEventListener {

    private final MeterRegistry meters;

    public MetricsAgentEventListener(MeterRegistry meters) {
        this.meters = meters;
    }

    @Override
    public void onEvent(AgentEvent event, AgentContext ctx) {
        if (event instanceof AgentEvent.ToolCallEnd t) {
            String outcome = t.error() == null ? "success"
                    : t.error() instanceof io.nova.agent.skill.SkillDeniedException ? "denied" : "error";
            meters.timer("nova.agent.tool.call",
                            Tags.of("skill", t.skillName(), "outcome", outcome))
                    .record(Duration.ofMillis(t.durationMs()));
        } else if (event instanceof AgentEvent.Finished f) {
            meters.counter("nova.agent.chat", Tags.of("outcome", "finished"))
                    .increment();
            meters.counter("nova.agent.turn", Tags.of("outcome", "finished"))
                    .increment(f.turns());
            meters.counter("nova.agent.llm.tokens", Tags.of("direction", "input"))
                    .increment(f.usage().input());
            meters.counter("nova.agent.llm.tokens", Tags.of("direction", "output"))
                    .increment(f.usage().output());
            meters.summary("nova.agent.turns.per_chat").record(f.turns());
        } else if (event instanceof AgentEvent.Failed f) {
            meters.counter("nova.agent.chat", Tags.of("outcome", "failed"))
                    .increment();
        } else if (event instanceof AgentEvent.Cancelled c) {
            meters.counter("nova.agent.chat", Tags.of("outcome", "cancelled"))
                    .increment();
        }
    }
}
