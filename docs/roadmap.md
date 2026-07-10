# Nova Agent Roadmap

This roadmap tracks what's shipped, what's planned, and the design intent behind each area.
Items move **Considering → Planned → In progress → Shipped**. Dates are indicative, not
commitments.

The project is organized in three capability layers. Roadmap progress is tracked per
layer so you can see where investment is concentrated.

```
Layer 3 — Skill Authoring        (CLI shipped · Web console planned)
Layer 2 — Skill Packs (SOPs)     (runtime shipped · hot-reload + runtime enforcement planned)
Layer 1 — Atomic Skills          (shipped · stable)
```

---

## Layer 1 — Atomic Skills

`@AgentSkill` / `@AgentSkillGroup` / `@Param` / `@Example`. The reflective tool layer that
turns Spring beans into JSON-Schema'd tools the LLM calls via Spring AI. Stable foundation;
most work here is hardening rather than new surface.

### Shipped

- [x] Annotation-driven skills with automatic JSON Schema generation (records, enums,
      generics, `Optional<T>`, `Map`, arrays).
- [x] ReAct loop with bounded turns, parallel tool calls, per-skill timeouts, and
      `RETURN_TO_MODEL` / `FAIL_FAST` error policies.
- [x] Streaming `Flux<AgentEvent>` responses (SSE-ready).
- [x] Session memory (in-memory, Caffeine, TTL + rolling window).
- [x] `SkillGuard` SPI for per-user visibility and per-invocation authorization (RBAC).
- [x] Pluggable SPI across the stack: executor, store, guard, LLM client, listeners.
- [x] Micrometer metrics + structured event stream.

### Planned

- [ ] **Persistent Session Store** — JDBC and Redis `SessionStore` implementations so
      sessions survive restarts and scale horizontally. SPI exists; only the default
      in-memory impl ships today.
- [ ] **Native OpenTelemetry Spans** — emit a `chat → turn → llm.call / tool.call` span
      tree alongside the existing Micrometer metrics, for direct OTel/Langfuse export.

---

## Layer 2 — Skill Packs

`SKILL.md`-based reusable SOPs the LLM loads on demand via the `load_skill(name)` tool.
A pack's manual guides the model to combine Layer-1 atomic skills; the pack itself
executes no code. [Guide](skill-packs.md) ·
[Spec](superpowers/specs/2026-07-09-skill-as-package-design.md).

### Shipped

- [x] `SKILL.md` frontmatter (`name` / `description` / `when-to-use` / `uses` / `examples`)
      + Markdown body, parsed and validated at startup.
- [x] Load-time validation: required fields non-blank; every `uses` entry must exist in the
      atomic `SkillRegistry` (fail-fast at boot).
- [x] On-demand activation: `load_skill(name)` system tool injects the manual + `references/`
      into the session's system prompt, stored on `Session.activeSkills`.
- [x] Classpath discovery via `ClasspathSkillMdDiscoverer` SPI + Spring
      `PatternResolverDiscoverer` — auto-discovers packs in jars (no `index` file needed),
      reads bundled `references/`, and stores sources as `URI` (Windows-safe for
      `jar:file:…!/…` URLs).
- [x] Ordered `nova.agent.skills.paths` with same-name override + WARN.

### Planned

- [ ] **Hot-reload + `unload_skill`** — watch configured paths for changes and live
      register/unregister packs. The `SkillRegistry.register/unregister` default methods
      and the discoverer SPI are already in place as the seam; a mutable registry impl and
      the file watcher remain.
- [ ] **Runtime `uses` enforcement** — optionally enforce that, while a pack is active, the
      model may only call atomic skills declared in that pack's `uses`. Two strictness
      levels planned: soft (WARN + event) and hard (deny the tool call). Today `uses` is
      documentation + load-time validation only — a deliberate first-release choice.
- [ ] **Pack versioning** — beyond same-name override + WARN. Likely a `version` field plus
      a resolution policy when multiple versions of a pack are present.

### Considering

- **Pack-to-pack composition** — letting one loaded pack's manual reference another pack
  by name (nested `load_skill`). First release is deliberately flat to keep behavior
  statically analyzable; revisit once real workflows demand it.
- **Pack-scoped examples in the index** — today `examples` are advisory only (not injected
  at runtime). Possibly surface a one-line example in the index to improve recall, at a
  token cost.

---

## Layer 3 — Skill Authoring

Tools that create and maintain skill packs. Today: a developer-facing CLI. Future: a Web
console for non-developers.

### Shipped (Layer 3-A: CLI)

- [x] UI-agnostic `AuthoringCore` (`draft` / `revise` / `validate` / `save`) reusing the
      runtime `LlmClient` SPI, so the authoring wizard inherits the user's real model config.
- [x] `SkillPackStorage` abstraction with a filesystem default — the seam a future DB-backed
      store will implement.
- [x] `nova-agent-skill-authoring` module with picocli CLI: `new` (interactive LLM-driven
      wizard), `list`, `validate`, `lint`. `picocli` is confined to a single class so the
      core stays reusable by non-CLI frontends.

### Planned (Layer 3-C: Web Console)

- [ ] **Skill Pack Web Console** — a management UI that reuses `AuthoringCore` +
      `SkillPackValidator` + `SkillPackStorage` to let operators/product author packs without
      a terminal. Requires a DB-backed `SkillPackStorage` and an auth/audit layer; the core
      abstractions are already shaped for it.

### Considering

- **Usage-driven pack suggestion** — observe stable tool-call patterns across real
  conversations and propose draft packs for human review. Higher-risk (needs trace storage
  and a review workflow); revisit once there's enough usage data.

---

## Cross-cutting

### Planned

- [ ] **MCP Support** — expose Nova skills as MCP tools, and/or consume external MCP servers
      as skills.
- [ ] **Multi-Agent / Handoff** — first-class agent-to-agent routing and delegation.
- [ ] **Workflow Engine** — structured multi-step orchestration beyond the free-form ReAct
      loop (conditions, retries, compensation). Likely intersects with pack composition.
- [ ] **Human-in-the-loop** — pause the loop for explicit approval on irreversible skills.
- [ ] **RAG** — retrieval-augmented generation as a first-class skill shape.
- [ ] **Agent Evaluation** — replay and scoring harness for agent behavior against labeled
      scenarios.

### Considering

- **Spring AI provider matrix** — formalize tested-against versions for Ollama / Azure /
  Anthropic / Bedrock beyond the OpenAI-compatible default.
- **Native images** — GraalVM reachability metadata for the starter.

---

## Platform

Nova Agent targets **Spring Boot 4.1 / Spring Framework 7 / Java 21+** with **Spring AI 2.0**.
(Spring AI 2.0 is not compatible with Spring Boot 3.x — it requires Boot 4.0/4.1 + Java 21.)

> **Jackson note.** Spring Boot 4 auto-configures Jackson 3 (`tools.jackson`). Nova's schema
> generation and skill invocation use Jackson 2 (`com.fasterxml.jackson.databind.ObjectMapper`),
> resolved via `ObjectProvider.getIfUnique(...)` — it uses the application's unique Jackson 2
> `ObjectMapper` if present, otherwise falls back to a plain `new ObjectMapper()`. The two
> Jackson majors coexist on the classpath (different packages) without conflict; Spring AI
> continues to use Jackson 3 internally.

> **Skill registration timing.** `novaSkillRegistry` is a `LazySkillRegistry` that re-reads the
> `SkillBeanPostProcessor` on each call, because the registry bean is created during singleton
> pre-instantiation — before every `@AgentSkill` bean has been post-processed. `uses` validation
> for skill packs runs in a `SmartInitializingSingleton` after all singletons are instantiated,
> so it sees the complete registry. Both preserve fail-fast-at-boot.

---

## Versioning & releases

Nova Agent follows [Semantic Versioning](https://semver.org/). The current development
version is `0.1.0-SNAPSHOT`. The skill-as-package layer will land in the `0.2.0` line; see
[`CHANGELOG.md`](../CHANGELOG.md) for per-change detail.

Layers 1–2 and the Layer 3-A CLI are considered API-stable for a `0.x` release: breaking
changes will be signaled with `@Deprecated` and a migration note in the CHANGELOG for at
least one minor cycle before removal.
