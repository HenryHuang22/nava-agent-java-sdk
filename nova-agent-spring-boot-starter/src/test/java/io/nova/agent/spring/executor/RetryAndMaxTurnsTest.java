package io.nova.agent.spring.executor;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.session.Message;
import io.nova.agent.session.Session;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.RetryableLlmClient;
import io.nova.agent.spring.executor.llm.ToolCallDto;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RetryAndMaxTurnsTest {

    static class FailingOnce implements LlmClient {
        final AtomicInteger calls = new AtomicInteger();
        public LlmResponse call(String s, List<Message> h, String u, List<io.nova.agent.spring.executor.llm.ToolSpec> t) {
            if (calls.incrementAndGet() == 1) throw new RuntimeException("transient");
            return new LlmResponse("recovered", List.of(), 1, 1);
        }
    }

    static class AlwaysToolClient implements LlmClient {
        public LlmResponse call(String s, List<Message> h, String u, List<io.nova.agent.spring.executor.llm.ToolSpec> t) {
            return new LlmResponse("more", List.of(new ToolCallDto("1", "nope", java.util.Map.of())), 1, 1);
        }
    }

    static class AlwaysFailingClient implements LlmClient {
        final AtomicInteger calls = new AtomicInteger();
        public LlmResponse call(String s, List<Message> h, String u, List<io.nova.agent.spring.executor.llm.ToolSpec> t) {
            calls.incrementAndGet();
            throw new RuntimeException("permanent");
        }
    }

    static class MemStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    @Test
    void retriesLlmOnceAndRecovers() {
        RetryableLlmClient retry = new RetryableLlmClient(new FailingOnce(), 2, 1L);
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                retry, new InMemorySkillRegistry(List.of()), new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        assertTrue(got.get(got.size() - 1) instanceof AgentEvent.Finished);
        assertEquals(2, ((FailingOnce) retry.unwrap()).calls.get());
    }

    @Test
    void maxTurnsEmitsFailed() {
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                new AlwaysToolClient(), new InMemorySkillRegistry(List.of()), new MemStore(),
                new AllowAllSkillGuard(), List.of(new LoggingAgentEventListener(false)),
                "sys", 2, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        // Should contain a MAX_TURNS Failed event
        boolean hasMaxTurns = got.stream().anyMatch(e ->
                e instanceof AgentEvent.Failed f && f.reason().equals("MAX_TURNS"));
        assertTrue(hasMaxTurns, "expected MAX_TURNS failure in events: " + got);
        // Should also emit a Finished with partial answer (lastContent)
        boolean hasPartial = got.stream().anyMatch(e ->
                e instanceof AgentEvent.Finished f && f.finalAnswer().equals("more"));
        assertTrue(hasPartial, "expected Finished with partial answer 'more' in events: " + got);
    }

    @Test
    void retryExhaustsAndRethrows() {
        RetryableLlmClient retry = new RetryableLlmClient(new AlwaysFailingClient(), 3, 1L);
        AlwaysFailingClient inner = (AlwaysFailingClient) retry.unwrap();
        RuntimeException ex = assertThrows(RuntimeException.class, () ->
                retry.call("sys", List.of(), "hi", List.of()));
        assertEquals("permanent", ex.getMessage());
        assertEquals(3, inner.calls.get());
    }
}
