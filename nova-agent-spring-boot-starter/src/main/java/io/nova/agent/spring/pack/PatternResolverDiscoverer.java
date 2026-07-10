package io.nova.agent.spring.pack;

import io.nova.agent.pack.ClasspathSkillMdDiscoverer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring-backed {@link ClasspathSkillMdDiscoverer}. Auto-discovers every
 * {@code <prefix>*&#42;/SKILL.md} on the classpath (including jar-nested resources) and inlines
 * each pack's sibling {@code references/} tree into the returned map.
 *
 * <p>Lives in the starter module because {@link PathMatchingResourcePatternResolver} is a
 * spring-core class — {@code nova-agent-core} intentionally stays Spring-free.
 */
public class PatternResolverDiscoverer implements ClasspathSkillMdDiscoverer {

    private static final Logger log = LoggerFactory.getLogger(PatternResolverDiscoverer.class);
    private static final String SKILL_FILE = "SKILL.md";

    private final PathMatchingResourcePatternResolver resolver;

    public PatternResolverDiscoverer() {
        this(new PathMatchingResourcePatternResolver());
    }

    public PatternResolverDiscoverer(PathMatchingResourcePatternResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    public List<DiscoveredPack> discover(String prefix) throws IOException {
        String normalized = prefix.endsWith("/") ? prefix : prefix + "/";
        // classpath*: picks up matching resources from every classloader entry (including nested jars).
        Resource[] skillMds = resolver.getResources("classpath*:" + normalized + "**/" + SKILL_FILE);
        List<DiscoveredPack> out = new ArrayList<>();
        for (Resource r : skillMds) {
            if (!r.isReadable()) continue;
            URL url = r.getURL();
            String urlStr = url.toString();
            int skillIdx = urlStr.lastIndexOf("/" + SKILL_FILE);
            if (skillIdx < 0) continue;
            int prevSlash = urlStr.lastIndexOf('/', skillIdx - 1);
            if (prevSlash < 0) continue;
            String name = urlStr.substring(prevSlash + 1, skillIdx);
            // Pack directory URL (without SKILL.md) — used as the base for references discovery.
            String packBase = urlStr.substring(0, skillIdx + 1); // ends with '/'
            Map<String, String> refs = loadReferences(packBase);
            out.add(new DiscoveredPack(name, url, refs));
        }
        return out;
    }

    /**
     * Enumerates all files under {@code <packBase>references/} and returns them keyed by their
     * relative path (posix-style). Empty map if the pack ships no references directory.
     */
    private Map<String, String> loadReferences(String packBaseUrl) throws IOException {
        String refsPrefix = packBaseUrl + "references/";
        Resource[] found;
        try {
            found = resolver.getResources(refsPrefix + "**");
        } catch (IOException e) {
            // No references directory is fine — treat as empty.
            log.debug("no references/ under {}: {}", packBaseUrl, e.getMessage());
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Resource r : found) {
            if (!r.isReadable()) continue;
            String urlStr = r.getURL().toString();
            int idx = urlStr.indexOf("/references/");
            if (idx < 0) continue;
            String rel = urlStr.substring(idx + "/references/".length());
            if (rel.isEmpty() || rel.endsWith("/")) continue; // skip the directory itself
            try (var is = r.getInputStream()) {
                out.put(rel, new String(is.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return out;
    }
}
