package io.nova.agent.skill;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Predicate;

public interface SkillRegistry {
    Collection<SkillDescriptor> all();
    Optional<SkillDescriptor> find(String name);
    Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> predicate);
}
