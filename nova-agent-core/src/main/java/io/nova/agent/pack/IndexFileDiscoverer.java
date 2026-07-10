package io.nova.agent.pack;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;

/**
 * Fallback {@link ClasspathSkillMdDiscoverer} used when the Spring-backed scanner isn't wired in
 * (e.g. plain unit-tests, non-Spring embeddings). Looks for a companion {@code <prefix>index}
 * resource — one pack name per line — and resolves each entry as {@code <prefix><name>/SKILL.md}.
 *
 * <p>References are NOT discovered here: enumerating {@code references/} directory contents
 * from a jar without a full classpath scanner is fragile, so this implementation always returns
 * empty references and logs at DEBUG that references discovery requires the Spring-backed
 * discoverer. Filesystem packs and Spring-based classpath discovery are the supported ways to
 * ship references.
 */
public class IndexFileDiscoverer implements ClasspathSkillMdDiscoverer {

    private static final Logger log = LoggerFactory.getLogger(IndexFileDiscoverer.class);

    private final ClassLoader classLoader;

    public IndexFileDiscoverer() { this(IndexFileDiscoverer.class.getClassLoader()); }

    public IndexFileDiscoverer(ClassLoader classLoader) { this.classLoader = classLoader; }

    @Override
    public List<DiscoveredPack> discover(String prefix) throws IOException {
        List<DiscoveredPack> out = new ArrayList<>();
        Enumeration<URL> indexes = classLoader.getResources(prefix + "index");
        while (indexes.hasMoreElements()) {
            URL index = indexes.nextElement();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(index.openStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    URL packUrl = classLoader.getResource(prefix + line + "/SKILL.md");
                    if (packUrl != null) {
                        out.add(new DiscoveredPack(line, packUrl, Map.of()));
                    }
                }
            }
        }
        if (!out.isEmpty()) {
            log.debug("IndexFileDiscoverer: references/ inlining is disabled — use the Spring-backed "
                    + "PatternResolverDiscoverer to auto-inline references from classpath packs");
        }
        return out;
    }
}
