package io.nova.agent.spring.executor;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import io.nova.agent.annotation.AgentSkill;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpringAiAgentExecutorContextPropagationTest {

    /** Test-only thread-local read by the skill, set on the calling (request) thread. */
    static final ThreadLocal<String> USER = new ThreadLocal<>();
    private static final String KEY = "nova.test.user";

    @AfterEach
    void cleanup() {
        USER.remove();
        ContextRegistry.getInstance().removeThreadLocalAccessor(KEY);
    }

    public static class UserBean {
        @AgentSkill(description = "who is the current user")
        public String whoami() {
            return "user=" + USER.get();
        }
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

    private ThreadLocalAccessor<String> userAccessor() {
        return new ThreadLocalAccessor<>() {
            public Object key() { return KEY; }
            public String getValue() { return USER.get(); }
            public void setValue(String v) { USER.set(v); }
            public void setValue() { USER.remove(); }
        };
    }

    private SpringAiAgentExecutor newExecutor(boolean contextPropagation) {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new UserBean(), UserBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("let me check", List.of(new ToolCallDto("1", "whoami", Map.of())), 5, 5),
                new LlmResponse("done", List.of(), 5, 5));
        return new SpringAiAgentExecutor(client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L, contextPropagation);
    }

    private AgentEvent.ToolCallEnd firstToolCallEnd(List<AgentEvent> events) {
        return events.stream()
                .filter(e -> e instanceof AgentEvent.ToolCallEnd)
                .map(e -> (AgentEvent.ToolCallEnd) e)
                .findFirst().orElseThrow();
    }

    @Test
    void threadLocalFromCallingThreadIsVisibleInSkillWhenEnabled() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(userAccessor());
        USER.set("user-42");

        SpringAiAgentExecutor exec = newExecutor(true);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("who").build())
                .collectList().block(Duration.ofSeconds(2));

        AgentEvent.ToolCallEnd tce = firstToolCallEnd(got);
        assertEquals("user=user-42", tce.result());
    }

    @Test
    void threadLocalNotVisibleWhenDisabled() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(userAccessor());
        USER.set("user-42");

        SpringAiAgentExecutor exec = newExecutor(false);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("who").build())
                .collectList().block(Duration.ofSeconds(2));

        AgentEvent.ToolCallEnd tce = firstToolCallEnd(got);
        assertEquals("user=null", tce.result());
    }

    @Test
    void contextPropagationFlagReadableViaPackagePrivateSeam() {
        assertTrue(newExecutor(true).contextPropagation());
    }
}
