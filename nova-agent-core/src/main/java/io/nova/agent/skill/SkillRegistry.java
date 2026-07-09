package io.nova.agent.skill;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Predicate;

public interface SkillRegistry {
    Collection<SkillDescriptor> all();
    Optional<SkillDescriptor> find(String name);
    Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> predicate);

    /**
     * Hook for future hot-reload of skill packs / dynamic skill sources. Default implementations
     * (e.g. {@link InMemorySkillRegistry}) throw — a mutable subclass overrides.
     */
    default void register(SkillDescriptor descriptor) {
        throw new UnsupportedOperationException("registry is immutable");
    }

    default void unregister(String name) {
        throw new UnsupportedOperationException("registry is immutable");
    }
}
