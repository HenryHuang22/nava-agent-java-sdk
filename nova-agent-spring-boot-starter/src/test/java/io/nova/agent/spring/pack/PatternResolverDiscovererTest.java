package io.nova.agent.spring.pack;

import io.nova.agent.pack.ClasspathSkillMdDiscoverer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that the Spring-backed classpath discoverer picks up SKILL.md files without
 * requiring an {@code index} file, and inlines {@code references/} contents from the
 * classpath. Fixture lives at {@code src/test/resources/META-INF/skills-under-test/foo/}
 * — that path is intentionally distinct from {@code META-INF/skills/} so it does not
 * collide with anything a real user might ship.
 */
class PatternResolverDiscovererTest {

    @Test
    void discoversSkillMdAndReferencesWithoutIndexFile() throws Exception {
        PatternResolverDiscoverer disc = new PatternResolverDiscoverer();
        List<ClasspathSkillMdDiscoverer.DiscoveredPack> found =
                disc.discover("META-INF/skills-under-test/");

        assertThat(found).hasSize(1);
        ClasspathSkillMdDiscoverer.DiscoveredPack pack = found.get(0);
        assertThat(pack.name()).isEqualTo("foo");
        assertThat(pack.skillMdUrl().toString()).endsWith("META-INF/skills-under-test/foo/SKILL.md");
        assertThat(pack.references()).containsKey("policy.md");
        assertThat(pack.references().get("policy.md").trim()).isEqualTo("POLICY_TEXT");
    }
}
