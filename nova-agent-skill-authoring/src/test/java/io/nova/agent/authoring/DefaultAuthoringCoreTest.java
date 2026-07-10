package io.nova.agent.authoring;

import io.nova.agent.pack.SkillManifest;
import io.nova.agent.pack.SkillManifestParser;
import io.nova.agent.pack.SkillPackValidator;
import io.nova.agent.session.Message;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class DefaultAuthoringCoreTest {

    private static SkillRegistry registryWith(String... names) {
        List<SkillDescriptor> ds = new ArrayList<>();
        for (String n : names) ds.add(new SkillDescriptor(n, "desc of " + n, List.of(), null, 0L, null, null, List.of(), null));
        return new SkillRegistry() {
            @Override public Collection<SkillDescriptor> all() { return ds; }
            @Override public Optional<SkillDescriptor> find(String name) {
                return ds.stream().filter(d -> d.name().equals(name)).findFirst();
            }
            @Override public Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> p) { return ds.stream().filter(p).toList(); }
        };
    }

    private static LlmClient scriptedLlm(String responseContent) {
        return new LlmClient() {
            @Override
            public LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools) {
                return new LlmResponse(responseContent, List.of(), 0, 0);
            }
        };
    }

    private DefaultAuthoringCore core(LlmClient llm, SkillRegistry reg) {
        return new DefaultAuthoringCore(llm, reg, new SkillManifestParser(), new SkillPackValidator());
    }

    @Test
    void draftParsesLlmSkillMdOutput() {
        String md = """
                ---
                name: refund-flow
                description: 处理退款
                when-to-use: 用户提到退款
                uses: [queryOrder]
                ---
                # BODY
                step 1
                """;
        Draft d = core(scriptedLlm(md), registryWith("queryOrder")).draft("退款流程", new DraftOptions(null));
        assertEquals("refund-flow", d.frontmatter().name());
        assertTrue(d.body().contains("BODY"));
    }

    @Test
    void reviseSendsCurrentDraftAndFeedback() {
        StringBuilder capturedUser = new StringBuilder();
        LlmClient llm = (sp, h, u, t) -> {
            capturedUser.append(u);
            return new LlmResponse("---\nname: r\ndescription: d\nwhen-to-use: w\n---\nrevised\n", List.of(), 0, 0);
        };
        Draft current = new Draft(new SkillManifest("r", "d", "w", List.of(), List.of()), "old body");
        core(llm, registryWith()).revise(current, "make it clearer");
        String userMsg = capturedUser.toString();
        assertTrue(userMsg.contains("make it clearer"));
        assertTrue(userMsg.contains("old body"));
    }

    @Test
    void validateReportsUnknownUses() {
        Draft d = new Draft(new SkillManifest("r", "d", "w", List.of("nope"), List.of()), "b");
        ValidationReport rep = core(scriptedLlm(""), registryWith("other")).validate(d);
        assertFalse(rep.valid());
        assertTrue(rep.issues().stream().anyMatch(s -> s.contains("nope")));
    }

    @Test
    void validateAcceptsCleanDraft() {
        Draft d = new Draft(new SkillManifest("r", "d", "w", List.of("queryOrder"), List.of()), "b");
        assertTrue(core(scriptedLlm(""), registryWith("queryOrder")).validate(d).valid());
    }

    @Test
    void saveRefusesOverwriteWhenNotAllowed(@TempDir Path tmp) throws Exception {
        DefaultFileSystemStorage st = new DefaultFileSystemStorage(tmp);
        st.write("r", "existing");
        Draft d = new Draft(new SkillManifest("r", "d", "w", List.of(), List.of()), "new body");
        DefaultAuthoringCore c = core(scriptedLlm(""), registryWith());
        assertThrows(java.nio.file.FileAlreadyExistsException.class,
                () -> c.save(d, st, new SaveOptions(false)));
        assertEquals("existing", Files.readString(tmp.resolve("r").resolve("SKILL.md")));
    }

    @Test
    void saveWritesValidDraft(@TempDir Path tmp) throws Exception {
        DefaultFileSystemStorage st = new DefaultFileSystemStorage(tmp);
        Draft d = new Draft(new SkillManifest("r", "d", "w", List.of("queryOrder"), List.of()), "body");
        Path out = core(scriptedLlm(""), registryWith("queryOrder"))
                .save(d, st, new SaveOptions(true));
        String content = Files.readString(out);
        assertTrue(content.startsWith("---"));
        assertTrue(content.contains("name: r"));
        assertTrue(content.contains("body"));
    }

    @Test
    void saveRefusesInvalidDraft(@TempDir Path tmp) throws Exception {
        DefaultFileSystemStorage st = new DefaultFileSystemStorage(tmp);
        Draft d = new Draft(new SkillManifest("r", "", "w", List.of(), List.of()), "body");
        assertThrows(io.nova.agent.pack.SkillManifestException.class,
                () -> core(scriptedLlm(""), registryWith()).save(d, st, new SaveOptions(true)));
    }
}
