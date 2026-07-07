package io.nova.agent.spring.event;

import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.service.TokenUsage;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LoggingAgentEventListenerTest {

    @Test
    void doesNotThrowOnAnyEvent() {
        LoggingAgentEventListener l = new LoggingAgentEventListener(true);
        var ctx = new AgentContext("sid", Map.of());
        l.onEvent(new AgentEvent.TokenDelta("hi"), ctx);
        l.onEvent(new AgentEvent.ToolCallEnd("id", "refund_order", "ok", null, 10L), ctx);
        l.onEvent(new AgentEvent.Finished("answer", 2, new TokenUsage(10, 5)), ctx);
        l.onEvent(new AgentEvent.Failed("boom", new RuntimeException("x")), ctx);
    }

    @Test
    void disabledIsNoop() {
        LoggingAgentEventListener l = new LoggingAgentEventListener(false);
        l.onEvent(new AgentEvent.Cancelled(), new AgentContext("sid", Map.of()));
    }
}
