package io.nova.agent.spring.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.service.TokenUsage;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricsAgentEventListenerTest {

    @Test
    void recordsFinishedMetric() {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        MetricsAgentEventListener l = new MetricsAgentEventListener(reg);
        l.onEvent(new AgentEvent.ToolCallEnd("1", "refund_order", "ok", null, 7L),
                new AgentContext("sid", Map.of()));
        l.onEvent(new AgentEvent.Finished("ans", 2, new TokenUsage(10, 5)),
                new AgentContext("sid", Map.of()));
        assertTrue(reg.getMeters().stream().anyMatch(m -> m.getId().getName().startsWith("nova.agent")));
    }

    @Test
    void recordsToolCallTimerWithSkillAndOutcomeTags() {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        MetricsAgentEventListener l = new MetricsAgentEventListener(reg);

        l.onEvent(new AgentEvent.ToolCallEnd("1", "refund_order", "ok", null, 12L),
                new AgentContext("sid", Map.of()));
        l.onEvent(new AgentEvent.ToolCallEnd("2", "refund_order", null,
                        new RuntimeException("boom"), 34L),
                new AgentContext("sid", Map.of()));

        var success = reg.find("nova.agent.tool.call")
                .tag("skill", "refund_order").tag("outcome", "success").timer();
        var error = reg.find("nova.agent.tool.call")
                .tag("skill", "refund_order").tag("outcome", "error").timer();
        assertNotNull(success);
        assertNotNull(error);
        assertEquals(1, success.count());
        assertEquals(1, error.count());
    }

    @Test
    void recordsTokenCountersAndTurnsSummaryOnFinished() {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        MetricsAgentEventListener l = new MetricsAgentEventListener(reg);

        l.onEvent(new AgentEvent.Finished("ans", 3, new TokenUsage(10, 5)),
                new AgentContext("sid", Map.of()));

        var input = reg.find("nova.agent.llm.tokens").tag("direction", "input").counter();
        var output = reg.find("nova.agent.llm.tokens").tag("direction", "output").counter();
        var turns = reg.find("nova.agent.turns.per_chat").summary();

        assertNotNull(input);
        assertNotNull(output);
        assertNotNull(turns);
        assertEquals(10.0, input.count());
        assertEquals(5.0, output.count());
        assertEquals(1L, turns.count());
        assertEquals(3.0, turns.totalAmount());
    }

    @Test
    void ignoresUnrelatedEvents() {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        MetricsAgentEventListener l = new MetricsAgentEventListener(reg);
        l.onEvent(new AgentEvent.TokenDelta("hello"), new AgentContext("sid", Map.of()));
        l.onEvent(new AgentEvent.ToolCallStart("1", "x", Map.of()), new AgentContext("sid", Map.of()));
        assertTrue(reg.getMeters().isEmpty());
    }

    @Test
    void recordsChatOutcomeOnFinishedFailedCancelled() {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        MetricsAgentEventListener l = new MetricsAgentEventListener(reg);

        l.onEvent(new AgentEvent.Finished("ans", 1, new TokenUsage(0, 0)),
                new AgentContext("sid", Map.of()));
        l.onEvent(new AgentEvent.Failed("FAIL_FAST:x", null),
                new AgentContext("sid", Map.of()));
        l.onEvent(new AgentEvent.Cancelled(),
                new AgentContext("sid", Map.of()));

        var finished = reg.find("nova.agent.chat").tag("outcome", "finished").counter();
        var failed = reg.find("nova.agent.chat").tag("outcome", "failed").counter();
        var cancelled = reg.find("nova.agent.chat").tag("outcome", "cancelled").counter();
        assertNotNull(finished);
        assertNotNull(failed);
        assertNotNull(cancelled);
        assertEquals(1.0, finished.count());
        assertEquals(1.0, failed.count());
        assertEquals(1.0, cancelled.count());
    }
}
