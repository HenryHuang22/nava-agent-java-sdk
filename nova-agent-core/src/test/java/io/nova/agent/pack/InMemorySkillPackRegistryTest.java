package io.nova.agent.pack;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class InMemorySkillPackRegistryTest {

    private static SkillPack p(String name) {
        return new SkillPack(new SkillManifest(name, "d", "w", List.of(), List.of()), "b", Map.of(), Path.of("s"));
    }

    @Test
    void allReturnsInsertionOrder() {
        InMemorySkillPackRegistry r = new InMemorySkillPackRegistry(List.of(p("a"), p("b"), p("c")));
        assertIterableEquals(List.of("a", "b", "c"),
                r.all().stream().map(x -> x.manifest().name()).toList());
    }

    @Test
    void findByName() {
        InMemorySkillPackRegistry r = new InMemorySkillPackRegistry(List.of(p("refund"), p("triage")));
        assertTrue(r.find("refund").isPresent());
        assertTrue(r.find("missing").isEmpty());
    }
}
