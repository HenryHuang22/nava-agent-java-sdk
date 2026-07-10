package io.nova.agent.authoring.cli;

import io.nova.agent.authoring.*;
import io.nova.agent.pack.*;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class CliRunnerTest {

    private static SkillRegistry registryWith(String... names) {
        List<SkillDescriptor> ds = new ArrayList<>();
        for (String n : names) ds.add(new SkillDescriptor(n, "d", List.of(), null, 0L, null, null, List.of(), null));
        return new SkillRegistry() {
            @Override public Collection<SkillDescriptor> all() { return ds; }
            @Override public Optional<SkillDescriptor> find(String name) { return ds.stream().filter(d -> d.name().equals(name)).findFirst(); }
            @Override public Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> p) { return ds.stream().filter(p).toList(); }
        };
    }

    private static LlmClient fixed(String... contentsInOrder) {
        Iterator<String> it = List.of(contentsInOrder).iterator();
        return (sp, h, u, t) -> new LlmResponse(it.next(), List.of(), 0, 0);
    }

    @Test
    void acceptFlowSavesFile(@TempDir Path tmp) throws Exception {
        String md = """
                ---
                name: refund-flow
                description: 处理退款
                when-to-use: 用户提到退款
                uses: [queryOrder]
                ---
                # BODY
                """;
        AuthoringCore core = new DefaultAuthoringCore(fixed(md), registryWith("queryOrder"),
                new SkillManifestParser(), new SkillPackValidator());
        BufferedReader in = new BufferedReader(new StringReader("accept\n"));
        StringWriter out = new StringWriter();
        CliRunner runner = new CliRunner(in, new PrintWriter(out, true), core, new DefaultFileSystemStorage(tmp));

        int rc = runner.runNew("退款流程");
        assertEquals(0, rc);
        assertTrue(Files.exists(tmp.resolve("refund-flow").resolve("SKILL.md")));
        assertTrue(out.toString().contains("refund-flow"));
    }

    @Test
    void discardFlowSavesNothing(@TempDir Path tmp) throws Exception {
        String md = "---\nname: r\ndescription: d\nwhen-to-use: w\n---\nB\n";
        AuthoringCore core = new DefaultAuthoringCore(fixed(md), registryWith(),
                new SkillManifestParser(), new SkillPackValidator());
        CliRunner runner = new CliRunner(
                new BufferedReader(new StringReader("discard\n")),
                new PrintWriter(new StringWriter(), true), core, new DefaultFileSystemStorage(tmp));
        assertEquals(0, runner.runNew("x"));
        assertFalse(Files.exists(tmp.resolve("r").resolve("SKILL.md")));
    }

    @Test
    void reviseThenAccept(@TempDir Path tmp) throws Exception {
        String v1 = "---\nname: r\ndescription: d1\nwhen-to-use: w\n---\nB1\n";
        String v2 = "---\nname: r\ndescription: d2\nwhen-to-use: w\n---\nB2\n";
        AuthoringCore core = new DefaultAuthoringCore(fixed(v1, v2), registryWith(),
                new SkillManifestParser(), new SkillPackValidator());
        BufferedReader in = new BufferedReader(new StringReader(
                "make it clearer\n" + "accept\n"));
        StringWriter out = new StringWriter();
        CliRunner runner = new CliRunner(in, new PrintWriter(out, true), core, new DefaultFileSystemStorage(tmp));
        assertEquals(0, runner.runNew("x"));
        String written = Files.readString(tmp.resolve("r").resolve("SKILL.md"));
        assertTrue(written.contains("d2"));
        assertTrue(written.contains("B2"));
    }
}
