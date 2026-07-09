package io.nova.agent.pack;

import java.util.*;

public class InMemorySkillPackRegistry implements SkillPackRegistry {
    private final Map<String, SkillPack> byName;

    public InMemorySkillPackRegistry(Collection<SkillPack> packs) {
        Map<String, SkillPack> map = new LinkedHashMap<>();
        for (SkillPack p : packs) map.put(p.manifest().name(), p);
        this.byName = Collections.unmodifiableMap(map);
    }

    @Override public Collection<SkillPack> all() { return byName.values(); }
    @Override public Optional<SkillPack> find(String name) { return Optional.ofNullable(byName.get(name)); }
}
