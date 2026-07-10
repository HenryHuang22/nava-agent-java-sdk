package io.nova.agent.pack;

import java.util.Collection;
import java.util.Optional;

public interface SkillPackRegistry {
    Collection<SkillPack> all();
    Optional<SkillPack> find(String name);
}
