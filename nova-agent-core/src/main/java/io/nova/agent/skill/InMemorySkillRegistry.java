package io.nova.agent.skill;

import java.util.*;
import java.util.function.Predicate;

public class InMemorySkillRegistry implements SkillRegistry {
    private final Map<String, SkillDescriptor> byName;

    public InMemorySkillRegistry(Collection<SkillDescriptor> skills) {
        Map<String, SkillDescriptor> map = new LinkedHashMap<>();
        for (SkillDescriptor d : skills) {
            if (map.containsKey(d.name()))
                throw new IllegalStateException("Duplicate skill name: " + d.name()
                        + " (from " + map.get(d.name()).invoker().method() + " and " + d.invoker().method() + ")");
            map.put(d.name(), d);
        }
        this.byName = Collections.unmodifiableMap(map);
    }

    @Override public Collection<SkillDescriptor> all() { return byName.values(); }
    @Override public Optional<SkillDescriptor> find(String name) { return Optional.ofNullable(byName.get(name)); }
    @Override public Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> p) {
        return byName.values().stream().filter(p).toList();
    }
}
