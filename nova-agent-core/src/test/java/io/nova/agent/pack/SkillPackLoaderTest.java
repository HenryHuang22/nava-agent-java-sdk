package io.nova.agent.pack;

import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class SkillPackLoaderTest {

    private static SkillRegistry registryWith(String... names) {
        List<SkillDescriptor> ds = new ArrayList<>();
        for (String n : names) ds.add(new SkillDescriptor(n, "d", List.of(), null, 0L, null, null, List.of(), null));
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

    private static void writePack(Path root, String name, String content) throws Exception {
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"), content);
    }

    @Test
    void loadsPacksFromFilesystem(@TempDir Path tmp) throws Exception {
        writePack(tmp, "refund-flow", """
                ---
                name: refund-flow
                description: d
                when-to-use: w
                uses: [queryOrder]
                ---
                body
                """);
        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmp.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith("queryOrder"));

        List<SkillPack> packs = loader.loadAll();
        assertEquals(1, packs.size());
        assertEquals("refund-flow", packs.get(0).manifest().name());
    }

    @Test
    void picksUpReferences(@TempDir Path tmp) throws Exception {
        writePack(tmp, "refund-flow", "---\nname: r\ndescription: d\nwhen-to-use: w\n---\nbody\n");
        Path refs = tmp.resolve("refund-flow").resolve("references");
        Files.createDirectories(refs);
        Files.writeString(refs.resolve("policy.md"), "POLICY");

        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmp.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith());
        List<SkillPack> packs = loader.loadAll();
        assertEquals("POLICY", packs.get(0).references().get("policy.md"));
    }

    @Test
    void laterPathOverridesEarlierSameName(@TempDir Path tmpA, @TempDir Path tmpB) throws Exception {
        writePack(tmpA, "dup", "---\nname: dup\ndescription: FROM_A\nwhen-to-use: w\n---\n");
        writePack(tmpB, "dup", "---\nname: dup\ndescription: FROM_B\nwhen-to-use: w\n---\n");
        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmpA.toAbsolutePath(), "file:" + tmpB.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith());
        List<SkillPack> packs = loader.loadAll();
        assertEquals(1, packs.size());
        assertEquals("FROM_B", packs.get(0).manifest().description());
    }

    @Test
    void nameFallbackToDirectoryName(@TempDir Path tmp) throws Exception {
        Path dir = tmp.resolve("guessed-name");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"),
                "---\ndescription: d\nwhen-to-use: w\n---\nbody\n");
        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmp.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith());
        List<SkillPack> packs = loader.loadAll();
        assertEquals("guessed-name", packs.get(0).manifest().name());
    }

    @Test
    void invalidUsesFailsFastAtBoot(@TempDir Path tmp) throws Exception {
        writePack(tmp, "bad", """
                ---
                name: bad
                description: d
                when-to-use: w
                uses: [nonexistent]
                ---
                """);
        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmp.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith());
        assertThrows(SkillManifestException.class, loader::loadAll);
    }
}
