package io.nova.agent.session;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SessionTest {

    @Test
    void appendsAndTrimsToWindow() {
        Session s = new Session("sid", new java.util.ArrayList<>(), 3);
        s.add(new Message(Role.USER, "1"));
        s.add(new Message(Role.USER, "2"));
        s.add(new Message(Role.USER, "3"));
        s.add(new Message(Role.USER, "4"));
        assertEquals(3, s.messages().size());
        assertEquals("2", s.messages().get(0).content());
    }
}
