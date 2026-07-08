# Observability: metrics & tracing

Nova Agent emits a structured stream of `AgentEvent`s and feeds every event to its
`AgentEventListener`s. One built-in listener records Micrometer metrics; another logs at INFO. This
document lists the exact metric names and tags, the span tree shape, how to toggle the logging
listener, and how to add your own listener.

## Metrics (`MetricsAgentEventListener`)

Registered automatically as a bean named `novaMetricsListener` whenever a `MeterRegistry` is on the
classpath (i.e. Spring Boot Actuator is present). It implements `AgentEventListener` and records the
following metrics from `Finished`, `Failed`, `Cancelled`, and `ToolCallEnd` events.

| Metric | Type | Tags | When recorded |
| --- | --- | --- | --- |
| `nova.agent.chat` | counter | `outcome=finished\|failed\|cancelled` | On every terminal event. |
| `nova.agent.turn` | counter | `outcome=finished` | On `Finished` — incremented by the chat's turn count. |
| `nova.agent.turns.per_chat` | distribution summary | — | On `Finished` — records the turn count for distribution percentiles. |
| `nova.agent.llm.tokens` | counter | `direction=input\|output` | On `Finished` — input and output token totals. |
| `nova.agent.tool.call` | timer | `skill`, `outcome=success\|error\|denied` | On every `ToolCallEnd` — records `durationMs`. |

The `outcome` tag values are derived from the event:

- `nova.agent.chat.outcome`: `finished` (`Finished`), `failed` (`Failed`), `cancelled` (`Cancelled`).
- `nova.agent.tool.call.outcome`: `success` when `ToolCallEnd.error == null`, `denied` when the
  error is a `SkillDeniedException`, otherwise `error`.

### Reading the metrics

With Actuator on the classpath, hit `/actuator/metrics/{name}` to read any of them, e.g.

```bash
curl -s localhost:8080/actuator/metrics/nova.agent.tool.call | jq .
```

```json
{
  "name": "nova.agent.tool.call",
  "measurements": [ { "statistic": "COUNT", "value": 42 },
                    { "statistic": "TOTAL_TIME", "value": 1.73 } ],
  "availableTags": [
    { "tag": "skill",    "values": ["queryOrder", "refund", "listOrders"] },
    { "tag": "outcome",  "values": ["success", "error", "denied"] }
  ]
}
```

Filter by tag with `?tag=skill:refund&tag=outcome:error` to drill into a single skill's failures.

### Not yet wired (planned for v0.2)

Two metrics from the spec are **not yet emitted** by the current code; the source's own Javadoc calls
them out:

- `nova.agent.session.size` (gauge) — needs a reference to the `SessionStore`; will be wired from
  auto-configuration. For now, expose it yourself by binding to `InMemorySessionStore.estimatedSize()`
  if you need it.
- `nova.agent.llm.call` (timer) — needs timing the `LlmClient.call(...)` seam. Until it lands, LLM
  latency can be inferred indirectly: total chat time minus cumulative tool-call time.

## The event stream and span tree

`streamChat` returns a `Flux<AgentEvent>` whose elements form a tree per turn. The executor emits
events strictly in this order per turn:

```
turn N:
  TokenDelta(text)                          (one or more, streamed assistant tokens)
  AssistantMessage(content, toolCalls)      (the full message; toolCalls may be empty)
  for each tool call in toolCalls:
    ToolCallStart(id, skillName, args)
    ToolCallEnd(id, skillName, result, error, durationMs)
turn N+1: ... (repeats until the model returns no tool calls)
terminal:
  Finished(finalAnswer, turns, usage)        (normal completion)
  | Failed(reason, cause)                    (MAX_TURNS, FAIL_FAST:<skill>, or executor error)
  | Cancelled
```

Notes:

- `TokenDelta` chunks are the assistant's streamed text. `AssistantMessage` is the *full* message
  that produced the tool calls (it carries the same content).
- A single `ToolCallEnd` always follows its `ToolCallStart` for the same `id`.
- `Failed` with `reason="MAX_TURNS"` is emitted when the loop hits `nova.agent.max-turns`. If the
  model produced at least one content chunk before that, a `Finished` with the last partial answer
  follows immediately after the `Failed`.
- `Failed` with `reason="FAIL_FAST:<skillName>"` is emitted when a skill annotated
  `onError = ErrorPolicy.FAIL_FAST` throws.

### Tracing

Nova Agent does not yet emit OpenTelemetry spans itself (planned). You get a useful span tree today
by combining the metrics above with structured logs from the logging listener (next section). When
spans land, the expected hierarchy mirrors the event tree:

```
nova.agent.chat (span)
├── nova.agent.turn #1
│   ├── nova.agent.llm.call
│   └── nova.agent.tool.call[refund]
├── nova.agent.turn #2
│   └── nova.agent.llm.call
└── (terminal)
```

## The logging listener (`LoggingAgentEventListener`)

Always registered as a bean named `novaLoggingListener`, gated by the `nova.agent.logging.enabled`
flag (default `true`). Logs at INFO:

- `ToolCallEnd` → `[session=...] Tool call skill=... -> success|error:... duration=...ms`
- `Finished`   → `[session=...] Finished turns=... tokens=...`
- `Failed`     → `[session=...] Failed reason=...` (WARN, with the cause)
- `Cancelled`  → `[session=...] Cancelled`

`TokenDelta` and `AssistantMessage` are deliberately **not** logged at INFO to avoid noise.

### Toggle the listener

```yaml
nova:
  agent:
    logging:
      enabled: false   # silence the built-in INFO listener
```

### Replace the listener

The bean is `@ConditionalOnMissingBean(name = "novaLoggingListener")`, so defining a bean with that
exact name replaces it. Useful if you want DEBUG-level logging, structured JSON logging, or to add
context like the user id:

```java
import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentEventListener;
import org.slf4j.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class LoggingConfig {

    // Replaces the default novaLoggingListener.
    @Bean
    public AgentEventListener novaLoggingListener() {
        return new JsonLoggingAgentEventListener();
    }

    static class JsonLoggingAgentEventListener implements AgentEventListener {
        private static final Logger log = LoggerFactory.getLogger("nova.agent.json");

        @Override
        public void onEvent(AgentEvent event, AgentContext ctx) {
            if (event instanceof AgentEvent.ToolCallEnd t) {
                log.info("{\"session\":\"{}\",\"skill\":\"{}\",\"outcome\":\"{}\",\"ms\":{}}",
                        ctx.sessionId(), t.skillName(),
                        t.error() == null ? "success" : "error",
                        t.durationMs());
            } else if (event instanceof AgentEvent.Finished f) {
                log.info("{\"session\":\"{}\",\"turns\":{},\"tokens\":{}}",
                        ctx.sessionId(), f.turns(), f.usage().total());
            } else if (event instanceof AgentEvent.Failed f) {
                log.warn("{\"session\":\"{}\",\"reason\":\"{}\"}",
                        ctx.sessionId(), f.reason(), f.cause());
            }
        }
    }
}
```

## Adding a custom listener (audit, push to frontend, etc.)

Listeners are injected into the executor as a `List<AgentEventListener>`. Any bean you register with
a name **other than** `novaLoggingListener`/`novaMetricsListener` is added alongside the defaults.
The executor wraps every `onEvent` call in `try/catch (Throwable)`, so a buggy listener cannot break
the stream.

```java
@Configuration
public class AuditConfig {

    @Bean
    public AgentEventListener auditListener(AuditClient audit) {
        return new AuditAgentEventListener(audit);
    }
}

public class AuditAgentEventListener implements AgentEventListener {
    private final AuditClient audit;

    public AuditAgentEventListener(AuditClient audit) { this.audit = audit; }

    @Override
    public void onEvent(AgentEvent event, AgentContext ctx) {
        // Push successful skill calls into a separate audit store for compliance.
        if (event instanceof AgentEvent.ToolCallEnd t && t.error() == null) {
            audit.recordSkillCall(ctx.sessionId(),
                    ctx.attribute("userId"),     // populated by your controller
                    t.skillName(),
                    t.args(),
                    t.durationMs());
        }
    }
}
```

For a frontend live-update feed, map the same events to a WebSocket/SSE channel — pair this with the
per-session `AgentContext.sessionId()` to route updates to the right user.

## Listener do's and don'ts

- **Do** keep `onEvent` fast — it runs synchronously on the executor thread. Heavy work (DB writes,
  HTTP) should be offloaded to a queue.
- **Don't** read `SecurityContextHolder` from a listener — the streaming thread is not the request
  thread. Read user identity from `AgentContext.attributes` (populated by your controller, see
  [Security](security.md)).
- **Do** tolerate `null` attributes — `AgentContext.attribute(key)` returns `null` if the key was
  never set (e.g. for a chat that didn't come through your secured controller).
- **Don't** throw — the executor will swallow it, but you'll lose the audit signal. Log and recover.

## Next

- [Extending Nova: SPIs](extending.md)
- [Security: implementing SkillGuard](security.md)
