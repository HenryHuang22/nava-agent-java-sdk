package io.nova.agent.pack;

import io.nova.agent.skill.SkillRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/**
 * Scans configured paths for skill packs. A path is either:
 * <ul>
 *   <li>{@code file:<absPath>} — a filesystem directory scanned recursively for {@code SKILL.md} files.</li>
 *   <li>{@code classpath:<prefix>} — a classpath prefix (e.g. {@code META-INF/skills/}) whose
 *       {@code SKILL.md} resources are located by the {@link ClasspathSkillMdDiscoverer}. The
 *       Spring starter wires a {@code PathMatchingResourcePatternResolver}-backed discoverer;
 *       core users fall back to {@link IndexFileDiscoverer}.</li>
 * </ul>
 * Ordering: paths earlier in the list are loaded first; a later path with a same-name pack
 * OVERRIDES the earlier one with a WARN log. Validation runs on each accepted pack and any
 * failure short-circuits {@link #loadAll()} with the same exception.
 */
public class SkillPackLoader {

    private static final Logger log = LoggerFactory.getLogger(SkillPackLoader.class);
    private static final String SKILL_FILE = "SKILL.md";

    private final List<String> paths;
    private final SkillManifestParser parser;
    private final SkillPackValidator validator;
    private final SkillRegistry atomicRegistry;
    private final ClasspathSkillMdDiscoverer discoverer;

    public SkillPackLoader(List<String> paths, SkillManifestParser parser,
                           SkillPackValidator validator, SkillRegistry atomicRegistry) {
        this(paths, parser, validator, atomicRegistry, new IndexFileDiscoverer());
    }

    public SkillPackLoader(List<String> paths, SkillManifestParser parser,
                           SkillPackValidator validator, SkillRegistry atomicRegistry,
                           ClasspathSkillMdDiscoverer discoverer) {
        this.paths = paths == null ? List.of() : List.copyOf(paths);
        this.parser = parser;
        this.validator = validator;
        this.atomicRegistry = atomicRegistry;
        this.discoverer = discoverer == null ? new IndexFileDiscoverer() : discoverer;
    }

    public List<SkillPack> loadAll() {
        return loadAll(true);
    }

    /**
     * Load and (optionally) validate packs. When {@code validateUses} is {@code false}, only
     * structural validation runs — used by the auto-configured {@code novaSkillPackRegistry},
     * which defers {@code uses} validation to a {@code SmartInitializingSingleton} that runs
     * after all {@code @AgentSkill} beans are post-processed (the atomic registry is incomplete
     * during bean construction).
     */
    public List<SkillPack> loadAll(boolean validateUses) {
        Map<String, SkillPack> byName = new LinkedHashMap<>();
        for (String p : paths) {
            for (SkillPack pack : loadFromPath(p)) {
                if (validateUses) {
                    validator.validate(pack, atomicRegistry);
                } else {
                    validator.validateStructure(pack);
                }
                SkillPack prior = byName.put(pack.manifest().name(), pack);
                if (prior != null) {
                    log.warn("skill pack '{}' from {} overrides earlier pack from {}",
                            pack.manifest().name(), pack.source(), prior.source());
                }
            }
        }
        return List.copyOf(byName.values());
    }

    private List<SkillPack> loadFromPath(String path) {
        if (path.startsWith("file:")) return loadFilesystem(Path.of(path.substring("file:".length())));
        if (path.startsWith("classpath:")) return loadClasspath(path.substring("classpath:".length()));
        throw new SkillManifestException("unsupported skill path scheme: " + path
                + " (must start with file: or classpath:)");
    }

    private List<SkillPack> loadFilesystem(Path root) {
        if (!Files.isDirectory(root)) return List.of();
        List<SkillPack> out = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root)) {
            for (Path skillMd : (Iterable<Path>) stream.filter(p -> p.getFileName().toString().equals(SKILL_FILE))::iterator) {
                Path dir = skillMd.getParent();
                String content = Files.readString(skillMd, StandardCharsets.UTF_8);
                Map<String, String> refs = loadReferences(dir.resolve("references"));
                out.add(parseWithNameFallback(content, refs, skillMd.toUri(), dir.getFileName().toString()));
            }
        } catch (IOException e) {
            throw new SkillManifestException("failed scanning " + root + ": " + e.getMessage(), e);
        }
        return out;
    }

    private List<SkillPack> loadClasspath(String prefix) {
        String normalized = prefix.endsWith("/") ? prefix : prefix + "/";
        List<SkillPack> out = new ArrayList<>();
        try {
            for (ClasspathSkillMdDiscoverer.DiscoveredPack found : discoverer.discover(normalized)) {
                URL skillMdUrl = found.skillMdUrl();
                try (var is = skillMdUrl.openStream()) {
                    String content = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    out.add(parseWithNameFallback(content,
                            found.references() == null ? Map.of() : found.references(),
                            toUri(skillMdUrl), found.name()));
                }
            }
        } catch (IOException e) {
            throw new SkillManifestException("failed scanning classpath " + prefix + ": " + e.getMessage(), e);
        }
        return out;
    }

    /**
     * Converts a classpath {@link URL} to a {@link URI} without going through {@link Path#of},
     * which chokes on jar/nested-URL schemes on Windows. Falls back to opaque URI construction
     * if the URL's own {@code toURI()} throws (some jar-nested URLs have illegal characters that
     * a strict URI parser rejects).
     */
    private static URI toUri(URL url) {
        try {
            return url.toURI();
        } catch (URISyntaxException e) {
            return URI.create(url.toString().replace(" ", "%20"));
        }
    }

    private Map<String, String> loadReferences(Path refsDir) throws IOException {
        if (!Files.isDirectory(refsDir)) return Map.of();
        Map<String, String> out = new LinkedHashMap<>();
        try (Stream<Path> stream = Files.walk(refsDir)) {
            for (Path f : (Iterable<Path>) stream.filter(Files::isRegularFile)::iterator) {
                String rel = refsDir.relativize(f).toString().replace('\\', '/');
                out.put(rel, Files.readString(f, StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    private SkillPack parseWithNameFallback(String content, Map<String, String> refs, URI source, String dirName) {
        SkillPack raw = parser.parse(content, refs, source);
        SkillManifest m = raw.manifest();
        String name = (m.name() == null || m.name().isBlank()) ? dirName : m.name();
        SkillManifest resolved = new SkillManifest(name, m.description(), m.whenToUse(), m.uses(), m.examples());
        return new SkillPack(resolved, raw.body(), raw.references(), raw.source());
    }
}
