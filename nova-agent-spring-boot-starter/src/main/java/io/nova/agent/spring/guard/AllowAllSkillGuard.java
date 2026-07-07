package io.nova.agent.spring.guard;

import io.nova.agent.event.AgentContext;
import io.nova.agent.spi.SkillGuard;
import io.nova.agent.skill.SkillDescriptor;

import java.util.Collection;
import java.util.Map;

public class AllowAllSkillGuard implements SkillGuard {
    @Override
    public Collection<SkillDescriptor> visibleSkills(AgentContext ctx, Collection<SkillDescriptor> all) {
        return all;
    }
    @Override
    public void checkInvoke(SkillDescriptor skill, Map<String, Object> args, AgentContext ctx) {
        // no-op: implement SkillGuard to add authorization
    }
}
