package io.nova.agent.service;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.session.Message;
import io.nova.agent.session.Role;
import io.nova.agent.session.Session;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DefaultAgentServiceTest {

    static class StubExecutor implements AgentExecutor {
        public Flux<AgentEvent> execute(AgentRequest req) {
            return Flux.just(
                    new AgentEvent.TokenDelta("Hello"),
                    new AgentEvent.Finished("Hello", 1, new TokenUsage(1, 1)));
        }
    }

    static class StubStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    @Test
    void streamEmitsEventsAndPersistsSession() {
        StubStore store = new StubStore();
        DefaultAgentService svc = new DefaultAgentService(new StubExecutor(), store);
        List<AgentEvent> got = svc.streamChat("sid", "hi")
                .collectList().block(Duration.ofSeconds(2));
        assertNotNull(got);
        assertEquals(2, got.size());
        assertTrue(got.get(1) instanceof AgentEvent.Finished);
        assertEquals(1, store.load("sid").messages().size());
        assertEquals(Role.USER, store.load("sid").messages().get(0).role());
    }

    @Test
    void chatReducesToResponse() {
        DefaultAgentService svc = new DefaultAgentService(new StubExecutor(), new StubStore());
        ChatResponse r = svc.chat("sid", "hi");
        assertEquals("Hello", r.answer());
        assertEquals(1, r.turns());
    }
}
