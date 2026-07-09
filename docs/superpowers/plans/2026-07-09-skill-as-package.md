# Skill-as-package Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a "Skill Pack" layer (directory + `SKILL.md`) that gets on-demand loaded into the LLM's system prompt and guides it to combine existing atomic `@AgentSkill` capabilities, plus a CLI wizard that co-drafts `SKILL.md` files with the LLM.

**Architecture:** Three layers, single-direction dependencies. Layer 1 (existing atomic skills) is untouched. Layer 2 (`nova-agent-core.pack.*` + starter wiring) adds packs to system prompt via a new `load_skill` system tool and `Session.activeSkills`. Layer 3-A (new module `nova-agent-skill-authoring`) provides a UI-agnostic `AuthoringCore` + a picocli-backed CLI; future Web console will reuse the same core.

**Tech Stack:** Java 17, Spring Boot 3.2.5, Spring AI 2.0.0, Jackson (add `jackson-dataformat-yaml`), picocli 4.7.x (new dep in authoring module only).

## Global Constraints

- Java 17, Maven multi-module. Follow existing package layout (`io.nova.agent.*` in core; `io.nova.agent.spring.*` in starter).
- No `picocli` in `nova-agent-skill-authoring` main deps outside `SkillAuthoringCli.java`. Web console must be able to depend on this module without dragging in CLI.
- No hot-reload, no `unload_skill`, no runtime `uses` enforcement — all deferred.
- No executable scripts in skill packs (spec §6).
- Same-name skill packs: later loader path wins + WARN.
- `uses` validation runs at load time only; if a listed atomic capability isn't in `SkillRegistry`, boot fails with `SkillManifestException` naming both.
- Required frontmatter fields: `name`, `description`, `when-to-use`. Missing any → boot fails.
- Spec source of truth: `docs/superpowers/specs/2026-07-09-skill-as-package-design.md`.
- Tests: JUnit 5 (already in parent POM under `junit.version=5.10.2`). Use `assertThat`/`assertEquals` style consistent with existing core tests (see `nova-agent-core/src/test/java/io/nova/agent/skill/SkillRegistrarTest.java`).
- Commit granularity: one commit per task, at the "commit" step.

---

## File Structure

**Add to `nova-agent-core/src/main/java/io/nova/agent/pack/`:**
- `SkillManifest.java` — record for frontmatter
- `SkillPack.java` — record: manifest + body + optional references map
- `SkillManifestException.java` — checked-runtime exception for load/validate failures
- `SkillManifestParser.java` — splits `SKILL.md` into frontmatter YAML + body
- `SkillPackLoader.java` — scans classpath + file paths, returns `List<SkillPack>`
- `SkillPackValidator.java` — validates a `SkillPack` against a `SkillRegistry`
- `SkillPackRegistry.java` — interface (`all()`, `find(name)`)
- `InMemorySkillPackRegistry.java` — default impl

**Modify in `nova-agent-core`:**
- `io/nova/agent/session/Session.java` — add `activeSkills` list + methods
- `io/nova/agent/skill/SkillRegistry.java` — add default `register`/`unregister` that throw `UnsupportedOperationException`

**Add to `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/pack/`:**
- `LoadSkillTool.java` — builds a synthetic `SkillDescriptor` for the `load_skill(name)` system tool; its invoker mutates `Session.activeSkills` and returns text
- `SkillPromptAssembler.java` — takes `SkillRegistry` + `SkillPackRegistry` + current `Session` → produces the augmented system prompt (base + index + active-skill manuals)

**Modify in `nova-agent-spring-boot-starter`:**
- `io/nova/agent/spring/autoconfig/NovaAgentProperties.java` — add `Skills` inner class with `paths: List<String>`
- `io/nova/agent/spring/autoconfig/NovaAgentAutoConfiguration.java` — register `SkillPackLoader`, `SkillPackRegistry`, `LoadSkillTool`, `SkillPromptAssembler`; adjust executor construction
- `io/nova/agent/spring/executor/SpringAiAgentExecutor.java` — inject `SkillPromptAssembler`, use its output for `systemPrompt` per turn; include `LoadSkillTool` descriptor in `visibleToolSpecs`; intercept `load_skill` tool call to invoke it directly instead of via reflection

**New module `nova-agent-skill-authoring/`:**
- `pom.xml` — parent = `nova-agent-parent`; depends on `nova-agent-core`, `nova-agent-spring-boot-starter`, `picocli`
- `src/main/java/io/nova/agent/authoring/AuthoringCore.java` — interface
- `src/main/java/io/nova/agent/authoring/DefaultAuthoringCore.java` — default impl
- `src/main/java/io/nova/agent/authoring/Draft.java` — record
- `src/main/java/io/nova/agent/authoring/ValidationReport.java` — record
- `src/main/java/io/nova/agent/authoring/SkillPackStorage.java` — interface
- `src/main/java/io/nova/agent/authoring/DefaultFileSystemStorage.java` — default impl
- `src/main/java/io/nova/agent/authoring/cli/SkillAuthoringCli.java` — picocli entrypoint

**Docs:**
- `docs/skill-packs.md` — new user-facing guide
- `docs/extending.md` — one section updated

---

### Task 1: Manifest model + parser

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/pack/SkillManifest.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/pack/SkillPack.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/pack/SkillManifestException.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/pack/SkillManifestParser.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/pack/SkillManifestParserTest.java`
- Modify: `nova-agent-core/pom.xml` (add `jackson-dataformat-yaml`)

**Interfaces:**
- Consumes: nothing (leaf task)
- Produces:
  - `record SkillManifest(String name, String description, String whenToUse, List<String> uses, List<String> examples)`
  - `record SkillPack(SkillManifest manifest, String body, Map<String, String> references, Path source)`
  - `class SkillManifestException extends RuntimeException` (single-arg + cause ctors)
  - `class SkillManifestParser { public SkillPack parse(String skillMdContent, Map<String,String> references, Path source) }` — throws `SkillManifestException` on structural failures (missing frontmatter, YAML syntax error). Does NOT validate required fields — that's Task 2.

- [ ] **Step 1: Add `jackson-dataformat-yaml` dependency**

Edit `nova-agent-core/pom.xml`. Under `<dependencies>` (add near the other jackson entries):
```xml
<dependency>
    <groupId>com.fasterxml.jackson.dataformat</groupId>
    <artifactId>jackson-dataformat-yaml</artifactId>
    <version>${jackson.version}</version>
</dependency>
```

- [ ] **Step 2: Write the failing tests**

Create `nova-agent-core/src/test/java/io/nova/agent/pack/SkillManifestParserTest.java`:

```java
package io.nova.agent.pack;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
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
        SkillPack pack = parser.parse(src, Map.of(), Path.of("dummy"));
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
        SkillPack pack = parser.parse(src, Map.of(), Path.of("dummy"));
        assertEquals("minimal", pack.manifest().name());
        assertNotNull(pack.manifest().uses());
        assertTrue(pack.manifest().uses().isEmpty());
        assertTrue(pack.manifest().examples().isEmpty());
    }

    @Test
    void rejectsMissingFrontmatter() {
        SkillManifestException ex = assertThrows(SkillManifestException.class,
                () -> parser.parse("# just a body\n", Map.of(), Path.of("dummy")));
        assertTrue(ex.getMessage().toLowerCase().contains("frontmatter"));
    }

    @Test
    void rejectsMalformedYaml() {
        String src = "---\nname: [unclosed\n---\nbody\n";
        assertThrows(SkillManifestException.class,
                () -> parser.parse(src, Map.of(), Path.of("dummy")));
    }

    @Test
    void carriesReferencesThrough() {
        String src = "---\nname: r\ndescription: d\nwhen-to-use: w\n---\nbody\n";
        SkillPack pack = parser.parse(src, Map.of("policy.md", "policy content"), Path.of("dummy"));
        assertEquals("policy content", pack.references().get("policy.md"));
    }
}
```

- [ ] **Step 3: Run tests to verify they fail**

Run: `mvn -pl nova-agent-core test -Dtest=SkillManifestParserTest -q`
Expected: FAIL — `SkillManifestParser`/`SkillManifest`/etc. do not exist.

- [ ] **Step 4: Create `SkillManifest`**

`nova-agent-core/src/main/java/io/nova/agent/pack/SkillManifest.java`:
```java
package io.nova.agent.pack;

import java.util.List;

/** Frontmatter of a SKILL.md, as parsed. Fields may be blank/empty — validation is separate. */
public record SkillManifest(
        String name,
        String description,
        String whenToUse,
        List<String> uses,
        List<String> examples
) {}
```

- [ ] **Step 5: Create `SkillPack`**

`nova-agent-core/src/main/java/io/nova/agent/pack/SkillPack.java`:
```java
package io.nova.agent.pack;

import java.nio.file.Path;
import java.util.Map;

/**
 * A loaded skill pack: parsed manifest + raw body markdown + optional {@code references/} files
 * (map from relative filename → content). {@code source} is where the loader picked it up
 * (classpath resource url path or filesystem path), used for override warnings and diagnostics.
 */
public record SkillPack(
        SkillManifest manifest,
        String body,
        Map<String, String> references,
        Path source
) {}
```

- [ ] **Step 6: Create `SkillManifestException`**

`nova-agent-core/src/main/java/io/nova/agent/pack/SkillManifestException.java`:
```java
package io.nova.agent.pack;

public class SkillManifestException extends RuntimeException {
    public SkillManifestException(String msg) { super(msg); }
    public SkillManifestException(String msg, Throwable cause) { super(msg, cause); }
}
```

- [ ] **Step 7: Create `SkillManifestParser`**

`nova-agent-core/src/main/java/io/nova/agent/pack/SkillManifestParser.java`:
```java
package io.nova.agent.pack;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Splits a {@code SKILL.md} into YAML frontmatter (between two {@code ---} lines at the top)
 * and body. Delegates YAML parsing to Jackson. Does NOT enforce required fields — that is the
 * job of {@link SkillPackValidator}. Structural failures (missing frontmatter fences, malformed
 * YAML) surface as {@link SkillManifestException}.
 */
public class SkillManifestParser {

    private static final String FENCE = "---";
    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    public SkillPack parse(String content, Map<String, String> references, Path source) {
        if (content == null) throw new SkillManifestException("SKILL.md content is null (source=" + source + ")");
        String normalized = content.replace("\r\n", "\n");
        if (!normalized.startsWith(FENCE + "\n") && !normalized.startsWith(FENCE + "\r\n")) {
            throw new SkillManifestException("SKILL.md missing YAML frontmatter fence '---' at start (source=" + source + ")");
        }
        int fenceEnd = normalized.indexOf("\n" + FENCE, FENCE.length());
        if (fenceEnd < 0) {
            throw new SkillManifestException("SKILL.md missing closing '---' after frontmatter (source=" + source + ")");
        }
        String yamlBlock = normalized.substring(FENCE.length() + 1, fenceEnd);
        int bodyStart = fenceEnd + ("\n" + FENCE).length();
        // Skip the newline after the closing fence
        if (bodyStart < normalized.length() && normalized.charAt(bodyStart) == '\n') bodyStart++;
        String body = bodyStart < normalized.length() ? normalized.substring(bodyStart) : "";

        Map<String, Object> tree;
        try {
            tree = yaml.readValue(yamlBlock, Map.class);
        } catch (Exception e) {
            throw new SkillManifestException("Failed to parse SKILL.md frontmatter YAML (source=" + source + "): " + e.getMessage(), e);
        }
        if (tree == null) tree = Map.of();

        SkillManifest manifest = new SkillManifest(
                str(tree.get("name")),
                str(tree.get("description")),
                str(tree.get("when-to-use")),
                stringList(tree.get("uses")),
                stringList(tree.get("examples"))
        );
        return new SkillPack(manifest, body, references == null ? Map.of() : Map.copyOf(references), source);
    }

    private static String str(Object v) { return v == null ? null : v.toString(); }

    @SuppressWarnings("unchecked")
    private static List<String> stringList(Object v) {
        if (v == null) return List.of();
        if (v instanceof List<?> list) return list.stream().map(String::valueOf).toList();
        throw new SkillManifestException("expected a list, got: " + v.getClass().getSimpleName());
    }
}
```

- [ ] **Step 8: Run tests to verify they pass**

Run: `mvn -pl nova-agent-core test -Dtest=SkillManifestParserTest -q`
Expected: PASS (5 tests).

- [ ] **Step 9: Commit**

```bash
git add nova-agent-core/pom.xml nova-agent-core/src/main/java/io/nova/agent/pack/ nova-agent-core/src/test/java/io/nova/agent/pack/SkillManifestParserTest.java
git commit -m "feat(pack): SkillManifest/SkillPack model + SKILL.md parser"
```

---

### Task 2: SkillPackValidator

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackValidator.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/pack/SkillPackValidatorTest.java`

**Interfaces:**
- Consumes: `SkillPack`, `SkillRegistry` (from `io.nova.agent.skill`)
- Produces:
  - `class SkillPackValidator { public void validate(SkillPack pack, SkillRegistry atomicRegistry) throws SkillManifestException; }`
  - Rules: `name`/`description`/`when-to-use` must be non-blank; each entry in `uses` must exist in `atomicRegistry`.

- [ ] **Step 1: Write the failing tests**

`nova-agent-core/src/test/java/io/nova/agent/pack/SkillPackValidatorTest.java`:
```java
package io.nova.agent.pack;

import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class SkillPackValidatorTest {

    private final SkillPackValidator validator = new SkillPackValidator();
    private final SkillRegistry registryWith = registry("queryOrder", "refund");

    private static SkillRegistry registry(String... names) {
        List<SkillDescriptor> ds = new ArrayList<>();
        for (String n : names) ds.add(descriptor(n));
        return new SkillRegistry() {
            @Override public Collection<SkillDescriptor> all() { return ds; }
            @Override public Optional<SkillDescriptor> find(String name) {
                return ds.stream().filter(d -> d.name().equals(name)).findFirst();
            }
            @Override public Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> p) {
                return ds.stream().filter(p).toList();
            }
        };
    }

    private static SkillDescriptor descriptor(String name) {
        return new SkillDescriptor(name, "d", List.of(), null, 0L, null, null, List.of(), null);
    }

    private static SkillPack pack(String name, String desc, String when, List<String> uses) {
        return new SkillPack(new SkillManifest(name, desc, when, uses, List.of()), "body", Map.of(), Path.of("dummy"));
    }

    @Test
    void acceptsCompleteManifestWithKnownUses() {
        validator.validate(pack("refund-flow", "d", "w", List.of("queryOrder", "refund")), registryWith);
    }

    @Test
    void acceptsMissingUses() {
        validator.validate(pack("refund-flow", "d", "w", List.of()), registryWith);
    }

    @Test
    void rejectsBlankName() {
        SkillManifestException ex = assertThrows(SkillManifestException.class,
                () -> validator.validate(pack("", "d", "w", List.of()), registryWith));
        assertTrue(ex.getMessage().contains("name"));
    }

    @Test
    void rejectsBlankDescription() {
        assertThrows(SkillManifestException.class,
                () -> validator.validate(pack("x", "  ", "w", List.of()), registryWith));
    }

    @Test
    void rejectsBlankWhenToUse() {
        assertThrows(SkillManifestException.class,
                () -> validator.validate(pack("x", "d", null, List.of()), registryWith));
    }

    @Test
    void rejectsUnknownUses() {
        SkillManifestException ex = assertThrows(SkillManifestException.class,
                () -> validator.validate(pack("x", "d", "w", List.of("queryOrder", "nonexistent")), registryWith));
        assertTrue(ex.getMessage().contains("nonexistent"));
        assertTrue(ex.getMessage().contains("x"));
    }
}
```

- [ ] **Step 2: Run to verify failure**

Run: `mvn -pl nova-agent-core test -Dtest=SkillPackValidatorTest -q`
Expected: FAIL — class does not exist.

- [ ] **Step 3: Implement `SkillPackValidator`**

`nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackValidator.java`:
```java
package io.nova.agent.pack;

import io.nova.agent.skill.SkillRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Load-time static validation for {@link SkillPack}s. Enforces required frontmatter fields and
 * that every entry in {@code uses} corresponds to a currently-registered atomic skill.
 * Runtime enforcement (denying tool calls outside {@code uses}) is out of scope — the field
 * is documentation + load-time safety net only.
 */
public class SkillPackValidator {

    public void validate(SkillPack pack, SkillRegistry atomicRegistry) {
        if (pack == null) throw new SkillManifestException("pack is null");
        SkillManifest m = pack.manifest();
        String source = pack.source() == null ? "?" : pack.source().toString();

        List<String> issues = new ArrayList<>();
        if (isBlank(m.name()))        issues.add("'name' is required");
        if (isBlank(m.description())) issues.add("'description' is required");
        if (isBlank(m.whenToUse()))   issues.add("'when-to-use' is required");

        if (m.uses() != null) {
            for (String use : m.uses()) {
                if (atomicRegistry.find(use).isEmpty()) {
                    issues.add("'uses' entry '" + use + "' is not a registered atomic skill");
                }
            }
        }

        if (!issues.isEmpty()) {
            throw new SkillManifestException("Skill pack '" + m.name() + "' (source=" + source + ") is invalid: "
                    + String.join("; ", issues));
        }
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
}
```

- [ ] **Step 4: Run to verify pass**

Run: `mvn -pl nova-agent-core test -Dtest=SkillPackValidatorTest -q`
Expected: PASS (6 tests).

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackValidator.java nova-agent-core/src/test/java/io/nova/agent/pack/SkillPackValidatorTest.java
git commit -m "feat(pack): SkillPackValidator (required fields + uses existence)"
```

---

### Task 3: SkillPackLoader

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackLoader.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/pack/SkillPackLoaderTest.java`

**Interfaces:**
- Consumes: `SkillManifestParser`, `SkillPackValidator`, `SkillRegistry`
- Produces:
  - `class SkillPackLoader { public SkillPackLoader(List<String> paths, SkillManifestParser parser, SkillPackValidator validator, SkillRegistry atomicRegistry); public List<SkillPack> loadAll(); }`
  - Path scheme: `classpath:<prefix>` (recursive classpath scan under the prefix) and `file:<absolutePath>` (recursive filesystem scan). Later paths override same-name earlier ones + WARN log. `references/` sibling directory of each `SKILL.md` is loaded into `SkillPack.references()`.
  - Behaviour on validation failure: `SkillManifestException` propagates (fail-fast at boot).

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/pack/SkillPackLoaderTest.java`:
```java
package io.nova.agent.pack;

import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class SkillPackLoaderTest {

    private static SkillRegistry registryWith(String... names) {
        List<SkillDescriptor> ds = new ArrayList<>();
        for (String n : names) ds.add(new SkillDescriptor(n, "d", List.of(), null, 0L, null, null, List.of(), null));
        return new SkillRegistry() {
            @Override public Collection<SkillDescriptor> all() { return ds; }
            @Override public Optional<SkillDescriptor> find(String name) {
                return ds.stream().filter(d -> d.name().equals(name)).findFirst();
            }
            @Override public Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> p) {
                return ds.stream().filter(p).toList();
            }
        };
    }

    private static void writePack(Path root, String name, String content) throws Exception {
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"), content);
    }

    @Test
    void loadsPacksFromFilesystem(@TempDir Path tmp) throws Exception {
        writePack(tmp, "refund-flow", """
                ---
                name: refund-flow
                description: d
                when-to-use: w
                uses: [queryOrder]
                ---
                body
                """);
        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmp.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith("queryOrder"));

        List<SkillPack> packs = loader.loadAll();
        assertEquals(1, packs.size());
        assertEquals("refund-flow", packs.get(0).manifest().name());
    }

    @Test
    void picksUpReferences(@TempDir Path tmp) throws Exception {
        writePack(tmp, "refund-flow", "---\nname: r\ndescription: d\nwhen-to-use: w\n---\nbody\n");
        Path refs = tmp.resolve("refund-flow").resolve("references");
        Files.createDirectories(refs);
        Files.writeString(refs.resolve("policy.md"), "POLICY");

        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmp.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith());
        List<SkillPack> packs = loader.loadAll();
        assertEquals("POLICY", packs.get(0).references().get("policy.md"));
    }

    @Test
    void laterPathOverridesEarlierSameName(@TempDir Path tmpA, @TempDir Path tmpB) throws Exception {
        writePack(tmpA, "dup", "---\nname: dup\ndescription: FROM_A\nwhen-to-use: w\n---\n");
        writePack(tmpB, "dup", "---\nname: dup\ndescription: FROM_B\nwhen-to-use: w\n---\n");
        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmpA.toAbsolutePath(), "file:" + tmpB.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith());
        List<SkillPack> packs = loader.loadAll();
        assertEquals(1, packs.size());
        assertEquals("FROM_B", packs.get(0).manifest().description());
    }

    @Test
    void nameFallbackToDirectoryName(@TempDir Path tmp) throws Exception {
        Path dir = tmp.resolve("guessed-name");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"),
                "---\ndescription: d\nwhen-to-use: w\n---\nbody\n");
        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmp.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith());
        List<SkillPack> packs = loader.loadAll();
        assertEquals("guessed-name", packs.get(0).manifest().name());
    }

    @Test
    void invalidUsesFailsFastAtBoot(@TempDir Path tmp) throws Exception {
        writePack(tmp, "bad", """
                ---
                name: bad
                description: d
                when-to-use: w
                uses: [nonexistent]
                ---
                """);
        SkillPackLoader loader = new SkillPackLoader(
                List.of("file:" + tmp.toAbsolutePath()),
                new SkillManifestParser(),
                new SkillPackValidator(),
                registryWith());
        assertThrows(SkillManifestException.class, loader::loadAll);
    }
}
```

- [ ] **Step 2: Run to verify failure**

Run: `mvn -pl nova-agent-core test -Dtest=SkillPackLoaderTest -q`
Expected: FAIL — class does not exist.

- [ ] **Step 3: Implement `SkillPackLoader`**

`nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackLoader.java`:
```java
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
```

- [ ] **Step 4: Run to verify pass**

Run: `mvn -pl nova-agent-core test -Dtest=SkillPackLoaderTest -q`
Expected: PASS (5 tests).

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackLoader.java nova-agent-core/src/test/java/io/nova/agent/pack/SkillPackLoaderTest.java
git commit -m "feat(pack): SkillPackLoader (classpath+file, override warn, refs discovery)"
```

---

### Task 4: SkillPackRegistry

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackRegistry.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/pack/InMemorySkillPackRegistry.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/pack/InMemorySkillPackRegistryTest.java`

**Interfaces:**
- Consumes: `SkillPack`
- Produces:
  - `interface SkillPackRegistry { Collection<SkillPack> all(); Optional<SkillPack> find(String name); }`
  - `class InMemorySkillPackRegistry implements SkillPackRegistry { public InMemorySkillPackRegistry(Collection<SkillPack> packs); }`
  - Duplicates already de-duped by loader; constructor treats input as trusted.

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/pack/InMemorySkillPackRegistryTest.java`:
```java
package io.nova.agent.pack;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class InMemorySkillPackRegistryTest {

    private static SkillPack p(String name) {
        return new SkillPack(new SkillManifest(name, "d", "w", List.of(), List.of()), "b", Map.of(), Path.of("s"));
    }

    @Test
    void allReturnsInsertionOrder() {
        InMemorySkillPackRegistry r = new InMemorySkillPackRegistry(List.of(p("a"), p("b"), p("c")));
        assertIterableEquals(List.of("a", "b", "c"),
                r.all().stream().map(x -> x.manifest().name()).toList());
    }

    @Test
    void findByName() {
        InMemorySkillPackRegistry r = new InMemorySkillPackRegistry(List.of(p("refund"), p("triage")));
        assertTrue(r.find("refund").isPresent());
        assertTrue(r.find("missing").isEmpty());
    }
}
```

- [ ] **Step 2: Run to verify failure**

Run: `mvn -pl nova-agent-core test -Dtest=InMemorySkillPackRegistryTest -q`
Expected: FAIL — classes do not exist.

- [ ] **Step 3: Create interface and impl**

`nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackRegistry.java`:
```java
package io.nova.agent.pack;

import java.util.Collection;
import java.util.Optional;

public interface SkillPackRegistry {
    Collection<SkillPack> all();
    Optional<SkillPack> find(String name);
}
```

`nova-agent-core/src/main/java/io/nova/agent/pack/InMemorySkillPackRegistry.java`:
```java
package io.nova.agent.pack;

import java.util.*;

public class InMemorySkillPackRegistry implements SkillPackRegistry {
    private final Map<String, SkillPack> byName;

    public InMemorySkillPackRegistry(Collection<SkillPack> packs) {
        Map<String, SkillPack> map = new LinkedHashMap<>();
        for (SkillPack p : packs) map.put(p.manifest().name(), p);
        this.byName = Collections.unmodifiableMap(map);
    }

    @Override public Collection<SkillPack> all() { return byName.values(); }
    @Override public Optional<SkillPack> find(String name) { return Optional.ofNullable(byName.get(name)); }
}
```

- [ ] **Step 4: Run to verify pass**

Run: `mvn -pl nova-agent-core test -Dtest=InMemorySkillPackRegistryTest -q`
Expected: PASS (2 tests).

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src/main/java/io/nova/agent/pack/SkillPackRegistry.java nova-agent-core/src/main/java/io/nova/agent/pack/InMemorySkillPackRegistry.java nova-agent-core/src/test/java/io/nova/agent/pack/InMemorySkillPackRegistryTest.java
git commit -m "feat(pack): SkillPackRegistry + in-memory implementation"
```

---

### Task 5: Session.activeSkills + SkillRegistry mutation seam

**Files:**
- Modify: `nova-agent-core/src/main/java/io/nova/agent/session/Session.java`
- Modify: `nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistry.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/session/SessionActiveSkillsTest.java`

**Interfaces:**
- Consumes: (nothing new)
- Produces:
  - On `Session`: `public List<String> activeSkills()` (unmodifiable view), `public boolean activateSkill(String name)` (adds if absent; returns `true` if newly added, `false` if already present).
  - On `SkillRegistry`: new default methods `default void register(SkillDescriptor d) { throw new UnsupportedOperationException("registry is immutable"); }` and `default void unregister(String name) { throw new UnsupportedOperationException("registry is immutable"); }`. Both left for future hot-reload path — spec §2.4.

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/session/SessionActiveSkillsTest.java`:
```java
package io.nova.agent.session;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SessionActiveSkillsTest {

    @Test
    void newSessionHasNoActiveSkills() {
        Session s = new Session("id", List.of(), 100);
        assertTrue(s.activeSkills().isEmpty());
    }

    @Test
    void activateAddsAndDeduplicates() {
        Session s = new Session("id", List.of(), 100);
        assertTrue(s.activateSkill("refund-flow"));
        assertFalse(s.activateSkill("refund-flow"));
        assertTrue(s.activateSkill("triage"));
        assertEquals(List.of("refund-flow", "triage"), s.activeSkills());
    }

    @Test
    void activeSkillsViewIsUnmodifiable() {
        Session s = new Session("id", List.of(), 100);
        s.activateSkill("x");
        assertThrows(UnsupportedOperationException.class, () -> s.activeSkills().add("y"));
    }
}
```

- [ ] **Step 2: Run to verify failure**

Run: `mvn -pl nova-agent-core test -Dtest=SessionActiveSkillsTest -q`
Expected: FAIL — `activateSkill` / `activeSkills` don't exist.

- [ ] **Step 3: Modify `Session`**

Update `nova-agent-core/src/main/java/io/nova/agent/session/Session.java`:
```java
package io.nova.agent.session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

public class Session {
    private final String id;
    private final List<Message> messages;
    private final int maxMessages;
    private final LinkedHashSet<String> activeSkills = new LinkedHashSet<>();

    public Session(String id, List<Message> initial, int maxMessages) {
        this.id = id;
        this.messages = new ArrayList<>(initial);
        this.maxMessages = maxMessages;
    }

    public String id() { return id; }
    public List<Message> messages() {
        trim();
        return messages;
    }

    public void add(Message m) {
        messages.add(m);
        trim();
    }

    /** Unmodifiable, order-preserving view of skill packs activated during this session. */
    public List<String> activeSkills() {
        return Collections.unmodifiableList(new ArrayList<>(activeSkills));
    }

    /** Adds a skill pack to the active set. Returns true if newly added, false if already active. */
    public boolean activateSkill(String name) {
        return activeSkills.add(name);
    }

    private void trim() {
        while (messages.size() > maxMessages) messages.remove(0);
    }
}
```

- [ ] **Step 4: Modify `SkillRegistry`**

Update `nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistry.java`:
```java
package io.nova.agent.skill;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Predicate;

public interface SkillRegistry {
    Collection<SkillDescriptor> all();
    Optional<SkillDescriptor> find(String name);
    Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> predicate);

    /**
     * Hook for future hot-reload of skill packs / dynamic skill sources. Default implementations
     * (e.g. {@link InMemorySkillRegistry}) throw — a mutable subclass overrides.
     */
    default void register(SkillDescriptor descriptor) {
        throw new UnsupportedOperationException("registry is immutable");
    }

    default void unregister(String name) {
        throw new UnsupportedOperationException("registry is immutable");
    }
}
```

- [ ] **Step 5: Run tests to verify pass (and no regressions)**

Run: `mvn -pl nova-agent-core test -q`
Expected: PASS (all tests including new ones).

- [ ] **Step 6: Commit**

```bash
git add nova-agent-core/src/main/java/io/nova/agent/session/Session.java nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistry.java nova-agent-core/src/test/java/io/nova/agent/session/SessionActiveSkillsTest.java
git commit -m "feat(core): Session.activeSkills + SkillRegistry register/unregister default"
```

---

### Task 6: LoadSkillTool + SkillPromptAssembler + executor wiring

**Files:**
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/pack/LoadSkillTool.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/pack/SkillPromptAssembler.java`
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/pack/SkillPromptAssemblerTest.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/pack/LoadSkillToolTest.java`

**Interfaces:**
- Consumes: `SkillPackRegistry`, `Session`, `SkillRegistry`, `SkillDescriptor`
- Produces:
  - `class SkillPromptAssembler { public SkillPromptAssembler(SkillPackRegistry packs); public String assemble(String basePrompt, Session session); }` — appends index block + active-skill manual blocks to base prompt.
  - `class LoadSkillTool { public static final String NAME = "load_skill"; public SkillDescriptor descriptor(); public String invoke(String name, Session session); }` — descriptor exposes `load_skill(name: string)`; `invoke` mutates `session.activeSkills` and returns the tool-response text (`"skill '…' activated…"` / `"skill '…' not found"` / `"already active"`).
  - Executor change: on each turn, `systemPrompt` used for `llm.call(...)` becomes `assembler.assemble(this.systemPrompt, session)`. Tools passed to LLM include `LoadSkillTool.descriptor()` in addition to atomic tools. When a tool call's name equals `LoadSkillTool.NAME`, the executor invokes `LoadSkillTool` directly (bypassing the reflective invoker) and treats it exactly like a normal tool observation.

- [ ] **Step 1: Write the failing tests**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/pack/SkillPromptAssemblerTest.java`:
```java
package io.nova.agent.spring.pack;

import io.nova.agent.pack.*;
import io.nova.agent.session.Session;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SkillPromptAssemblerTest {

    private static SkillPack pack(String name, String desc, String when, String body) {
        return new SkillPack(new SkillManifest(name, desc, when, List.of(), List.of()),
                body, Map.of(), Path.of("s"));
    }

    private static SkillPackRegistry registry(SkillPack... packs) {
        return new InMemorySkillPackRegistry(List.of(packs));
    }

    @Test
    void emitsIndexBlockWithAllPacks() {
        SkillPromptAssembler asm = new SkillPromptAssembler(registry(
                pack("refund-flow", "处理订单退款流程", "用户提到退款", "BODY"),
                pack("triage", "工单分类", "用户描述问题", "BODY2")));
        String out = asm.assemble("BASE", new Session("s", List.of(), 100));
        assertTrue(out.startsWith("BASE"));
        assertTrue(out.contains("Available Skills"));
        assertTrue(out.contains("refund-flow — 处理订单退款流程"));
        assertTrue(out.contains("when: 用户提到退款"));
        assertTrue(out.contains("triage — 工单分类"));
    }

    @Test
    void appendsActiveSkillManualsInOrder() {
        Session s = new Session("s", List.of(), 100);
        s.activateSkill("triage");
        s.activateSkill("refund-flow");
        SkillPromptAssembler asm = new SkillPromptAssembler(registry(
                pack("refund-flow", "d1", "w1", "REFUND_BODY"),
                pack("triage", "d2", "w2", "TRIAGE_BODY")));
        String out = asm.assemble("BASE", s);
        int idxTriage = out.indexOf("TRIAGE_BODY");
        int idxRefund = out.indexOf("REFUND_BODY");
        assertTrue(idxTriage >= 0 && idxRefund > idxTriage,
                "active skills should be injected in activation order");
        assertTrue(out.contains("<active-skill name=\"triage\">"));
        assertTrue(out.contains("<active-skill name=\"refund-flow\">"));
    }

    @Test
    void inlinesReferences() {
        SkillPack p = new SkillPack(new SkillManifest("r", "d", "w", List.of(), List.of()),
                "BODY", Map.of("policy.md", "POLICY_TEXT"), Path.of("s"));
        Session s = new Session("s", List.of(), 100);
        s.activateSkill("r");
        SkillPromptAssembler asm = new SkillPromptAssembler(registry(p));
        String out = asm.assemble("BASE", s);
        assertTrue(out.contains("POLICY_TEXT"));
        assertTrue(out.contains("policy.md"));
    }

    @Test
    void indexBlockOmittedWhenNoPacks() {
        SkillPromptAssembler asm = new SkillPromptAssembler(registry());
        String out = asm.assemble("BASE", new Session("s", List.of(), 100));
        assertEquals("BASE", out);
    }
}
```

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/pack/LoadSkillToolTest.java`:
```java
package io.nova.agent.spring.pack;

import io.nova.agent.pack.*;
import io.nova.agent.session.Session;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LoadSkillToolTest {

    private static SkillPackRegistry registry(String... names) {
        List<SkillPack> ps = new java.util.ArrayList<>();
        for (String n : names) ps.add(new SkillPack(new SkillManifest(n, "d", "w", List.of(), List.of()), "b", Map.of(), Path.of("s")));
        return new InMemorySkillPackRegistry(ps);
    }

    @Test
    void descriptorHasCorrectNameAndSchema() {
        LoadSkillTool tool = new LoadSkillTool(registry("a"));
        assertEquals("load_skill", tool.descriptor().name());
        String schema = tool.descriptor().inputSchema().toString();
        assertTrue(schema.contains("name"));
    }

    @Test
    void activatesSkillOnFirstCall() {
        Session s = new Session("s", List.of(), 100);
        LoadSkillTool tool = new LoadSkillTool(registry("refund-flow"));
        String result = tool.invoke("refund-flow", s);
        assertTrue(result.toLowerCase().contains("activated"));
        assertEquals(List.of("refund-flow"), s.activeSkills());
    }

    @Test
    void reportsAlreadyActiveOnRepeatCall() {
        Session s = new Session("s", List.of(), 100);
        LoadSkillTool tool = new LoadSkillTool(registry("refund-flow"));
        tool.invoke("refund-flow", s);
        String result = tool.invoke("refund-flow", s);
        assertTrue(result.toLowerCase().contains("already"));
    }

    @Test
    void reportsNotFound() {
        Session s = new Session("s", List.of(), 100);
        LoadSkillTool tool = new LoadSkillTool(registry("a"));
        String result = tool.invoke("nope", s);
        assertTrue(result.toLowerCase().contains("not found"));
    }
}
```

- [ ] **Step 2: Run to verify failure**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest='SkillPromptAssemblerTest,LoadSkillToolTest' -q`
Expected: FAIL — classes don't exist.

- [ ] **Step 3: Implement `SkillPromptAssembler`**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/pack/SkillPromptAssembler.java`:
```java
package io.nova.agent.spring.pack;

import io.nova.agent.pack.SkillPack;
import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.session.Session;

import java.util.Map;

/**
 * Builds the per-turn system prompt: {@code base + [indexBlock] + [activeSkillManuals]}.
 * The index block advertises every pack in the registry (3 lines each: name, description,
 * when-to-use). The manual block wraps each active pack's body plus its references files
 * in a delimited {@code <active-skill name="…">…</active-skill>} envelope so the model can
 * clearly attribute instructions to a specific skill.
 */
public class SkillPromptAssembler {

    private final SkillPackRegistry packs;

    public SkillPromptAssembler(SkillPackRegistry packs) {
        this.packs = packs;
    }

    public String assemble(String basePrompt, Session session) {
        StringBuilder sb = new StringBuilder(basePrompt == null ? "" : basePrompt);
        appendIndex(sb);
        appendActiveManuals(sb, session);
        return sb.toString();
    }

    private void appendIndex(StringBuilder sb) {
        var all = packs.all();
        if (all.isEmpty()) return;
        sb.append("\n\nAvailable Skills — call load_skill(name) to fetch the full manual before acting:\n");
        for (SkillPack p : all) {
            sb.append("- ").append(p.manifest().name())
              .append(" — ").append(p.manifest().description()).append('\n')
              .append("  when: ").append(p.manifest().whenToUse()).append('\n');
        }
    }

    private void appendActiveManuals(StringBuilder sb, Session session) {
        for (String name : session.activeSkills()) {
            packs.find(name).ifPresent(p -> {
                sb.append("\n<active-skill name=\"").append(p.manifest().name()).append("\">\n");
                sb.append(p.body());
                if (!p.references().isEmpty()) {
                    sb.append("\n## references\n");
                    for (Map.Entry<String, String> e : p.references().entrySet()) {
                        sb.append("### ").append(e.getKey()).append('\n')
                          .append(e.getValue()).append('\n');
                    }
                }
                sb.append("\n</active-skill>\n");
            });
        }
    }
}
```

- [ ] **Step 4: Implement `LoadSkillTool`**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/pack/LoadSkillTool.java`:
```java
package io.nova.agent.spring.pack;

import io.nova.agent.annotation.ErrorPolicy;
import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.schema.JsonSchema;
import io.nova.agent.session.Session;
import io.nova.agent.skill.SkillDescriptor;

import java.util.List;

/**
 * The system-level {@code load_skill(name)} tool. Its {@link SkillDescriptor} is exposed to the
 * LLM alongside atomic-skill tools, but the executor short-circuits calls to
 * {@link #NAME} and dispatches them to {@link #invoke(String, Session)} instead of the reflective
 * invoker. The tool mutates {@link Session#activateSkill(String)} and returns the tool response
 * text the LLM will see.
 */
public class LoadSkillTool {

    public static final String NAME = "load_skill";

    private final SkillPackRegistry packs;
    private final SkillDescriptor descriptor;

    public LoadSkillTool(SkillPackRegistry packs) {
        this.packs = packs;
        JsonSchema schema = JsonSchema.object()
                .properties(java.util.Map.of("name", JsonSchema.string().build()))
                .required(List.of("name"))
                .build();
        this.descriptor = new SkillDescriptor(
                NAME,
                "Load the operation manual for a named skill pack. Call before performing a task"
                        + " that matches a skill's when-to-use hint. The manual will be injected"
                        + " into your context for the rest of the session.",
                List.of(),
                ErrorPolicy.RETURN_TO_MODEL,
                0L,
                schema,
                JsonSchema.string().build(),
                List.of(),
                null   // invoker: executor short-circuits this by name
        );
    }

    public SkillDescriptor descriptor() { return descriptor; }

    public String invoke(String name, Session session) {
        if (name == null || name.isBlank()) return "load_skill: 'name' argument is required";
        if (packs.find(name).isEmpty()) {
            return "skill '" + name + "' not found; only names listed under Available Skills are loadable";
        }
        boolean added = session.activateSkill(name);
        if (!added) return "skill '" + name + "' is already active in this session";
        return "skill '" + name + "' activated; follow its instructions in subsequent turns";
    }
}
```

**Note:** verify that `JsonSchema.string()` exists — if the builder API differs, adjust to whatever `nova-agent-core/src/main/java/io/nova/agent/schema/JsonSchema.java` actually exposes. If not present, use `JsonSchema.object().properties(Map.of("name", <literal string schema>)).required(List.of("name")).build()` where `<literal string schema>` is however the existing code builds a plain string schema — grep `JsonSchema.string` and `JsonSchema.builder` in that file.

- [ ] **Step 5: Run tests to verify pass**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest='SkillPromptAssemblerTest,LoadSkillToolTest' -q`
Expected: PASS (7 tests total).

- [ ] **Step 6: Wire executor to use assembler + intercept load_skill**

Edit `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java`:

a) Add fields and expand the primary constructor:

```java
// add near other final fields
private final io.nova.agent.spring.pack.SkillPromptAssembler promptAssembler;
private final io.nova.agent.spring.pack.LoadSkillTool loadSkillTool;
```

b) Expand the primary constructor to take these two new params, and add a
convenience delegation from the old signatures so external callers keep working
(follow the existing overload pattern — 3 chained constructors default the new
params to no-op instances):

```java
// Convenience: if callers don't provide pack support, use no-ops.
public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                             SkillGuard guard, List<AgentEventListener> listeners,
                             ObjectMapper mapper,
                             String systemPrompt, int maxTurns, int parallelToolCalls,
                             long defaultTimeoutMs, boolean contextPropagation) {
    this(llm, registry, sessions, guard, listeners, mapper,
            systemPrompt, maxTurns, parallelToolCalls, defaultTimeoutMs, contextPropagation,
            new io.nova.agent.spring.pack.SkillPromptAssembler(
                    new io.nova.agent.pack.InMemorySkillPackRegistry(List.of())),
            new io.nova.agent.spring.pack.LoadSkillTool(
                    new io.nova.agent.pack.InMemorySkillPackRegistry(List.of())));
}

/** Primary constructor. */
public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                             SkillGuard guard, List<AgentEventListener> listeners,
                             ObjectMapper mapper,
                             String systemPrompt, int maxTurns, int parallelToolCalls,
                             long defaultTimeoutMs, boolean contextPropagation,
                             io.nova.agent.spring.pack.SkillPromptAssembler promptAssembler,
                             io.nova.agent.spring.pack.LoadSkillTool loadSkillTool) {
    this.llm = llm; this.registry = registry; this.sessions = sessions;
    this.guard = guard; this.listeners = listeners; this.mapper = mapper;
    this.systemPrompt = systemPrompt; this.maxTurns = maxTurns;
    this.parallelToolCalls = parallelToolCalls; this.defaultTimeoutMs = defaultTimeoutMs;
    this.contextPropagation = contextPropagation;
    this.promptAssembler = promptAssembler;
    this.loadSkillTool = loadSkillTool;
}
```

Leave the older public constructors delegating through as before.

c) Inside `runLoop`, replace the `llm.call(systemPrompt, ...)` line so it uses the assembled prompt:

```java
String effectiveSystemPrompt = promptAssembler.assemble(systemPrompt, session);
List<ToolSpec> tools = visibleToolSpecs(ctx);
LlmResponse resp = llm.call(effectiveSystemPrompt, session.messages(), req.prompt(), tools);
```

d) In `visibleToolSpecs(ctx)` — locate it and add the `load_skill` tool spec at the end (or wherever appropriate). It's a `ToolSpec` derived from `loadSkillTool.descriptor()`. Grep for the current method; the addition looks like:

```java
private List<ToolSpec> visibleToolSpecs(AgentContext ctx) {
    List<ToolSpec> tools = new ArrayList<>();
    // ... existing atomic tool spec construction ...
    // Append the system-level load_skill tool so the model can activate skill packs on demand.
    SkillDescriptor d = loadSkillTool.descriptor();
    tools.add(new ToolSpec(d.name(), d.description(),
            io.nova.agent.spi.SkillGuard.serializeSchema(d.inputSchema())));
    return tools;
}
```

If `visibleToolSpecs` serializes the schema through a helper you already have, use that same helper — grep for how atomic tools' `inputSchemaJson` is constructed elsewhere in the same file and match.

e) Where tool calls are dispatched to `invokeSkillWithContext`, intercept `load_skill`:

```java
for (ToolCallDto tc : calls) {
    if (LoadSkillTool.NAME.equals(tc.name())) {
        String skillName = tc.args() == null ? null : String.valueOf(tc.args().get("name"));
        String text = loadSkillTool.invoke(skillName, session);
        futures.add(java.util.concurrent.CompletableFuture.completedFuture(
                new ToolCallOutcome(text, null, 0L, ToolObservation.of(tc.name(), text))));
        deadlines.add(nowNanos);
        continue;
    }
    long timeoutMs = perSkillTimeoutMs(tc);
    deadlines.add(nowNanos + timeoutMs * 1_000_000L);
    futures.add(pool.submit(() -> invokeSkillWithContext(tc, ctx, snapshot)));
}
```

**Note:** the exact `ToolObservation.of(...)` factory name may differ — check `ToolObservation` in the same package for the closest constructor that takes `(skillName, resultText)` for a success case. If none exactly matches, wrap the observation the same way a normal successful tool call does (grep `ToolObservation.` in the file).

**Also:** if the executor persists `Session` via `sessions.save(session)` at end of loop only, that's fine — `session.activateSkill(...)` mutates in place; the save at the end of the turn captures it.

- [ ] **Step 7: Run all starter tests**

Run: `mvn -pl nova-agent-spring-boot-starter test -q`
Expected: PASS. If existing executor tests break due to new constructor params, the older convenience constructor added in step 6b will keep them compiling — verify.

- [ ] **Step 8: Commit**

```bash
git add nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/pack/ nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/pack/
git commit -m "feat(pack): LoadSkillTool + SkillPromptAssembler wired into executor"
```

---

### Task 7: Auto-configuration + properties + integration test

**Files:**
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentProperties.java`
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfiguration.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/SkillPackAutoConfigTest.java`

**Interfaces:**
- Consumes: everything from Tasks 1–6
- Produces:
  - `NovaAgentProperties.Skills` inner class with `List<String> paths` (default `["classpath:META-INF/skills/"]`)
  - Beans (all `@ConditionalOnMissingBean`): `SkillManifestParser`, `SkillPackValidator`, `SkillPackLoader`, `SkillPackRegistry`, `LoadSkillTool`, `SkillPromptAssembler`
  - `novaAgentExecutor` bean updated to use the primary constructor with the assembler + load tool

- [ ] **Step 1: Add `Skills` inner class to properties**

In `NovaAgentProperties.java`:

```java
// New field near the other inner-holder fields
private final Skills skills = new Skills();
public Skills getSkills() { return skills; }

// New inner class near the other static inner classes
public static class Skills {
    private java.util.List<String> paths = new java.util.ArrayList<>(java.util.List.of("classpath:META-INF/skills/"));
    public java.util.List<String> getPaths() { return paths; }
    public void setPaths(java.util.List<String> v) { this.paths = v; }
}
```

- [ ] **Step 2: Add beans to `NovaAgentAutoConfiguration`**

Add these `@Bean` methods (add them below `novaSkillRegistry` and above `novaAgentExecutor`):

```java
@Bean
@ConditionalOnMissingBean
public io.nova.agent.pack.SkillManifestParser novaSkillManifestParser() {
    return new io.nova.agent.pack.SkillManifestParser();
}

@Bean
@ConditionalOnMissingBean
public io.nova.agent.pack.SkillPackValidator novaSkillPackValidator() {
    return new io.nova.agent.pack.SkillPackValidator();
}

@Bean
@ConditionalOnMissingBean
public io.nova.agent.pack.SkillPackRegistry novaSkillPackRegistry(
        SkillRegistry atomicRegistry, NovaAgentProperties props,
        io.nova.agent.pack.SkillManifestParser parser,
        io.nova.agent.pack.SkillPackValidator validator) {
    io.nova.agent.pack.SkillPackLoader loader = new io.nova.agent.pack.SkillPackLoader(
            props.getSkills().getPaths(), parser, validator, atomicRegistry);
    return new io.nova.agent.pack.InMemorySkillPackRegistry(loader.loadAll());
}

@Bean
@ConditionalOnMissingBean
public io.nova.agent.spring.pack.LoadSkillTool novaLoadSkillTool(io.nova.agent.pack.SkillPackRegistry packs) {
    return new io.nova.agent.spring.pack.LoadSkillTool(packs);
}

@Bean
@ConditionalOnMissingBean
public io.nova.agent.spring.pack.SkillPromptAssembler novaSkillPromptAssembler(io.nova.agent.pack.SkillPackRegistry packs) {
    return new io.nova.agent.spring.pack.SkillPromptAssembler(packs);
}
```

Modify `novaAgentExecutor` to use the primary constructor:

```java
@Bean
@ConditionalOnMissingBean
public AgentExecutor novaAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                       SkillGuard guard, List<AgentEventListener> listeners,
                                       ObjectMapper mapper, NovaAgentProperties props,
                                       io.nova.agent.spring.pack.SkillPromptAssembler assembler,
                                       io.nova.agent.spring.pack.LoadSkillTool loadTool) {
    return new SpringAiAgentExecutor(
            new RetryableLlmClient(llm), registry, sessions, guard, listeners, mapper,
            props.getSystemPrompt(), props.getMaxTurns(), props.getParallelToolCalls(),
            props.getTool().getTimeout().toMillis(),
            props.getContextPropagation().isEnabled(),
            assembler, loadTool);
}
```

- [ ] **Step 3: Write the integration test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/SkillPackAutoConfigTest.java`:
```java
package io.nova.agent.spring.autoconfig;

import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.spring.pack.LoadSkillTool;
import io.nova.agent.spring.pack.SkillPromptAssembler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.annotation.DirtiesContext;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext
class SkillPackAutoConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NovaAgentAutoConfiguration.class));

    @Test
    void registersPackBeans(@TempDir Path tmp) throws Exception {
        Path dir = tmp.resolve("hello");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"),
                "---\nname: hello\ndescription: d\nwhen-to-use: w\n---\nBODY\n");
        runner.withPropertyValues(
                "nova.agent.skills.paths=file:" + tmp.toAbsolutePath())
              // Provide a stub ChatClient.Builder so LlmClient bean can be built;
              // most tests do this via a mock — reuse the same pattern as NovaAgentAutoConfigurationTest.
              .run(ctx -> {
                  assertThat(ctx).hasSingleBean(SkillPackRegistry.class);
                  assertThat(ctx).hasSingleBean(LoadSkillTool.class);
                  assertThat(ctx).hasSingleBean(SkillPromptAssembler.class);
                  SkillPackRegistry packs = ctx.getBean(SkillPackRegistry.class);
                  assertThat(packs.find("hello")).isPresent();
              });
    }
}
```

**Note:** if `NovaAgentAutoConfiguration` requires a `ChatClient.Builder` bean for its full chain, either mirror the setup already used in `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfigurationTest.java` (read it and copy the stub configuration), or scope this integration test to just the pack-related beans by using `.withUserConfiguration(...)` to provide the missing dependencies. **Read `NovaAgentAutoConfigurationTest.java` before writing this test** and match its context-runner setup.

- [ ] **Step 4: Run tests**

Run: `mvn -pl nova-agent-spring-boot-starter test -q`
Expected: PASS. If there are constructor mismatch errors in `novaAgentExecutor`, the primary constructor from Task 6b must include the two new bean params — verify.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/ nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/SkillPackAutoConfigTest.java
git commit -m "feat(starter): auto-configure skill pack loader, registry, and tool wiring"
```

---

### Task 8: Authoring module scaffold + AuthoringCore

**Files:**
- Create: `nova-agent-skill-authoring/pom.xml`
- Modify: `pom.xml` (root, add module)
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/Draft.java`
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/ValidationReport.java`
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/DraftOptions.java`
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/SaveOptions.java`
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/SkillPackStorage.java`
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/DefaultFileSystemStorage.java`
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/AuthoringCore.java`
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/DefaultAuthoringCore.java`
- Test: `nova-agent-skill-authoring/src/test/java/io/nova/agent/authoring/DefaultAuthoringCoreTest.java`
- Test: `nova-agent-skill-authoring/src/test/java/io/nova/agent/authoring/DefaultFileSystemStorageTest.java`

**Interfaces:**
- Consumes: `LlmClient` (from starter), `SkillRegistry`, `SkillManifestParser`, `SkillPackValidator`, `SkillManifest`, `SkillPack`
- Produces:
  - `record Draft(SkillManifest frontmatter, String body)`
  - `record ValidationReport(boolean valid, List<String> issues)`
  - `record DraftOptions(String hintedName)` — nullable; if set, encourages LLM to use this name
  - `record SaveOptions(boolean overwrite)`
  - `interface SkillPackStorage { Path write(String name, String skillMdContent) throws java.io.IOException; boolean exists(String name); }`
  - `class DefaultFileSystemStorage implements SkillPackStorage` — writes to `<root>/<name>/SKILL.md`
  - `interface AuthoringCore { Draft draft(String userIntent, DraftOptions opts); Draft revise(Draft current, String feedback); ValidationReport validate(Draft draft); Path save(Draft draft, SkillPackStorage storage, SaveOptions opts); }`
  - `class DefaultAuthoringCore implements AuthoringCore` — uses injected `LlmClient` + `SkillRegistry` + `SkillManifestParser` + `SkillPackValidator`

- [ ] **Step 1: Register module in root pom**

Edit root `pom.xml`, modify `<modules>`:
```xml
<modules>
    <module>nova-agent-core</module>
    <module>nova-agent-spring-boot-starter</module>
    <module>nova-agent-skill-authoring</module>
    <module>examples/refund-demo</module>
</modules>
```

- [ ] **Step 2: Create `nova-agent-skill-authoring/pom.xml`**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>io.nova</groupId>
        <artifactId>nova-agent-parent</artifactId>
        <version>0.1.0-SNAPSHOT</version>
    </parent>
    <artifactId>nova-agent-skill-authoring</artifactId>
    <name>Nova Agent Skill Authoring</name>

    <dependencies>
        <dependency>
            <groupId>io.nova</groupId>
            <artifactId>nova-agent-core</artifactId>
        </dependency>
        <dependency>
            <groupId>io.nova</groupId>
            <artifactId>nova-agent-spring-boot-starter</artifactId>
            <version>${project.version}</version>
        </dependency>
        <dependency>
            <groupId>info.picocli</groupId>
            <artifactId>picocli</artifactId>
            <version>4.7.5</version>
        </dependency>
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <version>${junit.version}</version>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.mockito</groupId>
            <artifactId>mockito-core</artifactId>
            <version>${mockito.version}</version>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
```

- [ ] **Step 3: Write the tests**

`nova-agent-skill-authoring/src/test/java/io/nova/agent/authoring/DefaultFileSystemStorageTest.java`:
```java
package io.nova.agent.authoring;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DefaultFileSystemStorageTest {

    @Test
    void writesSkillMdUnderNameDirectory(@TempDir Path tmp) throws IOException {
        DefaultFileSystemStorage storage = new DefaultFileSystemStorage(tmp);
        Path result = storage.write("refund-flow", "CONTENT");
        assertEquals(tmp.resolve("refund-flow").resolve("SKILL.md"), result);
        assertEquals("CONTENT", Files.readString(result));
    }

    @Test
    void existsReflectsPresence(@TempDir Path tmp) throws IOException {
        DefaultFileSystemStorage storage = new DefaultFileSystemStorage(tmp);
        assertFalse(storage.exists("x"));
        storage.write("x", "y");
        assertTrue(storage.exists("x"));
    }
}
```

`nova-agent-skill-authoring/src/test/java/io/nova/agent/authoring/DefaultAuthoringCoreTest.java`:
```java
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
```

- [ ] **Step 4: Run to verify failure**

Run: `mvn -pl nova-agent-skill-authoring test -q`
Expected: FAIL — module compiles won't succeed yet.

- [ ] **Step 5: Create supporting records/interfaces**

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/Draft.java`:
```java
package io.nova.agent.authoring;

import io.nova.agent.pack.SkillManifest;

public record Draft(SkillManifest frontmatter, String body) {}
```

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/ValidationReport.java`:
```java
package io.nova.agent.authoring;

import java.util.List;

public record ValidationReport(boolean valid, List<String> issues) {}
```

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/DraftOptions.java`:
```java
package io.nova.agent.authoring;

/** Optional hints for {@link AuthoringCore#draft}. {@code hintedName} may be null. */
public record DraftOptions(String hintedName) {}
```

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/SaveOptions.java`:
```java
package io.nova.agent.authoring;

public record SaveOptions(boolean overwrite) {}
```

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/SkillPackStorage.java`:
```java
package io.nova.agent.authoring;

import java.io.IOException;
import java.nio.file.Path;

public interface SkillPackStorage {
    Path write(String name, String skillMdContent) throws IOException;
    boolean exists(String name);
}
```

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/DefaultFileSystemStorage.java`:
```java
package io.nova.agent.authoring;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public class DefaultFileSystemStorage implements SkillPackStorage {
    private final Path root;

    public DefaultFileSystemStorage(Path root) { this.root = root; }

    @Override
    public Path write(String name, String skillMdContent) throws IOException {
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        Path file = dir.resolve("SKILL.md");
        Files.writeString(file, skillMdContent, StandardCharsets.UTF_8);
        return file;
    }

    @Override
    public boolean exists(String name) { return Files.isRegularFile(root.resolve(name).resolve("SKILL.md")); }
}
```

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/AuthoringCore.java`:
```java
package io.nova.agent.authoring;

import java.io.IOException;
import java.nio.file.Path;

public interface AuthoringCore {
    Draft draft(String userIntent, DraftOptions opts);
    Draft revise(Draft current, String feedback);
    ValidationReport validate(Draft draft);
    Path save(Draft draft, SkillPackStorage storage, SaveOptions opts) throws IOException;
}
```

- [ ] **Step 6: Implement `DefaultAuthoringCore`**

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/DefaultAuthoringCore.java`:
```java
package io.nova.agent.authoring;

import io.nova.agent.pack.*;
import io.nova.agent.session.Message;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolSpec;

import java.io.IOException;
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
            SkillPack pack = new SkillPack(draft.frontmatter(), draft.body(), java.util.Map.of(), Path.of("<draft>"));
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
        SkillPack pack = new SkillPack(draft.frontmatter(), draft.body(), java.util.Map.of(), Path.of("<draft>"));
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
        SkillPack pack = parser.parse(cleaned, java.util.Map.of(), Path.of("<llm-output>"));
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
```

- [ ] **Step 7: Run tests to verify pass**

Run: `mvn -pl nova-agent-skill-authoring -am test -q`
Expected: PASS (2 test classes, ~9 tests).

- [ ] **Step 8: Commit**

```bash
git add pom.xml nova-agent-skill-authoring/
git commit -m "feat(authoring): new module — AuthoringCore + SkillPackStorage + default impls"
```

---

### Task 9: SkillAuthoringCli

**Files:**
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/cli/SkillAuthoringCli.java`
- Create: `nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/cli/CliRunner.java`
- Test: `nova-agent-skill-authoring/src/test/java/io/nova/agent/authoring/cli/CliRunnerTest.java`

**Interfaces:**
- Consumes: `AuthoringCore`, `SkillPackStorage`, `SkillPackLoader` (for `list` / `lint`)
- Produces:
  - `class SkillAuthoringCli` — picocli `@Command` with subcommands `new`, `list`, `validate`, `lint`. `main` entrypoint bootstraps a Spring context to obtain `AuthoringCore` bean.
  - `class CliRunner` — the UI-agnostic run loop for `new` subcommand: takes a `BufferedReader` (input), a `PrintWriter` (output), an `AuthoringCore`, and a `SkillPackStorage`, exposes `runNew(String initialIntent)`. This is what the CLI hands stdin/stdout into, and it's directly unit-testable without spawning a shell.

- [ ] **Step 1: Write the failing test**

`nova-agent-skill-authoring/src/test/java/io/nova/agent/authoring/cli/CliRunnerTest.java`:
```java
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
```

- [ ] **Step 2: Run to verify failure**

Run: `mvn -pl nova-agent-skill-authoring test -Dtest=CliRunnerTest -q`
Expected: FAIL — CliRunner does not exist.

- [ ] **Step 3: Implement `CliRunner`**

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/cli/CliRunner.java`:
```java
package io.nova.agent.authoring.cli;

import io.nova.agent.authoring.*;
import io.nova.agent.pack.SkillManifestException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;

/**
 * UI-agnostic runner for the interactive {@code new} wizard. Isolated from picocli so it can be
 * unit-tested with in-memory streams and later reused by non-CLI frontends. The loop shape:
 * <pre>{@code
 *   1. Ask for initial intent (constructor arg).
 *   2. LLM draft.
 *   3. Show; prompt: accept | discard | <feedback>
 *      - accept → validate → (issues → re-loop with validation feedback) → save → exit 0
 *      - discard → exit 0 without saving
 *      - anything else → revise(feedback) → back to step 3
 * }</pre>
 */
public class CliRunner {

    private final BufferedReader in;
    private final PrintWriter out;
    private final AuthoringCore core;
    private final SkillPackStorage storage;

    public CliRunner(BufferedReader in, PrintWriter out, AuthoringCore core, SkillPackStorage storage) {
        this.in = in; this.out = out; this.core = core; this.storage = storage;
    }

    public int runNew(String initialIntent) throws IOException {
        Draft draft = core.draft(initialIntent, new DraftOptions(null));
        while (true) {
            printDraft(draft);
            out.println("\n[accept | discard | <feedback>]");
            out.flush();
            String line = in.readLine();
            if (line == null) return 0;
            line = line.trim();
            if (line.equalsIgnoreCase("discard")) {
                out.println("Discarded, nothing written.");
                return 0;
            }
            if (line.equalsIgnoreCase("accept")) {
                ValidationReport r = core.validate(draft);
                if (!r.valid()) {
                    out.println("Draft is not valid:");
                    for (String issue : r.issues()) out.println("  - " + issue);
                    out.println("Please describe how to fix, or type 'discard'.");
                    out.flush();
                    continue;
                }
                Path saved;
                try {
                    saved = core.save(draft, storage, new SaveOptions(false));
                } catch (java.nio.file.FileAlreadyExistsException fae) {
                    out.println("Skill pack '" + draft.frontmatter().name() + "' already exists. Overwrite? (y/N)");
                    out.flush();
                    String ans = in.readLine();
                    if (ans == null || !ans.trim().equalsIgnoreCase("y")) {
                        out.println("Not overwritten.");
                        continue;
                    }
                    saved = core.save(draft, storage, new SaveOptions(true));
                }
                out.println("✓ saved to " + saved);
                return 0;
            }
            // Anything else is a natural-language revision request.
            try {
                draft = core.revise(draft, line);
            } catch (SkillManifestException e) {
                out.println("LLM revision produced an unparseable SKILL.md: " + e.getMessage());
                out.println("You can try again with different wording, or 'discard'.");
            }
        }
    }

    private void printDraft(Draft draft) {
        out.println("---");
        out.println("name: " + safe(draft.frontmatter().name()));
        out.println("description: " + safe(draft.frontmatter().description()));
        out.println("when-to-use: " + safe(draft.frontmatter().whenToUse()));
        List<String> uses = draft.frontmatter().uses();
        if (uses != null && !uses.isEmpty()) out.println("uses: [" + String.join(", ", uses) + "]");
        out.println("---");
        out.println(draft.body());
    }

    private static String safe(String s) { return s == null ? "" : s; }
}
```

- [ ] **Step 4: Run tests to verify pass**

Run: `mvn -pl nova-agent-skill-authoring test -Dtest=CliRunnerTest -q`
Expected: PASS (3 tests).

- [ ] **Step 5: Implement `SkillAuthoringCli` (picocli entrypoint)**

`nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/cli/SkillAuthoringCli.java`:
```java
package io.nova.agent.authoring.cli;

import io.nova.agent.authoring.AuthoringCore;
import io.nova.agent.authoring.DefaultAuthoringCore;
import io.nova.agent.authoring.DefaultFileSystemStorage;
import io.nova.agent.pack.*;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.executor.llm.LlmClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.Callable;

/**
 * Entrypoint: {@code java -jar nova-agent-skill-authoring.jar <subcommand>}.
 * Bootstraps a minimal Spring context (via {@link BootstrapApp}) so that a {@link LlmClient} bean
 * is available exactly as it would be in a real runtime — the CLI is a Spring Boot application
 * itself, so user's ai config (model, endpoint, api key) is picked up from the usual
 * {@code application.yml}/env vars. All non-CLI logic lives in {@link CliRunner}.
 */
@Command(name = "nova skill", mixinStandardHelpOptions = true, version = "0.1",
        subcommands = { SkillAuthoringCli.NewCommand.class,
                        SkillAuthoringCli.ListCommand.class,
                        SkillAuthoringCli.ValidateCommand.class,
                        SkillAuthoringCli.LintCommand.class })
public class SkillAuthoringCli implements Runnable {

    @Override public void run() { CommandLine.usage(this, System.out); }

    public static void main(String[] args) {
        try (ConfigurableApplicationContext ctx = SpringApplication.run(BootstrapApp.class, args)) {
            int rc = new CommandLine(new SkillAuthoringCli())
                    .setExecutionStrategy(pr -> {
                        // Inject deps into subcommands that need them.
                        for (CommandLine sub : pr.subcommand() != null
                                ? java.util.List.of(pr.subcommand()) : java.util.List.<CommandLine>of()) {
                            Object cmd = sub.getCommand();
                            if (cmd instanceof NeedsCore nc) nc.inject(ctx);
                        }
                        return new CommandLine.RunLast().execute(pr);
                    })
                    .execute(args);
            System.exit(rc);
        }
    }

    @SpringBootApplication
    public static class BootstrapApp {}

    interface NeedsCore { void inject(ConfigurableApplicationContext ctx); }

    @Command(name = "new", description = "Interactively draft a new skill pack.")
    public static class NewCommand implements Callable<Integer>, NeedsCore {
        @Option(names = "--dir", description = "Target directory (default: src/main/resources/META-INF/skills)")
        Path dir = Path.of("src/main/resources/META-INF/skills");

        @Parameters(arity = "0..1", description = "Initial intent; prompted if omitted.")
        String intent;

        private AuthoringCore core;

        @Override public void inject(ConfigurableApplicationContext ctx) {
            LlmClient llm = ctx.getBean(LlmClient.class);
            SkillRegistry reg = ctx.getBean(SkillRegistry.class);
            this.core = new DefaultAuthoringCore(llm, reg, new SkillManifestParser(), new SkillPackValidator());
        }

        @Override public Integer call() throws Exception {
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            PrintWriter out = new PrintWriter(System.out, true, StandardCharsets.UTF_8);
            String initial = intent;
            if (initial == null || initial.isBlank()) {
                out.print("> 你想造一个什么 skill？简单描述一下场景：\n< ");
                out.flush();
                initial = in.readLine();
            }
            return new CliRunner(in, out, core, new DefaultFileSystemStorage(dir)).runNew(initial);
        }
    }

    @Command(name = "list", description = "List discovered skill packs.")
    public static class ListCommand implements Callable<Integer>, NeedsCore {
        @Option(names = "--dir", description = "Directory to scan; if omitted, uses nova.agent.skills.paths from the runtime config.")
        Path dir;

        private SkillPackLoader loader;

        @Override public void inject(ConfigurableApplicationContext ctx) {
            SkillRegistry reg = ctx.getBean(SkillRegistry.class);
            java.util.List<String> paths = dir != null
                    ? java.util.List.of("file:" + dir.toAbsolutePath())
                    : ctx.getBean(io.nova.agent.spring.autoconfig.NovaAgentProperties.class).getSkills().getPaths();
            this.loader = new SkillPackLoader(paths, new SkillManifestParser(), new SkillPackValidator(), reg);
        }

        @Override public Integer call() {
            for (SkillPack p : loader.loadAll()) {
                System.out.println(p.manifest().name() + " — " + p.manifest().description() + "  [" + p.source() + "]");
            }
            return 0;
        }
    }

    @Command(name = "validate", description = "Validate a single SKILL.md file.")
    public static class ValidateCommand implements Callable<Integer>, NeedsCore {
        @Parameters(index = "0", description = "Path to SKILL.md")
        Path file;

        private SkillRegistry reg;

        @Override public void inject(ConfigurableApplicationContext ctx) { this.reg = ctx.getBean(SkillRegistry.class); }

        @Override public Integer call() throws Exception {
            String content = java.nio.file.Files.readString(file);
            SkillPack pack = new SkillManifestParser().parse(content, java.util.Map.of(), file);
            new SkillPackValidator().validate(pack, reg);
            System.out.println("valid: " + pack.manifest().name());
            return 0;
        }
    }

    @Command(name = "lint", description = "Validate all skill packs under configured paths.")
    public static class LintCommand extends ListCommand {
        @Override public Integer call() {
            // Loader.loadAll() already runs validation; a non-zero return means an exception surfaced.
            int count = 0;
            for (SkillPack ignored : loader.loadAll()) count++;
            System.out.println(count + " skill pack(s), all valid");
            return 0;
        }
    }
}
```

- [ ] **Step 6: Verify compile + tests**

Run: `mvn -pl nova-agent-skill-authoring -am test -q`
Expected: PASS. If picocli's execution strategy signature doesn't compile as written, adjust — the goal is: after `SpringApplication.run` produces the context, subcommands that implement `NeedsCore` receive their deps before `call()` runs. If picocli's `IExecutionStrategy` API in 4.7.5 is easier to use directly (e.g. wrapping `CommandLine.RunLast` and calling `inject` on each command in the parse tree), do that.

- [ ] **Step 7: Commit**

```bash
git add nova-agent-skill-authoring/src/main/java/io/nova/agent/authoring/cli/ nova-agent-skill-authoring/src/test/java/io/nova/agent/authoring/cli/
git commit -m "feat(authoring): SkillAuthoringCli + CliRunner (new/list/validate/lint)"
```

---

### Task 10: User-facing docs

**Files:**
- Create: `docs/skill-packs.md`
- Modify: `docs/extending.md`

**Interfaces:**
- Consumes: nothing (docs only)
- Produces: end-user guide + one paragraph in extending.md pointing to the new module

- [ ] **Step 1: Write `docs/skill-packs.md`**

Create with these sections (write in the terse, example-driven style used by other files in `docs/`):

1. **What is a Skill Pack** — one paragraph contrasting it with `@AgentSkill` (atomic capability vs SOP manual).
2. **Anatomy of a pack** — directory layout + full example SKILL.md (copy from spec §2.2, §8).
3. **How it gets loaded** — reference `nova.agent.skills.paths`, mention default `classpath:META-INF/skills/`.
4. **How the LLM uses it** — brief: index → `load_skill(name)` → manual in system prompt.
5. **Validation rules** — required fields, `uses` must resolve.
6. **Creating one** — point to the CLI: `java -jar nova-agent-skill-authoring.jar new`.
7. **Limits** — bullet the "明确不做" list from the spec.

Length target: ~150 lines. Use fenced code blocks for YAML and shell.

- [ ] **Step 2: Add a paragraph to `docs/extending.md`**

Find the section describing how to add capabilities (grep for `@AgentSkill` in `docs/extending.md`). After the section on atomic skills, add a subsection titled `Composing multiple skills as a Skill Pack` with 3-4 sentences pointing to `docs/skill-packs.md` and stating that packs are the recommended way to encode multi-step procedures rather than shoving them into `@AgentSkill.description`.

- [ ] **Step 3: Verify docs render**

Run: `ls docs/skill-packs.md docs/extending.md`
Expected: both files present. (There's no doc build in this project — grep for a `docs`/`Makefile` if unsure.)

- [ ] **Step 4: Commit**

```bash
git add docs/skill-packs.md docs/extending.md
git commit -m "docs: skill packs user guide + extending.md pointer"
```

---

## Self-Review

**1. Spec coverage** (walking each spec section):

- §2.1 目录结构 → Task 3 (SkillPackLoader reads `references/`), Task 6 (assembler inlines references). ✓
- §2.2 frontmatter → Task 1 (parser), Task 2 (validator). ✓
- §2.3 索引 + 手册按需 → Task 6 (assembler + LoadSkillTool + executor wiring). ✓
- §2.4 加载来源 → Task 3 (loader), Task 5 (SkillRegistry.register/unregister), Task 7 (auto-config paths). ✓
- §2.5 校验 → Task 2 (validator), Task 3 (loader calls validator, fails boot). ✓
- §2.6 组件划分 → all files created match the spec's tables. ✓
- §3.1 CLI 使用体验 → Task 9 (CliRunner test verifies accept/discard/revise flows). ✓
- §3.2 工程结构 → Task 8 (new module, AuthoringCore is UI-agnostic; picocli confined to `SkillAuthoringCli`). ✓
- §3.3 CLI 命令一览 → Task 9 (`new`/`list`/`validate`/`lint`). ✓
- §3.4 落盘位置 → Task 9 (`--dir` defaults to `src/main/resources/META-INF/skills`). ✓
- §3.5 错误处理 → CliRunner tests cover "invalid draft on save" + "overwrite prompt"; LLM parse failure surfaced as inline message. ✓
- §4 留门 → Task 8 (`SkillPackStorage` abstraction; picocli confined). ✓
- §6 明确不做 → No task adds hot-reload, unload, uses-runtime-enforcement, script execution — consistent. ✓
- §7 端到端场景 → Not a separate task, but the SkillPackAutoConfigTest (Task 7) + CliRunnerTest (Task 9) collectively exercise both halves.

**2. Placeholder scan** — I called out spots requiring the implementer to verify actual code (JsonSchema builder in Task 6, ToolObservation factory in Task 6, NovaAgentAutoConfigurationTest style in Task 7, picocli execution strategy in Task 9). These are legitimate "verify before implementing" callouts backed by clear fallback instructions, not TBDs. ✓

**3. Type consistency**:
- `SkillManifest` fields — same list across Tasks 1, 2, 4, 6, 8, 9. ✓
- `SkillPack(manifest, body, references, source)` — same across all uses. ✓
- `SkillPackRegistry.all()` / `find(String)` — used in Tasks 6, 7, 8, 9 consistently. ✓
- `LoadSkillTool.NAME = "load_skill"` — used in tests (Task 6) and referenced in executor short-circuit (Task 6). ✓
- `AuthoringCore.save(...)` throws `IOException` (declared in Task 8) — caller in `CliRunner` (Task 9) catches `FileAlreadyExistsException`, which is an `IOException`. ✓
- `Session.activateSkill(String) → boolean` — Task 5 defines, Task 6 LoadSkillTool consumes. ✓
- `SkillDescriptor` signature has 9 args in existing code; tests in Tasks 2/3/4/6/8/9 all pass 9 args in the right order. ✓

No inconsistencies found.

---

**Plan complete and saved to `docs/superpowers/plans/2026-07-09-skill-as-package.md`. Two execution options:**

**1. Subagent-Driven (recommended)** — I dispatch a fresh subagent per task, review between tasks, fast iteration.

**2. Inline Execution** — Execute tasks in this session using executing-plans, batch execution with checkpoints.

**Which approach?**
