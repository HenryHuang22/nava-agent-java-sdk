# Nova Agent

Turn a Spring Boot application into an LLM agent by annotating bean methods. Nova Agent runs a ReAct loop
(LLM → tool calls → observations → repeat) over Spring AI, scanning your `@AgentSkill` methods at startup
and exposing an `AgentService` you call from your own controllers.

- **Java 17+**
- **Spring Boot 3.2.x** and **Spring AI 2.0.0 GA** (via `spring-ai-bom`)
- **Reactor** streaming (`Flux<AgentEvent>`) for SSE controllers
- **Micrometer** metrics and pluggable observability
- **Pluggable SPIs**: `AgentExecutor`, `SessionStore`, `SkillGuard`, `AgentEventListener`, `LlmClient`

## Modules

| Module | Purpose |
| --- | --- |
| `nova-agent-core` | Annotations, JSON-Schema generation, skill registry, events, SPIs. No Spring dependencies. |
| `nova-agent-spring-boot-starter` | Auto-configuration, Spring AI adapter, in-memory session store, Micrometer + logging listeners. |
| `examples/refund-demo` | A runnable Spring Boot app with three skills and an SSE endpoint. |

## 5-minute quickstart

**1. Add the starter** (and an OpenAI model starter) to your Spring Boot app:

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

The version is managed by the `spring-ai-bom` (2.0.0); pull Nova's parent BOM or set the version explicitly.

**2. Configure an LLM provider** in `application.yml`:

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

**3. Annotate a bean** — each `@AgentSkill` method becomes a tool the model can call:

```java
@Service
class OrderSkills {

    private final Map<String, String> db = new ConcurrentHashMap<>();

    @AgentSkill(description = "Refund an order by id")
    public String refund(@Param(description = "order id") String orderId) {
        // your business logic
        return "refunded:" + orderId;
    }
}
```

**4. Call the agent from a controller:**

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

`POST /agent/chat` now streams `AgentEvent`s as Server-Sent Events. See
[`examples/refund-demo`](examples/refund-demo) for the complete runnable app.

## Compile flag

Nova reads real parameter names, so compile with `-parameters`. The parent POM's
`maven-compiler-plugin` already sets `<parameters>true</parameters>`. If you build
without it, annotate every parameter with `@Param(name = "...")` or the app will
fail to start with a clear message.

## Events you'll see on the stream

`AgentEvent` is a sealed interface. The executor emits (in order):

| Event | Meaning |
| --- | --- |
| `TokenDelta(text)` | A chunk of assistant text (streaming). |
| `AssistantMessage(content, toolCalls)` | The assistant's full message + any requested tool calls. |
| `ToolCallStart(id, skillName, args)` | A skill is about to run. |
| `ToolCallEnd(id, skillName, result, error, durationMs)` | A skill finished (or threw). |
| `Finished(finalAnswer, turns, usage)` | Normal completion. |
| `Failed(reason, cause)` | Loop failed (e.g. `MAX_TURNS`, `FAIL_FAST:<skill>`). |
| `Cancelled` | The stream was cancelled. |

For a non-streaming call, use `agent.chat(prompt)` or `agent.chat(sessionId, prompt)` which return a
`ChatResponse` after the loop completes.

## Configuration reference

All keys live under the `nova.agent.*` prefix. Defaults are shown.

```yaml
nova:
  agent:
    max-turns: 8                 # cap on ReAct iterations
    parallel-tool-calls: 8       # max concurrent skill executions per turn
    system-prompt: "You are a helpful Nova Agent. Call skills when needed."
    session:
      store: in-memory           # only built-in store today
      ttl: 30m                   # session TTL (Caffeine expiry)
      max-messages: 50           # rolling message window per session
    streaming:
      enabled: true
    executor:
      thread-pool-size: 16       # core pool size for the executor's per-turn workers
    tool:
      timeout: 30s               # default per-skill timeout (overridable via @AgentSkill(timeoutMs=...))
    logging:
      enabled: true              # toggle the built-in INFO logging listener
```

## Next

- [Getting started guide](docs/getting-started.md) — fuller setup, running the demo, troubleshooting.
- [Annotations reference](docs/annotations.md) — every annotation, the supported-type table, and JSON Schema examples.
- [Extending Nova: SPIs](docs/extending.md) — `@Bean` overrides for executor, session store, guard, listeners, LLM client.
- [Security: implementing SkillGuard](docs/security.md) — hide skills per user and enforce ownership.
- [Observability: metrics & tracing](docs/observability.md) — the metric names/tags, span tree, logging listener, custom listeners.
