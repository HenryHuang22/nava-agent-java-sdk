package io.nova.agent.spring.executor;

import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.ErrorPolicy;
import io.nova.agent.annotation.Param;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistrar;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.session.Message;
import io.nova.agent.session.Session;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolCallDto;
import io.nova.agent.spring.executor.llm.ToolSpec;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SpringAiAgentExecutorParallelTest {

    // Warm up JVM/Jackson/Reactor so the parallel-timing assertion below is not swamped by cold-start.
    @BeforeAll
    static void warmup() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new SlowBean(), SlowBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(new LlmResponse("warm", List.of(), 1, 1));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        exec.execute(AgentRequest.builder().sessionId("warm").prompt("w").build())
                .collectList().block(Duration.ofSeconds(5));
    }

    public static class SlowBean {
        final AtomicInteger calls = new AtomicInteger();
        @AgentSkill(description = "wait then echo")
        public String echo(@Param(description = "v") String v) throws InterruptedException {
            calls.incrementAndGet();
            Thread.sleep(300);
            return v;
        }
        @AgentSkill(description = "always fails fast", onError = ErrorPolicy.FAIL_FAST)
        public String boom() { throw new IllegalStateException("nope"); }
    }

    static class ScriptedClient implements LlmClient {
        final List<LlmResponse> replies; int i = 0;
        ScriptedClient(LlmResponse... r) { this.replies = List.of(r); }
        public LlmResponse call(String s, List<Message> h, String u, List<ToolSpec> t) {
            return replies.get(Math.min(i++, replies.size() - 1));
        }
    }
    static class MemStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    @Test
    void runsTwoToolCallsInParallel() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SlowBean bean = new SlowBean();
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(bean, SlowBean.class, gen, new ObjectMapper()));
        long start = System.currentTimeMillis();
        LlmClient client = new ScriptedClient(
                new LlmResponse("", List.of(
                        new ToolCallDto("1", "echo", Map.of("v", "a")),
                        new ToolCallDto("2", "echo", Map.of("v", "b"))), 5, 5),
                new LlmResponse("done", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        long elapsed = System.currentTimeMillis() - start;
        // Serial would be 600ms; parallel completes near 300ms + pool overhead.
        // Cap at 500ms — well below the serial floor and stable under CI/GC noise.
        assertTrue(elapsed < 500, "two 300ms calls should run in parallel, took " + elapsed + "ms");
        assertEquals(2, bean.calls.get());
    }

    @Test
    void failFastAbortsImmediately() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new SlowBean(), SlowBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("", List.of(new ToolCallDto("1", "boom", Map.of())), 5, 5),
                new LlmResponse("should-not-happen", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        assertTrue(got.get(got.size() - 1) instanceof AgentEvent.Failed);
    }

    @Test
    void failFastAtIndex1UsesCorrectSkillName() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new SlowBean(), SlowBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("", List.of(
                        new ToolCallDto("1", "echo", Map.of("v", "a")),
                        new ToolCallDto("2", "boom", Map.of())), 5, 5),
                new LlmResponse("should-not-happen", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        AgentEvent.Failed failed = (AgentEvent.Failed) got.get(got.size() - 1);
        org.junit.jupiter.api.Assertions.assertEquals("FAIL_FAST:boom", failed.reason());
    }
}
