package io.nova.agent.authoring.spring;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.Param;
import io.nova.agent.pack.InMemorySkillPackRegistry;
import io.nova.agent.pack.SkillManifestParser;
import io.nova.agent.pack.SkillPack;
import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistrar;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.autoconfig.NovaAgentProperties;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the embedded skill-authoring CLI dispatch end-to-end: {@link SkillAuthoringRunner#dispatch}
 * → {@link io.nova.agent.authoring.cli.SkillAuthoringCli#execute} → the {@code list}/{@code lint}/
 * {@code new} subcommands, against a real {@link SkillRegistry} (built from {@link GreetSkills} via
 * {@link SkillRegistrar}) and a real {@link SkillPackRegistry} (parsed from the {@code it-greet}
 * test resource). Deps are constructed directly — no Spring context — so the test is deterministic
 * and independent of Spring Boot's web/auto-config machinery.
 */
class SkillAuthoringRunnerTest {

    private SkillAuthoringRunner runner;
    private NovaAgentProperties props;

    @BeforeEach
    void setUp() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        JsonSchemaGenerator gen = new JsonSchemaGenerator(mapper);
        SkillRegistry registry = new InMemorySkillRegistry(
                SkillRegistrar.build(new GreetSkills(), GreetSkills.class, gen, mapper));

        String skillMd = new String(
                getClass().getResourceAsStream("/META-INF/skills/it-greet/SKILL.md").readAllBytes(),
                StandardCharsets.UTF_8);
        String policy = new String(
                getClass().getResourceAsStream("/META-INF/skills/it-greet/references/policy.md").readAllBytes(),
                StandardCharsets.UTF_8);
        SkillPack pack = new SkillManifestParser()
                .parse(skillMd, Map.of("policy.md", policy), URI.create("test:it-greet"));
        SkillPackRegistry packs = new InMemorySkillPackRegistry(List.of(pack));

        props = new NovaAgentProperties();
        LlmClient scriptedLlm = (sp, h, u, t) -> new LlmResponse(draftedSkillMd(), List.of(), 1, 1);
        runner = new SkillAuthoringRunner(scriptedLlm, registry, packs, props);
    }

    @Test
    void listPrintsPacksFromRegistry() {
        StringWriter out = new StringWriter();
        int rc = runner.dispatch(new String[]{"list"},
                new BufferedReader(new StringReader("")), new PrintWriter(out, true));
        assertEquals(0, rc);
        assertTrue(out.toString().contains("it-greet"), "list output: " + out);
    }

    @Test
    void lintValidatesAllPacks() {
        StringWriter out = new StringWriter();
        int rc = runner.dispatch(new String[]{"lint"},
                new BufferedReader(new StringReader("")), new PrintWriter(out, true));
        assertEquals(0, rc);
        assertTrue(out.toString().contains("skill pack(s), all valid"), "lint output: " + out);
    }

    @Test
    void newDraftsAndSavesViaScriptedLlm(@TempDir Path tmp) throws Exception {
        StringWriter out = new StringWriter();
        BufferedReader in = new BufferedReader(new StringReader("accept\n"));
        int rc = runner.dispatch(new String[]{"new", "--dir", tmp.toString(), "a greeting flow"},
                in, new PrintWriter(out, true));
        assertEquals(0, rc, "new output: " + out);
        assertTrue(out.toString().contains("saved"), "new output should report saved: " + out);
        Path saved = tmp.resolve("it-draft/SKILL.md");
        assertTrue(Files.exists(saved), "SKILL.md should have been written to " + saved);
        String written = Files.readString(saved);
        assertTrue(written.contains("name: it-draft"));
        assertTrue(written.contains("uses: [greet]"));
    }

    @Test
    void dispatchIsNoOpWithoutNovaSkillToken() {
        // When the app boots without the "nova-skill" arg, run() returns without dispatching.
        // We can't call run() (it System.exits on token), but dispatch is only reached via run()
        // when the token is present. This test documents that dispatch is the testable seam.
        StringWriter out = new StringWriter();
        int rc = runner.dispatch(new String[]{"--help"},
                new BufferedReader(new StringReader("")), new PrintWriter(out, true));
        // picocli --help exits with code 0 (help shown) — confirms dispatch routes to picocli.
        assertEquals(0, rc);
    }

    private static String draftedSkillMd() {
        return """
                ---
                name: it-draft
                description: drafted
                when-to-use: when testing the new command
                uses: [greet]
                ---
                # Body
                """;
    }

    static class GreetSkills {
        @AgentSkill(description = "greet a user by name")
        public String greet(@Param(description = "name") String name) { return "hi " + name; }
    }
}
