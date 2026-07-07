package io.nova.agent.spring.executor.llm;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LlmResponseParseTest {

    @Test
    void wantsToolsWhenToolCallsPresent() {
        LlmResponse r = new LlmResponse("", List.of(new ToolCallDto("1", "refund", Map.of("orderId", "X"))), 5, 5);
        assertTrue(r.wantsTools());
    }

    @Test
    void noToolCallsMeansFinished() {
        LlmResponse r = new LlmResponse("done", List.of(), 5, 3);
        assertFalse(r.wantsTools());
        assertEquals("done", r.content());
        assertEquals(8L, r.inputTokens() + r.outputTokens());
    }
}
