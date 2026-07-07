package io.nova.agent.spring.observability;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentEventListener;

import java.time.Duration;

/**
 * Records Micrometer metrics based on AgentEvents:
 * <ul>
 *   <li>{@code nova.agent.tool.call} — timer per tool call, tagged with {@code skill} and {@code outcome}</li>
 *   <li>{@code nova.agent.llm.tokens} — counter for input/output token usage (tagged with {@code direction})</li>
 *   <li>{@code nova.agent.turns.per_chat} — distribution summary of turn counts per completed chat</li>
 * </ul>
 * Uses {@code if/else instanceof} pattern matching (Java 17) rather than switch pattern
 * matching (Java 21+) to stay consistent with the rest of the codebase and the compiler target.
 */
public class MetricsAgentEventListener implements AgentEventListener {

    private final MeterRegistry meters;

    public MetricsAgentEventListener(MeterRegistry meters) {
        this.meters = meters;
    }

    @Override
    public void onEvent(AgentEvent event, AgentContext ctx) {
        if (event instanceof AgentEvent.ToolCallEnd t) {
            meters.timer("nova.agent.tool.call",
                    Tags.of("skill", t.skillName(),
                            "outcome", t.error() == null ? "success" : "error"))
                    .record(Duration.ofMillis(t.durationMs()));
        } else if (event instanceof AgentEvent.Finished f) {
            meters.counter("nova.agent.llm.tokens", Tags.of("direction", "input"))
                    .increment(f.usage().input());
            meters.counter("nova.agent.llm.tokens", Tags.of("direction", "output"))
                    .increment(f.usage().output());
            meters.summary("nova.agent.turns.per_chat").record(f.turns());
        }
    }
}
