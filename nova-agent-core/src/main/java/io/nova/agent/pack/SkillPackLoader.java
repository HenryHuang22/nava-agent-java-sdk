package io.nova.agent.pack;

import io.nova.agent.skill.SkillRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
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
 *       {@code SKILL.md} resources are discovered via {@link ClassLoader#getResources(String)}
 *       — see {@link #findClasspathSkillMds}.</li>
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

    public SkillPackLoader(List<String> paths, SkillManifestParser parser,
                           SkillPackValidator validator, SkillRegistry atomicRegistry) {
        this.paths = paths == null ? List.of() : List.copyOf(paths);
        this.parser = parser;
        this.validator = validator;
        this.atomicRegistry = atomicRegistry;
    }

    public List<SkillPack> loadAll() {
        Map<String, SkillPack> byName = new LinkedHashMap<>();
        for (String p : paths) {
            for (SkillPack pack : loadFromPath(p)) {
                SkillPack prior = byName.put(pack.manifest().name(), pack);
                if (prior != null) {
                    log.warn("skill pack '{}' from {} overrides earlier pack from {}",
                            pack.manifest().name(), pack.source(), prior.source());
                }
                validator.validate(pack, atomicRegistry);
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
                out.add(parseWithNameFallback(content, refs, skillMd, dir.getFileName().toString()));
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
            for (URL skillMdUrl : findClasspathSkillMds(normalized)) {
                try (var is = skillMdUrl.openStream()) {
                    String content = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    // For classpath resources, treat the URL path segment right before /SKILL.md as
                    // the directory name; references/ discovery under classpath is best-effort
                    // (empty in the default implementation).
                    String urlPath = skillMdUrl.getPath();
                    int lastSlash = urlPath.lastIndexOf('/');
                    int prevSlash = urlPath.lastIndexOf('/', lastSlash - 1);
                    String dirName = urlPath.substring(prevSlash + 1, lastSlash);
                    out.add(parseWithNameFallback(content, Map.of(),
                            Path.of(skillMdUrl.toString()), dirName));
                }
            }
        } catch (IOException e) {
            throw new SkillManifestException("failed scanning classpath " + prefix + ": " + e.getMessage(), e);
        }
        return out;
    }

    /**
     * Discovery of classpath SKILL.md files. This intentionally simple implementation assumes
     * that skill packs are packaged so each pack has a well-known resource at
     * {@code <prefix>/<packName>/SKILL.md}. Consumers list pack names via a companion
     * {@code <prefix>/index} resource (one pack name per line) — this avoids depending on
     * Spring's classpath scanner from within core. If no {@code index} file is present, returns
     * an empty list (nothing to load from classpath; the file: path is the primary source).
     */
    private List<URL> findClasspathSkillMds(String prefix) throws IOException {
        List<URL> out = new ArrayList<>();
        Enumeration<URL> indexes = getClass().getClassLoader().getResources(prefix + "index");
        while (indexes.hasMoreElements()) {
            URL index = indexes.nextElement();
            try (var reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(index.openStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    URL packUrl = getClass().getClassLoader().getResource(prefix + line + "/SKILL.md");
                    if (packUrl != null) out.add(packUrl);
                }
            }
        }
        return out;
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

    private SkillPack parseWithNameFallback(String content, Map<String, String> refs, Path source, String dirName) {
        SkillPack raw = parser.parse(content, refs, source);
        SkillManifest m = raw.manifest();
        String name = (m.name() == null || m.name().isBlank()) ? dirName : m.name();
        SkillManifest resolved = new SkillManifest(name, m.description(), m.whenToUse(), m.uses(), m.examples());
        return new SkillPack(resolved, raw.body(), raw.references(), raw.source());
    }
}
