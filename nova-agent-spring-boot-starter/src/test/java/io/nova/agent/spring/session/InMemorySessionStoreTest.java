package io.nova.agent.spring.session;

import io.nova.agent.session.Message;
import io.nova.agent.session.Role;
import io.nova.agent.session.Session;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class InMemorySessionStoreTest {

    @Test
    void loadsEmptyWhenAbsent() {
        InMemorySessionStore store = new InMemorySessionStore(50, Duration.ofMinutes(30));
        Session s = store.load("missing");
        assertEquals("missing", s.id());
        assertTrue(s.messages().isEmpty());
    }

    @Test
    void roundTripsMessages() {
        InMemorySessionStore store = new InMemorySessionStore(50, Duration.ofMinutes(30));
        Session s = store.load("sid");
        s.add(new Message(Role.USER, "hello"));
        store.save(s);
        Session reloaded = store.load("sid");
        assertEquals(1, reloaded.messages().size());
        assertEquals("hello", reloaded.messages().get(0).content());
    }

    @Test
    void deleteRemovesSession() {
        InMemorySessionStore store = new InMemorySessionStore(50, Duration.ofMinutes(30));
        Session s = store.load("sid");
        s.add(new Message(Role.USER, "x"));
        store.save(s);
        store.delete("sid");
        assertTrue(store.load("sid").messages().isEmpty());
    }
}
