package io.nova.agent.pack;

import java.io.IOException;
import java.net.URL;
import java.util.List;
import java.util.Map;

/**
 * SPI for locating {@code SKILL.md} resources (and their sibling {@code references/} files) under
 * a classpath prefix. Isolated so that the classpath scan can be swapped for a real recursive
 * classpath walker (typically the Spring {@code PathMatchingResourcePatternResolver}-backed
 * implementation in the starter) without pulling Spring into {@code nova-agent-core}.
 *
 * <p>The default {@link IndexFileDiscoverer} keeps the classic behaviour (read an {@code index}
 * companion file listing pack names) so that non-Spring test setups still work.
 */
public interface ClasspathSkillMdDiscoverer {

    /**
     * Discovers skill packs under {@code prefix} (a classpath path ending with {@code /}). Each
     * discovered pack must expose its {@code SKILL.md} URL and any {@code references/} contents
     * (relative filename → text). Implementations that cannot cheaply read references may return
     * an empty map for that field — {@code SkillPackLoader} treats it as "no references".
     */
    List<DiscoveredPack> discover(String prefix) throws IOException;

    /**
     * One classpath-discovered pack ready to be handed to the parser.
     *
     * @param name          the pack directory name (derived from the URL path)
     * @param skillMdUrl    URL of the {@code SKILL.md} resource
     * @param references    relative filename → file contents (may be empty, never {@code null})
     */
    record DiscoveredPack(String name, URL skillMdUrl, Map<String, String> references) {}
}
