package io.nova.agent.spring.executor;

import io.nova.agent.annotation.AgentSkill;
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
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SpringAiAgentExecutorToolTest {

    public static class CalcBean {
        @AgentSkill(description = "add two numbers")
        public int add(@Param(description = "a") int a, @Param(description = "b") int b) { return a + b; }
    }

    static class ScriptedClient implements LlmClient {
        final List<LlmResponse> replies;
        int i = 0;
        ScriptedClient(LlmResponse... replies) { this.replies = List.of(replies); }
        public LlmResponse call(String sys, List<Message> history, String user, List<ToolSpec> tools) {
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
    void invokesSkillThenFinishes() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new CalcBean(), CalcBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("let me compute", List.of(new ToolCallDto("1", "add", Map.of("a", 2, "b", 3))), 5, 5),
                new LlmResponse("The sum is 5", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("2+3").build())
                .collectList().block(Duration.ofSeconds(2));
        AgentEvent.Finished f = (AgentEvent.Finished) got.get(got.size() - 1);
        assertEquals("The sum is 5", f.finalAnswer());
        assertEquals(2, f.turns());
        assertTrue(got.stream().anyMatch(e -> e instanceof AgentEvent.ToolCallEnd t && t.skillName().equals("add")));
    }

    @Test
    void skillExceptionIsReturnedToModel() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new CalcBean(), CalcBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("try", List.of(new ToolCallDto("1", "add", Map.of("a", "not-a-number", "b", 1))), 5, 5),
                new LlmResponse("sorry", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("x").build())
                .collectList().block(Duration.ofSeconds(2));
        AgentEvent.ToolCallEnd tce = got.stream()
                .filter(e -> e instanceof AgentEvent.ToolCallEnd)
                .map(e -> (AgentEvent.ToolCallEnd) e)
                .findFirst().orElseThrow();
        assertNotNull(tce.error());
        assertTrue(got.get(got.size() - 1) instanceof AgentEvent.Finished);
    }
}
