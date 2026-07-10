# Extending Nova Agent: SPIs

Every moving part of Nova Agent's runtime is a Spring bean registered with `@ConditionalOnMissingBean`,
so you override any of them by declaring your own `@Bean` of the same type. This document covers the
five extension points, what each default does, and concrete override examples.

| SPI | Package | Default impl | What it does |
| --- | --- | --- | --- |
| [`AgentExecutor`](#agentexecutor) | `io.nova.agent.spi` | `SpringAiAgentExecutor` | Runs the ReAct loop and emits the `Flux<AgentEvent>`. |
| [`SessionStore`](#sessionstore) | `io.nova.agent.spi` | `InMemorySessionStore` (Caffeine) | Loads/saves/deletes conversation sessions. |
| [`SkillGuard`](#skillguard) | `io.nova.agent.spi` | `AllowAllSkillGuard` | Hides skills per user and authorises each invocation. |
| [`AgentEventListener`](#agenteventlistener) | `io.nova.agent.event` | `LoggingAgentEventListener` + `MetricsAgentEventListener` | Receives every `AgentEvent` for logging/metrics/audit. |
| [`LlmClient`](#llmclient) | `io.nova.agent.spring.executor.llm` | `SpringAiLlmClient` (wrapped in `RetryableLlmClient`) | The single LLM call seam. |

All overrides are applied the same way: define a `@Bean` of the relevant type in a
`@Configuration` class. The auto-configuration's `@ConditionalOnMissingBean` then backs off and yours
wins.

## `AgentExecutor`

```java
package io.nova.agent.spi;

public interface AgentExecutor {
    Flux<AgentEvent> execute(AgentRequest req);
}
```

The executor is the heart of the runtime. The default (`SpringAiAgentExecutor`) implements a ReAct
loop: build tool specs from visible skills → call the LLM → if it wants tools, invoke them in
parallel (bounded by `nova.agent.parallel-tool-calls`) with per-skill timeouts → feed observations
back → repeat until the LLM produces a tool-free answer or `nova.agent.max-turns` is hit.

You rarely replace this. Override it when you want a different loop entirely — for example, a
chain-of-thought executor, a HumanInTheLoop executor that pauses before destructive skills, or a
recording executor for evaluation.

```java
@Configuration
public class MyExecutorConfig {

    @Bean
    public AgentExecutor agentExecutor(LlmClient llm,
                                       SkillRegistry registry,
                                       SessionStore sessions,
                                       SkillGuard guard,
                                       List<AgentEventListener> listeners,
                                       NovaAgentProperties props) {
        return new HumanInTheLoopExecutor(
                llm, registry, sessions, guard, listeners,
                props.getSystemPrompt(), props.getMaxTurns(),
                props.getParallelToolCalls(),
                props.getTool().getTimeout().toMillis());
    }
}
```

## `SessionStore`

```java
package io.nova.agent.spi;

public interface SessionStore {
    Session load(String sessionId);
    void save(Session session);
    void delete(String sessionId);
}
```

`Session` is a small value object:

```java
public class Session {
    public Session(String id, List<Message> initial, int maxMessages) { ... }
    public String id();
    public List<Message> messages();      // trimmed to maxMessages
    public void add(Message m);
}
```

The default `InMemorySessionStore` is a Caffeine cache keyed by session id, expiring after
`nova.agent.session.ttl` of inactivity. It does not survive restarts and is not shared across nodes.
Override it to persist sessions to a database, Redis, or your own cache.

### JDBC-backed `SessionStore` skeleton

The interface is intentionally small. Below is a skeleton you can complete for a JDBC store. It
serialises the message list as JSON via the configured `ObjectMapper`. (A polished JDBC module with
migrations and connection pooling is planned for v0.2 — this skeleton is enough to ship today.)

```java
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.session.Message;
import io.nova.agent.session.Session;
import io.nova.agent.spi.SessionStore;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;

public class JdbcSessionStore implements SessionStore {

    private static final String SELECT = "SELECT messages FROM nova_session WHERE id = ?";
    private static final String UPSERT = """
        INSERT INTO nova_session (id, messages, updated_at) VALUES (?, ?, current_timestamp)
        ON CONFLICT (id) DO UPDATE SET messages = EXCLUDED.messages, updated_at = current_timestamp
        """;
    private static final String DELETE = "DELETE FROM nova_session WHERE id = ?";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final int maxMessages;

    public JdbcSessionStore(DataSource ds, ObjectMapper mapper, int maxMessages) {
        this.jdbc = new JdbcTemplate(ds);
        this.mapper = mapper;
        this.maxMessages = maxMessages;
    }

    @Override
    public Session load(String sessionId) {
        List<Message> messages = jdbc.query(SELECT, rs -> {
            if (!rs.next()) return new ArrayList<Message>();
            return mapper.readValue(rs.getString("messages"), new TypeReference<>() {});
        }, sessionId);
        return new Session(sessionId, messages, maxMessages);
    }

    @Override
    public void save(Session session) {
        try {
            String json = mapper.writeValueAsString(session.messages());
            jdbc.update(UPSERT, session.id(), json);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise session " + session.id(), e);
        }
    }

    @Override
    public void delete(String sessionId) {
        jdbc.update(DELETE, sessionId);
    }
}
```

Corresponding table (PostgreSQL):

```sql
CREATE TABLE nova_session (
    id          TEXT PRIMARY KEY,
    messages    JSONB NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL
);
```

Wire it in:

```java
@Configuration
public class SessionConfig {

    @Bean
    public SessionStore novaSessionStore(DataSource ds, ObjectMapper mapper,
                                         NovaAgentProperties props) {
        return new JdbcSessionStore(ds, mapper, props.getSession().getMaxMessages());
    }
}
```

The bean name `novaSessionStore` matches the auto-config's, so `@ConditionalOnMissingBean` will use
yours instead of the in-memory default.

## `SkillGuard`

```java
package io.nova.agent.spi;

public interface SkillGuard {
    Collection<SkillDescriptor> visibleSkills(AgentContext ctx, Collection<SkillDescriptor> all);
    void checkInvoke(SkillDescriptor skill, Map<String, Object> args, AgentContext ctx)
            throws SkillDeniedException;
}
```

`visibleSkills` filters the tool list the LLM sees — use it to hide admin skills from regular users.
`checkInvoke` runs immediately before each invocation — use it for fine-grained authorisation (e.g.
"this user owns this order"). Throwing `SkillDeniedException` produces a `denied` observation that
goes back to the model and is tagged `outcome=denied` on the `nova.agent.tool.call` metric.

The default `AllowAllSkillGuard` returns every skill and never denies. See
[Security: implementing SkillGuard](security.md) for a full RBAC example.

```java
@Configuration
public class GuardConfig {

    @Bean
    public SkillGuard novaSkillGuard(UserRoleResolver roles) {
        return new RoleBasedSkillGuard(roles);
    }
}
```

## `AgentEventListener`

```java
package io.nova.agent.event;

public interface AgentEventListener {
    default void onEvent(AgentEvent event, AgentContext ctx) {}
}
```

Listeners are called by the executor for *every* event, synchronously, in registration order. They
are wrapped in `try/catch (Throwable)` by the executor, so a buggy listener cannot break the stream.

The auto-config registers two listeners:

- `LoggingAgentEventListener` — always present, gated by `nova.agent.logging.enabled`.
- `MetricsAgentEventListener` — registered only when a `MeterRegistry` bean exists (i.e. Actuator is
  on the classpath). See [Observability](observability.md).

Both are `@ConditionalOnMissingBean(name = "novaLoggingListener" | "novaMetricsListener")`, so
defining a bean with that exact name replaces the default. You can also add **additional** listeners
under any other name — they will be injected into the executor as a `List<AgentEventListener>`.

```java
@Configuration
public class AuditConfig {

    // Adds a third listener alongside the built-in logging + metrics listeners.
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
        if (event instanceof AgentEvent.ToolCallEnd t && t.error() == null) {
            audit.recordSkillCall(ctx.sessionId(), t.skillName(), t.args(), t.durationMs());
        }
    }
}
```

To **replace** the built-in logging listener (e.g. to log at DEBUG instead of INFO), name your bean
`novaLoggingListener`:

```java
@Bean
public AgentEventListener novaLoggingListener() {
    return new DebugLoggingAgentEventListener();
}
```

## `LlmClient`

```java
package io.nova.agent.spring.executor.llm;

public interface LlmClient {
    LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools);
}
```

This is the single seam between Nova Agent and the chat model. The default `SpringAiLlmClient` adapts
Spring AI's `ChatClient`. The auto-config wraps it in a `RetryableLlmClient` (2 attempts, 500ms
initial backoff doubling up to 3s).

Override `LlmClient` when you want to:

- talk to a non-Spring-AI provider (Anthropic, a local Ollama, a custom gateway),
- add prompt caching, redaction, or PII scrubbing,
- record per-call latency for the planned `nova.agent.llm.call` timer.

```java
@Configuration
public class LlmConfig {

    @Bean
    public LlmClient novaLlmClient(MyGateway gateway, ObjectMapper mapper) {
        return new GatewayLlmClient(gateway, mapper);
    }
}
```

If you only want to change the retry policy, you don't need a new `LlmClient` — just wrap your own
bean with `RetryableLlmClient` yourself, since the auto-config's wrapper accepts whatever
`LlmClient` is in context:

```java
@Bean
public LlmClient novaLlmClient(ChatClient.Builder b, ObjectMapper mapper) {
    return new RetryableLlmClient(new SpringAiLlmClient(b.build(), mapper),
                                  /* maxAttempts */ 4,
                                  /* initialBackoffMs */ 250L);
}
```

`RetryableLlmClient.unwrap()` returns the delegate, which is useful if you need to access the
underlying client directly (e.g. to call a vendor-specific method).

## Composing multiple skills as a Skill Pack

The five SPIs above extend the *runtime*. To extend the model's *behaviour* without writing Java,
package a written SOP as a **Skill Pack** — a directory with a `SKILL.md` manual that the model
loads on demand and follows for the rest of the session. Packs are the recommended way to encode
multi-step procedures ("refund flow", "ticket triage"); do not shove them into
`@AgentSkill.description`, which is meant for a single atomic capability. See
[Skill Packs](skill-packs.md) for the full anatomy, loading rules, and authoring CLI.

## Putting it together

A typical production override stack:

```java
@Configuration
public class NovaOverrides {

    @Bean public SessionStore novaSessionStore(DataSource ds, ObjectMapper mapper,
                                               NovaAgentProperties p) {
        return new JdbcSessionStore(ds, mapper, p.getSession().getMaxMessages());
    }

    @Bean public SkillGuard novaSkillGuard(UserRoleResolver r) {
        return new RoleBasedSkillGuard(r);
    }

    @Bean public AgentEventListener auditListener(AuditClient a) {
        return new AuditAgentEventListener(a);
    }
}
```

That swaps the in-memory store for JDBC, plugs in RBAC, and adds an audit listener — the executor,
LLM client, metrics listener, and logging listener keep working unchanged.

## Next

- [Skill Packs: pluggable SOPs](skill-packs.md)
- [Security: implementing SkillGuard](security.md)
- [Observability: metrics & tracing](observability.md)
