package io.nova.agent.spi;

import io.nova.agent.event.AgentContext;
import io.nova.agent.skill.SkillDeniedException;
import io.nova.agent.skill.SkillDescriptor;

import java.util.Collection;
import java.util.Map;

public interface SkillGuard {
    Collection<SkillDescriptor> visibleSkills(AgentContext ctx, Collection<SkillDescriptor> all);
    void checkInvoke(SkillDescriptor skill, Map<String, Object> args, AgentContext ctx) throws SkillDeniedException;
}
