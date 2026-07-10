package io.nova.agent.session;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SessionActiveSkillsTest {

    @Test
    void newSessionHasNoActiveSkills() {
        Session s = new Session("id", List.of(), 100);
        assertTrue(s.activeSkills().isEmpty());
    }

    @Test
    void activateAddsAndDeduplicates() {
        Session s = new Session("id", List.of(), 100);
        assertTrue(s.activateSkill("refund-flow"));
        assertFalse(s.activateSkill("refund-flow"));
        assertTrue(s.activateSkill("triage"));
        assertEquals(List.of("refund-flow", "triage"), s.activeSkills());
    }

    @Test
    void activeSkillsViewIsUnmodifiable() {
        Session s = new Session("id", List.of(), 100);
        s.activateSkill("x");
        assertThrows(UnsupportedOperationException.class, () -> s.activeSkills().add("y"));
    }
}
