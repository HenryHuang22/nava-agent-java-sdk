package io.nova.agent.pack;

import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class SkillPackValidatorTest {

    private final SkillPackValidator validator = new SkillPackValidator();
    private final SkillRegistry registryWith = registry("queryOrder", "refund");

    private static SkillRegistry registry(String... names) {
        List<SkillDescriptor> ds = new ArrayList<>();
        for (String n : names) ds.add(descriptor(n));
        return new SkillRegistry() {
            @Override public Collection<SkillDescriptor> all() { return ds; }
            @Override public Optional<SkillDescriptor> find(String name) {
                return ds.stream().filter(d -> d.name().equals(name)).findFirst();
            }
            @Override public Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> p) {
                return ds.stream().filter(p).toList();
            }
        };
    }

    private static SkillDescriptor descriptor(String name) {
        return new SkillDescriptor(name, "d", List.of(), null, 0L, null, null, List.of(), null);
    }

    private static SkillPack pack(String name, String desc, String when, List<String> uses) {
        return new SkillPack(new SkillManifest(name, desc, when, uses, List.of()), "body", Map.of(), URI.create("test:draft"));
    }

    @Test
    void acceptsCompleteManifestWithKnownUses() {
        validator.validate(pack("refund-flow", "d", "w", List.of("queryOrder", "refund")), registryWith);
    }

    @Test
    void acceptsMissingUses() {
        validator.validate(pack("refund-flow", "d", "w", List.of()), registryWith);
    }

    @Test
    void rejectsBlankName() {
        SkillManifestException ex = assertThrows(SkillManifestException.class,
                () -> validator.validate(pack("", "d", "w", List.of()), registryWith));
        assertTrue(ex.getMessage().contains("name"));
    }

    @Test
    void rejectsBlankDescription() {
        assertThrows(SkillManifestException.class,
                () -> validator.validate(pack("x", "  ", "w", List.of()), registryWith));
    }

    @Test
    void rejectsBlankWhenToUse() {
        assertThrows(SkillManifestException.class,
                () -> validator.validate(pack("x", "d", null, List.of()), registryWith));
    }

    @Test
    void rejectsUnknownUses() {
        SkillManifestException ex = assertThrows(SkillManifestException.class,
                () -> validator.validate(pack("x", "d", "w", List.of("queryOrder", "nonexistent")), registryWith));
        assertTrue(ex.getMessage().contains("nonexistent"));
        assertTrue(ex.getMessage().contains("x"));
    }
}
