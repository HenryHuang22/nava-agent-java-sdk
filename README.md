<div align="center">

# Nova Agent

**Annotation-first AI Agents for Spring Boot.**
**Turn your beans into tools — run ReAct loops on Spring AI.**

[![Java](https://img.shields.io/badge/Java-21+-ED8B00?logo=openjdk&logoColor=white)](#)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1+-6DB33F?logo=springboot&logoColor=white)](#)
[![Spring AI](https://img.shields.io/badge/Spring%20AI-2.0%20GA-6DB33F?logo=spring&logoColor=white)](#)
[![License](https://img.shields.io/badge/License-Apache%202.0-007EC6)](#license)
[![Maven Central](https://img.shields.io/badge/Maven%20Central-coming%20soon-lightgrey)](#)
[![CI](https://img.shields.io/badge/CI-coming%20soon-lightgrey)](#)

</div>

Nova Agent scans your `@AgentSkill` methods at startup, derives their JSON Schemas from
Java types, and drives a **Reason + Act loop** (LLM → tool calls → observations → repeat)
over [Spring AI](https://docs.spring.io/spring-ai/). You write ordinary Spring beans and
call an injected `AgentService`. Nova handles the rest: streaming, memory, timeouts,
parallel tool calls, retries, metrics, and authorization.

```java
@Service
class OrderSkills {

    @AgentSkill(description = "Refund an order by id")
    public String refund(@Param(description = "order id") String orderId) {
        return "refunded:" + orderId;        // ← plain business logic
    }
}
```

That bean is now a tool an LLM can call. No handlers, no function wrappers, no glue code.

**Two layers of capability.** `@AgentSkill` methods are *atomic* tools. On top of them,
**Skill Packs** (`SKILL.md` directories) let you ship reusable multi-step SOPs the LLM
loads on demand via a `load_skill(name)` tool — the manual guides the model to combine
your atomic skills, without executing any code itself. Author packs by hand or co-draft
them with the LLM via the `nova skill new` CLI.

---

## Why Nova Agent?

Most agent frameworks make you hand-wire tools, schemas, prompts, and an event loop.
Nova Agent treats your existing Spring application as the source of truth:

- **Annotation-first** — a single `@AgentSkill` describes a tool; parameters and return
  types become a JSON Schema automatically.
- **Zero boilerplate** — no `FunctionCallback`, no manual schema JSON, no orchestration
  code. Annotate a bean, inject `AgentService`, ship.
- **Production ready** — bounded parallelism, per-skill timeouts, retries, error
  policies (`RETURN_TO_MODEL` / `FAIL_FAST`), session memory, and authorization guards.
- **Spring-native** — built on Spring Boot 3.2 and Spring AI 2.0, with auto-configuration
  and `@ConditionalOnMissingBean` SPIs that back off the moment you supply your own.
- **OpenAI-compatible** — runs against any Spring AI model: OpenAI, Azure OpenAI, Ollama,
  Anthropic, and more.

> If your business logic already lives in Spring beans, Nova Agent turns it into an agent
> without rewiring your codebase.

---

## Features

✅ **Annotation-driven Skills** — `@AgentSkill`, `@Param`, `@AgentSkillGroup`, `@Example`
✅ **Automatic JSON Schema Generation** — records, enums, generics, `Optional<T>`, `Map`, arrays
✅ **Skill Packs (SOPs)** — ship `SKILL.md` directories; the LLM loads them on demand via `load_skill`
✅ **Skill Authoring CLI** — `nova skill new` co-drafts a `SKILL.md` with you and the LLM
✅ **Spring AI Integration** — OpenAI / Ollama / Azure / any Spring AI provider
✅ **Streaming Responses** — `Flux<AgentEvent>` for SSE controllers
✅ **Session Memory** — per-session history with TTL + rolling message window
✅ **ReAct Loop** — LLM ⇄ tool calls ⇄ observations, with bounded turns
✅ **Parallel Tool Calls** — multiple skills per turn, bounded & timeout-protected
✅ **Tool Guard** — hide skills per user and authorize each invocation (`SkillGuard`)
✅ **Error Policies** — feed errors back to the model, or fail fast on irreversible skills
✅ **Pluggable SPI** — swap the executor, store, guard, LLM client, and listeners
✅ **Observability** — Micrometer metrics + a structured event stream (OTel / Langfuse-ready)

---

## Architecture

```
 ┌─────────────────────────────────────────────────────────────┐
 │                      Your Spring Boot App                    │
 │                                                              │
 │   Controller ──▶ AgentService                                │
 │                     │                                        │
 │                     ▼                                        │
 │            ┌──────────────────┐       OpenAI / Ollama        │
 │   memory   │   ReAct Executor │──────▶  (any Spring AI model)│
 │   ◀──────  │  LLM ⇄ Tool calls│◀──────   tool-calls / text   │
 │            └────────┬─────────┘                              │
 │                     │                                        │
 │      ┌──────────────┼──────────────┐                         │
 │      ▼              ▼              ▼                         │
 │  SessionStore   SkillGuard    Observability                  │
 │  (history/TTL)  (authorize)   (Micrometer / logs)            │
 │                     │                                        │
 │                     ▼                                        │
 │            ┌──────────────────┐                              │
 │            │  Tool Registry   │   ← @AgentSkill methods,     │
 │            │   JSON Schemas   │     discovered at startup     │
 │            └────────┬─────────┘                              │
 │                     ▼                                        │
 │            Your @Service beans  (plain Java business code)   │
 └─────────────────────────────────────────────────────────────┘
```

`nova-agent-core` holds the framework (annotations, schema, registry, events, SPIs) with
**no Spring dependency**. `nova-agent-spring-boot-starter` adds auto-configuration, the
Spring AI adapter, an in-memory session store, and the Micrometer + logging listeners.

---

## Quick Start

Up and running in under three minutes.

**0. Prerequisites** — Nova Agent targets **Java 21+** and **Spring Boot 4.1** (Spring AI 2.0
requires Boot 4.x + Java 21; it is not compatible with Boot 3.x). Point Maven at a JDK 21
toolchain before building:

```bash
# macOS (Corretto 21 example) — adjust to your JDK location
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
mvn -version   # confirm "Java version: 21"
```

If you use [jenv](https://www.jenv.io/) or [SDKMAN](https://sdkman.io/), a `.java-version`
file is included in the repo — `jenv local` / `sdk env` will pick 21 automatically.

**1. Add the starter** — plus an OpenAI model starter and WebFlux for SSE:

```xml
<dependency>
  <groupId>io.nova</groupId>
  <artifactId>nova-agent-spring-boot-starter</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency>
  <groupId>org.springframework.ai</groupId>
  <artifactId>spring-ai-starter-model-openai</artifactId>
</dependency>
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-webflux</artifactId>
</dependency>
```

**2. Configure a model** in `application.yml`:

```yaml
spring:
  ai:
    openai:
      api-key: ${OPENAI_API_KEY}
      chat:
        options:
          model: gpt-4o-mini

nova:
  agent:
    max-turns: 6
    system-prompt: |
      You are a helpful customer-support agent. Call skills when needed.
```

**3. Annotate a skill** — each `@AgentSkill` method becomes a callable tool:

```java
@Service
class OrderSkills {

    @AgentSkill(description = "Refund an order by id")
    public String refund(@Param(description = "order id") String orderId) {
        return "refunded:" + orderId;
    }
}
```

**4. Expose the agent** and start chatting:

```java
@RestController
@RequestMapping("/agent")
class ChatController {

    private final AgentService agent;

    ChatController(AgentService agent) { this.agent = agent; }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<AgentEvent> chat(@RequestBody Map<String, String> body) {
        String sessionId = body.getOrDefault("sessionId", UUID.randomUUID().toString());
        return agent.streamChat(sessionId, body.get("prompt"));
    }
}
```

> **Compile flag:** Nova reads real parameter names, so build with `-parameters`
> (the parent POM sets `<parameters>true</parameters>` for you). Without it, annotate each
> parameter with `@Param(name = "...")` — or the app fails fast with a clear message.

---

## Example

A complete request → response, end to end:

```bash
curl -N -X POST http://localhost:8080/agent/chat \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"s1","prompt":"Please refund order ORD-42"}'
```

The SSE stream (`-N` disables buffering) emits a tree of events per turn:

```
data:{"type":"TOOL_CALL_START","skillName":"refund","args":{"orderId":"ORD-42"}}
data:{"type":"TOOL_CALL_END","skillName":"refund","result":"refunded:ORD-42","durationMs":7}
data:{"type":"TOKEN_DELTA","text":"Done!"}
data:{"type":"TOKEN_DELTA","text":" I've refunded order ORD-42."}
data:{"type":"FINISHED","turns":1,"usage":{"input":120,"output":18}}
```

Prefer blocking? Call `agent.chat(sessionId, prompt)` and get a `ChatResponse` once the
loop completes — no streaming.

A full runnable app (three skills + SSE controller) lives in
[`examples/refund-demo`](examples/refund-demo).

### Skill Packs — reusable SOPs on top of your skills

When a task needs a *procedure* (query → check eligibility → refund, with branch rules
and a tone guide), encode it as a **Skill Pack** instead of stuffing it into a
`@AgentSkill` description. A pack is a directory with a `SKILL.md`:

```
src/main/resources/META-INF/skills/refund-flow/
├── SKILL.md              # frontmatter (name/description/when-to-use/uses) + manual body
└── references/           # extra material inlined into the manual when loaded
    └── policy.md
```

Each turn the LLM sees a compact index of available packs. When a user request matches a
pack's `when-to-use`, the model calls the built-in `load_skill(name)` tool; Nova injects
the manual into the session's system prompt from that turn on, and the model follows it to
combine your atomic `@AgentSkill`s. Packs never execute code.

**Author packs with the CLI.** The `nova-agent-skill-authoring` module embeds an interactive
wizard into your Spring Boot app. Run it from your app (so it reuses your `application.yml`
model config and your registered skills):

```bash
mvn -pl your-app spring-boot:run \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none nova-skill new"
```

Subcommands: `new` (co-draft a pack with the LLM), `list`, `validate <SKILL.md>`, `lint`.
Add `nova-agent-skill-authoring` as a dependency of your app to enable it. See
[`docs/skill-packs.md`](docs/skill-packs.md) and the
[`refund-flow`](examples/refund-demo/src/main/resources/META-INF/skills/refund-flow) demo pack.

---

## Modules

| Module | Purpose |
| --- | --- |
| **`nova-agent-core`** | Annotations, JSON-Schema generation, skill registry, skill pack loader/validator, events, and SPIs. **No Spring dependencies.** |
| **`nova-agent-spring-boot-starter`** | Auto-configuration, the Spring AI adapter, skill-pack discovery (Spring classpath scan), an in-memory session store, and the Micrometer + logging listeners. |
| **`nova-agent-skill-authoring`** | UI-agnostic `AuthoringCore` + a picocli CLI (`nova skill new/list/validate/lint`) to co-draft `SKILL.md` packs with the LLM. |
| **`examples/refund-demo`** | A runnable Spring Boot app with three skills, an SSE endpoint, and a `refund-flow` skill pack. |

---

## How It Works

Nova Agent runs a **ReAct** loop: the model reasons about which tool to call, the
executor invokes it, the result is fed back as an *observation*, and the loop repeats
until the model answers without requesting a tool (or `max-turns` is hit).

```
Controller     AgentService        ReAct Executor              LLM               Skill (@AgentSkill)
   │  POST prompt │                    │                        │                       │
   │─────────────▶│ streamChat(session)│                        │                       │
   │              │───────────────────▶│                        │                       │
   │              │                    │  tools + history       │                       │
   │              │                    │───────────────────────▶│                       │
   │              │                    │   "call refund(ORD-42)"│                       │
   │              │                    │◀───────────────────────│                       │
   │              │                    │  ToolCallStart         │                       │
   │              │                    │  invoke(orderId) ─────────────────────────────▶│
   │              │                    │  ToolCallEnd(result)◀──────────────────────────│
   │              │                    │  feed observation      │                       │
   │              │                    │───────────────────────▶│                       │
   │              │                    │   final answer         │                       │
   │              │                    │◀───────────────────────│                       │
   │  Flux<AgentEvent> (SSE)           │  Finished(turns, tokens)                        │
   │◀─────────────│◀───────────────────│                                                │
```

Every step is surfaced as a typed `AgentEvent` on the stream:

| Event | Meaning |
| --- | --- |
| `TokenDelta(text)` | A streamed chunk of assistant text. |
| `AssistantMessage(content, toolCalls)` | The full message + any requested tool calls. |
| `ToolCallStart(id, skillName, args)` | A skill is about to run. |
| `ToolCallEnd(id, skillName, result, error, durationMs)` | A skill finished (or threw). |
| `Finished(finalAnswer, turns, usage)` | Normal completion. |
| `Failed(reason, cause)` | Loop failed (`MAX_TURNS`, `FAIL_FAST:<skill>`). |
| `Cancelled` | The stream was cancelled. |

---

## Configuration

All keys live under the `nova.agent.*` prefix. Defaults are shown.

```yaml
nova:
  agent:
    max-turns: 8                     # cap on ReAct iterations
    parallel-tool-calls: 8           # max concurrent skill executions per turn
    system-prompt: "You are a helpful Nova Agent. Call skills when needed."
    session:
      store: in-memory               # built-in store (swap via SessionStore SPI)
      ttl: 30m                       # session TTL (Caffeine expiry)
      max-messages: 50               # rolling message window per session
    streaming:
      enabled: true
    executor:
      thread-pool-size: 16           # core pool for per-turn workers
    tool:
      timeout: 30s                   # default per-skill timeout (override: @AgentSkill(timeoutMs=...))
    skills:
      paths:                         # where skill packs are loaded from (ordered; later wins on name clash)
        - classpath:META-INF/skills/
    logging:
      enabled: true                  # toggle the built-in INFO logging listener
```

| Key | Controls |
| --- | --- |
| `max-turns` | Safety cap on reasoning iterations before `Failed("MAX_TURNS")`. |
| `parallel-tool-calls` | How many skills may run concurrently within one turn. |
| `session.ttl` / `session.max-messages` | Memory bounds: inactivity expiry and rolling history window. |
| `tool.timeout` | Per-skill wall clock; overridable per skill via `timeoutMs`. |
| `skills.paths` | Ordered list of `classpath:` / `file:` roots scanned for skill packs at startup. |
| `logging.enabled` | Turn the built-in INFO logging listener on/off. |

---

## Extension Points

Every moving part is a Spring bean registered with `@ConditionalOnMissingBean`.
Declare your own `@Bean` of the same type and the auto-configuration backs off.

| SPI | Package | Default impl | Override to… |
| --- | --- | --- | --- |
| `AgentExecutor` | `io.nova.agent.spi` | `SpringAiAgentExecutor` | Replace the loop (chain-of-thought, human-in-the-loop, evaluation recorder). |
| `SessionStore` | `io.nova.agent.spi` | `InMemorySessionStore` (Caffeine) | Persist sessions to JDBC, Redis, or a custom cache. |
| `SkillGuard` | `io.nova.agent.spi` | `AllowAllSkillGuard` | Hide skills per user and authorize each invocation (RBAC / ownership). |
| `SkillPackRegistry` | `io.nova.agent.pack` | `InMemorySkillPackRegistry` | Serve packs from a DB or remote store instead of the filesystem. |
| `ClasspathSkillMdDiscoverer` | `io.nova.agent.pack` | `PatternResolverDiscoverer` (Spring scan) | Customize how `classpath:` packs are discovered (e.g. custom classloader). |
| `SkillPackStorage` | `io.nova.agent.authoring` | `DefaultFileSystemStorage` | Route the authoring CLI's `save` to a DB / object store (Web console reuse). |
| `AgentEventListener` | `io.nova.agent.event` | `Logging` + `Metrics` listeners | Add audit, push to a frontend, or ship to an external sink. |
| `LlmClient` | `io.nova.agent.spring.executor.llm` | `SpringAiLlmClient` (+ retry) | Talk to a non-Spring-AI provider, add caching, or PII scrubbing. |

```java
@Configuration
public class NovaOverrides {

    // Persistent sessions → JDBC
    @Bean
    public SessionStore novaSessionStore(DataSource ds, ObjectMapper m, NovaAgentProperties p) {
        return new JdbcSessionStore(ds, m, p.getSession().getMaxMessages());
    }

    // RBAC over which skills each user may call
    @Bean
    public SkillGuard novaSkillGuard(UserRoleResolver roles) {
        return new RoleBasedSkillGuard(roles);
    }

    // Audit successful skill calls alongside the built-in listeners
    @Bean
    public AgentEventListener auditListener(AuditClient audit) {
        return new AuditAgentEventListener(audit);
    }
}
```

You can replace **every** component — the executor, store, guard, LLM client, and all
listeners — without touching Nova's internals. See [`docs/extending.md`](docs/extending.md).

---

## Observability

Nova Agent emits a structured `AgentEvent` stream and feeds every event to its listeners.
Ship metrics, logs, and traces to your existing stack.

- 📊 **Micrometer metrics** — auto-registered when a `MeterRegistry` exists (add Actuator).
  Counters (`nova.agent.chat`, `nova.agent.turn`, `nova.agent.llm.tokens`), a distribution
  summary for turns-per-chat, and a timer per skill call
  (`nova.agent.tool.call`, tagged `skill` + `outcome=success|error|denied`).
- 📈 **OpenTelemetry / Langfuse** — metrics export via any Micrometer backend (Prometheus,
  OTLP, Datadog). The event stream maps directly to a span tree
  (`chat → turn → llm.call / tool.call`); native OTel span emission is on the roadmap.
- 🪵 **Structured logging** — a built-in listener logs tool calls, completions, and failures
  at INFO, gated by `nova.agent.logging.enabled`.
- 🔍 **Custom listeners** — implement `AgentEventListener` to push events to an audit store,
  a WebSocket, or a frontend live feed.

```bash
# Read a metric straight from Actuator
curl -s localhost:8080/actuator/metrics/nova.agent.tool.call | jq .
```

---

## Documentation

| Guide | What's inside |
| --- | --- |
| 🚀 [Getting Started](docs/getting-started.md) | Fuller setup, running the demo, troubleshooting. |
| 🏷️ [Annotations Reference](docs/annotations.md) | Every annotation, the supported-type table, JSON Schema examples. |
| 📦 [Skill Packs](docs/skill-packs.md) | `SKILL.md` anatomy, loading, the `load_skill` flow, CLI authoring, limits. |
| 🧩 [Extending Nova (SPIs)](docs/extending.md) | `@Bean` overrides for executor, store, guard, listeners, LLM client. |
| 🔐 [Security (SkillGuard)](docs/security.md) | Hide skills per user and enforce ownership. |
| 📊 [Observability](docs/observability.md) | Metric names/tags, span tree, logging listener, custom listeners. |
| 🗺️ [Roadmap](docs/roadmap.md) | Shipped vs. planned, by layer, with design intent. |

---

## Roadmap

A short view — the full themed roadmap with design intent lives in
[`docs/roadmap.md`](docs/roadmap.md).

**Shipped**

- [x] Annotation Skills (`@AgentSkill`, `@Param`, `@Example`)
- [x] Automatic JSON Schema Generation
- [x] Streaming Chat (`Flux<AgentEvent>`)
- [x] Session Memory (in-memory, Caffeine)
- [x] Micrometer Metrics
- [x] Pluggable SPI (executor / store / guard / LLM / listeners)
- [x] Tool Guard (RBAC via `SkillGuard`)
- [x] Skill Packs — `SKILL.md` SOPs loaded on demand via `load_skill`
- [x] Skill Authoring CLI — `nova skill new/list/validate/lint`
- [x] Classpath skill-pack discovery (Spring pattern resolver; jar-safe, Windows-safe)

**In progress / planned**

- [ ] Skill Pack Web Console (Layer 3-C — reuses `AuthoringCore`, UI on top)
- [ ] Skill Pack hot-reload + `unload_skill` (the `register/unregister` seam is already in place)
- [ ] Runtime `uses` enforcement (soft/hard guardrails on which atomic skills a pack may call)
- [ ] Persistent Session Store (JDBC / Redis)
- [ ] Native OpenTelemetry Spans
- [ ] MCP Support
- [ ] Multi-Agent / Handoff
- [ ] Workflow Engine
- [ ] Human-in-the-loop
- [ ] RAG
- [ ] Agent Evaluation

---

## Contributing

Contributions are welcome — bug reports, fixes, features, and docs all count.

1. **Fork & clone** the repo.
2. **Build** from the root: `mvn -q -DskipTests=false clean install`.
3. **Run the demo**: `mvn -pl examples/refund-demo spring-boot:run`.
4. **Branch** off `main`, keep commits focused, and **add tests** for new behavior.
5. **Open a PR** describing the change and the motivation.

Guidelines:

- Keep the framework dependency-free in `nova-agent-core` — Spring stays in the starter.
  `picocli` stays confined to `SkillAuthoringCli` in `nova-agent-skill-authoring` so the
  authoring core stays reusable by non-CLI frontends.
- Preserve the `-parameters` compile flag and fail-fast startup diagnostics.
- Follow the existing style: records over getters, interfaces over classes, clear Javadoc.
- Document SPI changes in [`docs/extending.md`](docs/extending.md).

---

## License

Nova Agent is released under the **[Apache License 2.0](LICENSE)**.

<div align="center">

<sub>Built for Java developers who want agents that feel like the rest of their Spring app.</sub>

</div>
