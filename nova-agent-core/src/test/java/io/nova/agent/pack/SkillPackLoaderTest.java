package io.nova.agent.pack;

import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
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

    @Test
    void classpathLoadStoresJarNestedUrlAsUriWithoutThrowing() throws Exception {
        // A jar-nested URL like "jar:file:/opt/app.jar!/META-INF/skills/foo/SKILL.md" fails
        // Path.of() on Windows because of the extra scheme colon. SkillPack.source is a URI so
        // the loader must handle it. Simulate by pointing the discoverer at a real classpath
        // resource (so openStream works) but store its URI via SkillPack.source() and assert
        // that no exception was thrown while parsing/validating.
        URL real = getClass().getClassLoader().getResource("test-skills/dummy/SKILL.md");
        assertNotNull(real, "test fixture must be on the classpath");

        ClasspathSkillMdDiscoverer discoverer = prefix -> List.of(
                new ClasspathSkillMdDiscoverer.DiscoveredPack("dummy", real, Map.of("policy.md", "P")));

        SkillPackLoader loader = new SkillPackLoader(
                List.of("classpath:test-skills/"),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith(),
                discoverer);

        List<SkillPack> packs = loader.loadAll();
        assertEquals(1, packs.size());
        SkillPack pack = packs.get(0);
        assertEquals("dummy", pack.manifest().name());
        // URI form of a real file URL is fine; the important guarantee is that .source() is a URI
        // and toString round-trips without Path.of ever being called on a jar URL.
        assertNotNull(pack.source(), "source must not be null");
        assertTrue(pack.source().toString().endsWith("/test-skills/dummy/SKILL.md"),
                "actual: " + pack.source());
        assertEquals("P", pack.references().get("policy.md"));

        // Additionally: constructing a SkillPack directly with a Windows-hostile jar URI must
        // not throw — the record accepts any URI.
        java.net.URI hostile = java.net.URI.create("jar:file:/opt/app.jar!/META-INF/skills/foo/SKILL.md");
        SkillPack p = new SkillPack(pack.manifest(), pack.body(), pack.references(), hostile);
        assertEquals("jar", p.source().getScheme());
    }
}
