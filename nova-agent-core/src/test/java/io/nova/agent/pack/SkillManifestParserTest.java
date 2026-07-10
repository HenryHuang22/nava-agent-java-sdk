package io.nova.agent.pack;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SkillManifestParserTest {

    private final SkillManifestParser parser = new SkillManifestParser();

    @Test
    void parsesFullManifestAndBody() {
        String src = """
                ---
                name: refund-flow
                description: 处理订单退款流程
                when-to-use: 用户提到"退款"，且带订单号
                uses: [queryOrder, refund]
                examples:
                  - "帮我退单 A123"
                ---
                # 退款流程
                Step 1 ...
                """;
        SkillPack pack = parser.parse(src, Map.of(), URI.create("test:draft"));
        assertEquals("refund-flow", pack.manifest().name());
        assertEquals("处理订单退款流程", pack.manifest().description());
        assertEquals("用户提到\"退款\"，且带订单号", pack.manifest().whenToUse());
        assertEquals(List.of("queryOrder", "refund"), pack.manifest().uses());
        assertEquals(List.of("帮我退单 A123"), pack.manifest().examples());
        assertTrue(pack.body().startsWith("# 退款流程"));
    }

    @Test
    void parsesManifestWithoutOptionalFields() {
        String src = """
                ---
                name: minimal
                description: d
                when-to-use: w
                ---
                body
                """;
        SkillPack pack = parser.parse(src, Map.of(), URI.create("test:draft"));
        assertEquals("minimal", pack.manifest().name());
        assertNotNull(pack.manifest().uses());
        assertTrue(pack.manifest().uses().isEmpty());
        assertTrue(pack.manifest().examples().isEmpty());
    }

    @Test
    void rejectsMissingFrontmatter() {
        SkillManifestException ex = assertThrows(SkillManifestException.class,
                () -> parser.parse("# just a body\n", Map.of(), URI.create("test:draft")));
        assertTrue(ex.getMessage().toLowerCase().contains("frontmatter"));
    }

    @Test
    void rejectsMalformedYaml() {
        String src = "---\nname: [unclosed\n---\nbody\n";
        assertThrows(SkillManifestException.class,
                () -> parser.parse(src, Map.of(), URI.create("test:draft")));
    }

    @Test
    void carriesReferencesThrough() {
        String src = "---\nname: r\ndescription: d\nwhen-to-use: w\n---\nbody\n";
        SkillPack pack = parser.parse(src, Map.of("policy.md", "policy content"), URI.create("test:draft"));
        assertEquals("policy content", pack.references().get("policy.md"));
    }
}
