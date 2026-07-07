package io.nova.agent.spring.guard;

import io.nova.agent.event.AgentContext;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillDeniedException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AllowAllSkillGuardTest {

    @Test
    void returnsAllSkillsAndNeverDenies() {
        AllowAllSkillGuard guard = new AllowAllSkillGuard();
        var ctx = new AgentContext("sid", Map.of());
        var all = List.<SkillDescriptor>of();
        assertSame(all, guard.visibleSkills(ctx, all));
        assertDoesNotThrow(() -> guard.checkInvoke(null, Map.of(), ctx));
    }
}
