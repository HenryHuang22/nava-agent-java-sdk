package io.nova.agent.spring.executor;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.service.TokenUsage;
import io.nova.agent.session.Message;
import io.nova.agent.session.Session;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolSpec;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SpringAiAgentExecutorSingleTurnTest {

    static class OneReplyClient implements LlmClient {
        public LlmResponse call(String sys, List<Message> history, String user, List<ToolSpec> tools) {
            return new LlmResponse("Hi there", List.of(), 10, 2);
        }
    }

    static class MemStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    @Test
    void emitsTokenDeltasThenFinishedForNoToolReply() {
        SkillRegistry empty = new InMemorySkillRegistry(List.of());
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                new OneReplyClient(), empty, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        Flux<AgentEvent> flux = exec.execute(AgentRequest.builder().sessionId("s").prompt("hi").build());
        List<AgentEvent> got = flux.collectList().block(Duration.ofSeconds(2));
        assertNotNull(got);
        assertTrue(got.get(got.size() - 1) instanceof AgentEvent.Finished);
        AgentEvent.Finished f = (AgentEvent.Finished) got.get(got.size() - 1);
        assertEquals("Hi there", f.finalAnswer());
        assertEquals(1, f.turns());
        assertEquals(new TokenUsage(10, 2), f.usage());
    }
}
