# Getting started with Nova Agent

This guide walks you through installing Nova Agent, writing your first skills, running the bundled demo,
and inspecting the event stream. It expands on the [README quickstart](../README.md).

## Prerequisites

- **JDK 21 or later** (Spring AI 2.0 / Spring Boot 4.1 require Java 21; not compatible with JDK 17)
- **Maven 3.8+** (or the Maven wrapper)
- An **OpenAI API key** (or any Spring AI-compatible chat model). Set it as an environment variable:

  ```bash
  export OPENAI_API_KEY=sk-...
  ```

Nova Agent is published as a Maven multi-module project at version `0.1.0-SNAPSHOT`. Build it once from
the repo root:

```bash
mvn -q -DskipTests install
```

This installs `nova-agent-core`, `nova-agent-spring-boot-starter` into your local `~/.m2` so your own
apps can depend on them.

## 1. Create a Spring Boot app

Add the starter and a Spring AI OpenAI starter to your app's `pom.xml`. The Spring AI BOM pins the
model starter version:

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.springframework.ai</groupId>
      <artifactId>spring-ai-bom</artifactId>
      <version>2.0.0</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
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
</dependencies>
```

`spring-boot-starter-webflux` gives you the Reactor `Flux` used for SSE streaming. If you only need the
blocking `agent.chat(...)` API, `spring-boot-starter-web` is enough.

## 2. Configure the agent

`src/main/resources/application.yml`:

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
      You are a customer-support agent. Use the provided skills; do not invent order ids.
    session:
      ttl: 30m
      max-messages: 30
```

See the [README](../README.md#configuration-reference) for the full key list.

## 3. Write skills

Annotate public methods on Spring beans. Each `@AgentSkill` method becomes a tool the LLM can call:

```java
@Service
public class OrderSkills {

    private final Map<String, String> db = new ConcurrentHashMap<>(Map.of(
            "ORD-1", "shipped", "ORD-2", "delivered", "ORD-3", "refunded"));

    @AgentSkill(description = "Query the status of an order by id")
    public String queryOrder(@Param(description = "order id") String orderId) {
        return db.getOrDefault(orderId, "not-found");
    }

    @AgentSkill(description = "List all known order ids")
    public List<String> listOrders() {
        return List.copyOf(db.keySet());
    }

    @AgentSkill(description = "Refund an order if it has not already been refunded",
                onError = ErrorPolicy.FAIL_FAST, timeoutMs = 5_000)
    public String refund(@Param(description = "order id") String orderId) {
        String status = db.getOrDefault(orderId, "not-found");
        if ("refunded".equals(status)) {
            throw new IllegalStateException("Order " + orderId + " is already refunded");
        }
        db.put(orderId, "refunded");
        return "refunded:" + orderId;
    }
}
```

Notes:
- Parameter names are read from bytecode, so the compiler must run with `-parameters` (the parent
  POM sets this for you). If you can't set it, use `@Param(name = "orderId", ...)`.
- Return types and parameter types are converted to JSON Schema for the model. See
  [Annotations reference](annotations.md#supported-types) for the full type table.
- A skill that throws with `ErrorPolicy.FAIL_FAST` aborts the whole turn. The default
  `RETURN_TO_MODEL` feeds the error back to the LLM as an observation so it can retry or apologise.

## 4. Expose an endpoint

```java
@RestController
@RequestMapping("/agent")
public class ChatController {

    private final AgentService agent;

    ChatController(AgentService agent) { this.agent = agent; }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<AgentEvent> chat(@RequestBody Map<String, String> body) {
        String sessionId = body.getOrDefault("sessionId", UUID.randomUUID().toString());
        return agent.streamChat(sessionId, body.get("prompt"));
    }
}
```

Run it (`mvn spring-boot:run`) and call it:

```bash
curl -N -X POST http://localhost:8080/agent/chat \
  -H 'Content-Type: application/json' \
  -d '{"prompt":"Refund order ORD-2"}'
```

You'll see a stream of `AgentEvent` JSON objects — `TokenDelta` chunks, then
`ToolCallStart`/`ToolCallEnd` for `refund`, then a final `Finished`.

## 5. Run the bundled demo

The repo ships a complete demo at [`examples/refund-demo`](../examples/refund-demo). From the repo root:

```bash
export OPENAI_API_KEY=sk-...
cd examples/refund-demo
mvn spring-boot:run
```

Then:

```bash
curl -N -X POST http://localhost:8080/agent/chat \
  -H 'Content-Type: application/json' \
  -d '{"prompt":"What orders exist and what is ORD-1's status?"}'
```

The demo defines three skills (`queryOrder`, `listOrders`, `refund`) on a single
`@AgentSkillGroup`-annotated bean.

## Blocking vs streaming

`AgentService` exposes four entry points:

```java
ChatResponse chat(String prompt);                       // fresh ephemeral session
ChatResponse chat(String sessionId, String prompt);     // explicit session
Flux<AgentEvent> streamChat(String sessionId, String prompt);
Flux<AgentEvent> streamChat(AgentRequest request);      // carries AgentContext attributes
void clearSession(String sessionId);
```

`ChatResponse` is returned once the loop finishes (or hits `MAX_TURNS`). Use it for non-interactive
batch jobs. `streamChat` is the right choice for user-facing SSE endpoints.

## Troubleshooting

**`UnsupportedTypeException` at startup.** One of your skill parameters or return types isn't supported
by the schema generator (e.g. `Object`, raw `Map`, `InputStream`). See
[the type table](annotations.md#supported-types) and switch to a concrete record/POJO.

**Parameter names show as `arg0`, `arg1`.** Your compiler isn't emitting `-parameters`. Either set
`<parameters>true</parameters>` on `maven-compiler-plugin`, or add `@Param(name = "...")` to every
parameter.

**`FAIL_FAST:<skill>` in the event stream.** A skill annotated `onError = ErrorPolicy.FAIL_FAST`
threw, and the executor aborted the turn. The error is on the `ToolCallEnd` event that preceded the
`Failed` event, and in the `Failed.cause`.

**`MAX_TURNS` in the event stream.** The model kept requesting tools without converging. Raise
`nova.agent.max-turns`, tighten your `system-prompt`, or make the skills' descriptions more specific.

**High token usage.** Lower `nova.agent.session.max-messages` to trim older turns from the prompt,
and lower `max-turns` to cap runaway loops.

## Next

- [Annotations reference](annotations.md)
- [Extending Nova: SPIs](extending.md)
- [Security: implementing SkillGuard](security.md)
- [Observability: metrics & tracing](observability.md)
