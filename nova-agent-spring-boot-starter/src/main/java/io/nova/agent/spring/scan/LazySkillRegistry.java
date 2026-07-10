package io.nova.agent.spring.scan;

import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * A {@link SkillRegistry} that reads the live descriptor set from {@link SkillBeanPostProcessor}
 * on every call, instead of snapshotting at construction time.
 *
 * <p>This fixes a bean-ordering issue: {@code novaSkillRegistry} is created during singleton
 * pre-instantiation, but {@code @AgentSkill} beans may not have been post-processed yet at that
 * point — so an eager {@code InMemorySkillRegistry(scanner.getDescriptors())} snapshot would be
 * incomplete forever. A lazy registry re-reads the scanner on each access, so by the time the
 * executor (or a {@code uses} validator) consults it — after context refresh — it sees every
 * registered skill.
 */
public class LazySkillRegistry implements SkillRegistry {

    private final SkillBeanPostProcessor scanner;

    public LazySkillRegistry(SkillBeanPostProcessor scanner) {
        this.scanner = scanner;
    }

    private Collection<SkillDescriptor> snapshot() {
        return scanner.getDescriptors();
    }

    @Override
    public Collection<SkillDescriptor> all() {
        return snapshot();
    }

    @Override
    public Optional<SkillDescriptor> find(String name) {
        for (SkillDescriptor d : snapshot()) {
            if (d.name().equals(name)) return Optional.of(d);
        }
        return Optional.empty();
    }

    @Override
    public Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> predicate) {
        return snapshot().stream().filter(predicate).toList();
    }
}
