package io.nova.agent.authoring;

import io.nova.agent.pack.*;
import io.nova.agent.session.Message;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolSpec;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Default authoring core. Uses the same {@link LlmClient} SPI as the runtime executor, so a
 * calling module can inject any concrete client (real Spring AI, retryable wrapper, or a stub
 * for tests). Talks in complete SKILL.md documents on every LLM round-trip — no patches — to
 * avoid partial-application ambiguity when the user asks for revisions.
 */
public class DefaultAuthoringCore implements AuthoringCore {

    private final LlmClient llm;
    private final SkillRegistry atomicRegistry;
    private final SkillManifestParser parser;
    private final SkillPackValidator validator;

    public DefaultAuthoringCore(LlmClient llm, SkillRegistry atomicRegistry,
                                SkillManifestParser parser, SkillPackValidator validator) {
        this.llm = llm; this.atomicRegistry = atomicRegistry;
        this.parser = parser; this.validator = validator;
    }

    @Override
    public Draft draft(String userIntent, DraftOptions opts) {
        String user = "用户意图: " + userIntent;
        if (opts != null && opts.hintedName() != null && !opts.hintedName().isBlank()) {
            user += "\n建议使用的 name: " + opts.hintedName();
        }
        LlmResponse resp = llm.call(systemPromptForDraft(), List.of(), user, List.of());
        return parseLlmSkillMd(resp.content());
    }

    @Override
    public Draft revise(Draft current, String feedback) {
        String user = "当前 draft:\n" + renderSkillMd(current)
                + "\n\n用户反馈: " + feedback
                + "\n\n请输出完整修订后的 SKILL.md（不要输出 diff）。";
        LlmResponse resp = llm.call(systemPromptForDraft(), List.of(), user, List.of());
        return parseLlmSkillMd(resp.content());
    }

    @Override
    public ValidationReport validate(Draft draft) {
        try {
            SkillPack pack = new SkillPack(draft.frontmatter(), draft.body(), java.util.Map.of(), URI.create("draft:in-memory"));
            validator.validate(pack, atomicRegistry);
            return new ValidationReport(true, List.of());
        } catch (SkillManifestException e) {
            return new ValidationReport(false, List.of(e.getMessage()));
        }
    }

    @Override
    public Path save(Draft draft, SkillPackStorage storage, SaveOptions opts) throws IOException {
        // Enforce validity before writing — the CLI/UI should have already surfaced problems, but
        // save is the last line of defence to prevent an invalid SKILL.md from landing on disk.
        SkillPack pack = new SkillPack(draft.frontmatter(), draft.body(), java.util.Map.of(), URI.create("draft:in-memory"));
        validator.validate(pack, atomicRegistry);
        if (storage.exists(draft.frontmatter().name()) && !opts.overwrite()) {
            throw new FileAlreadyExistsException("skill pack '" + draft.frontmatter().name() + "' already exists");
        }
        return storage.write(draft.frontmatter().name(), renderSkillMd(draft));
    }

    // --- helpers ---

    private String systemPromptForDraft() {
        String atomics = atomicRegistry.all().stream()
                .map(d -> "- " + d.name() + " — " + d.description())
                .collect(Collectors.joining("\n"));
        return """
                你是一个 Skill 包作者助手。请为用户描述的场景起草一份 SKILL.md。

                严格要求：
                - 必须以 YAML frontmatter 开头（--- 包围），后接 Markdown 正文。
                - frontmatter 必填字段: name, description, when-to-use。
                - uses 字段只能列出下方原子能力清单中的名称，不确定就留空。
                - 输出 SKILL.md 内容本身，不要包裹 ```markdown 之类的围栏，不要多余解释。

                当前可用原子能力：
                """ + (atomics.isEmpty() ? "（无）" : atomics);
    }

    private Draft parseLlmSkillMd(String raw) {
        String cleaned = stripCodeFence(raw);
        SkillPack pack = parser.parse(cleaned, java.util.Map.of(), URI.create("llm-output:draft"));
        return new Draft(pack.manifest(), pack.body());
    }

    private static String stripCodeFence(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            if (nl > 0) t = t.substring(nl + 1);
            if (t.endsWith("```")) t = t.substring(0, t.length() - 3);
        }
        return t.trim() + "\n";
    }

    private static String renderSkillMd(Draft draft) {
        SkillManifest m = draft.frontmatter();
        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("name: ").append(nullSafe(m.name())).append('\n');
        sb.append("description: ").append(nullSafe(m.description())).append('\n');
        sb.append("when-to-use: ").append(nullSafe(m.whenToUse())).append('\n');
        if (m.uses() != null && !m.uses().isEmpty()) {
            sb.append("uses: [").append(String.join(", ", m.uses())).append("]\n");
        }
        if (m.examples() != null && !m.examples().isEmpty()) {
            sb.append("examples:\n");
            for (String e : m.examples()) sb.append("  - ").append(quoteYaml(e)).append('\n');
        }
        sb.append("---\n");
        sb.append(draft.body() == null ? "" : draft.body());
        return sb.toString();
    }

    private static String nullSafe(String s) { return s == null ? "" : s; }

    private static String quoteYaml(String s) {
        // Simple double-quote with basic escaping; sufficient for one-line examples authored by users.
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
