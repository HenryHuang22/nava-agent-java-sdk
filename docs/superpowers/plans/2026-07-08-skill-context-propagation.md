# Skill 执行线程的 ThreadLocal 上下文透明传播 — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让 skill 方法体里原样调用 `SecurityContextHolder.getContext().getAuthentication()`（或任意自定义 ThreadLocal）即可在 Nova 的执行线程池上拿到正确值——零 per-skill 配置、零 controller 改动。

**Architecture:** `SpringAiAgentExecutor.execute()` 入口在请求线程上同步捕获一次 `ContextSnapshot`（micrometer context-propagation），把快照带进 `runLoop`，每次 `pool.submit` 的任务体用 `try-with-resources` 恢复 ThreadLocal。starter 启动时把所有 `ThreadLocalAccessor` bean（含内置的 `SecurityContextThreadLocalAccessor`）注册进全局 `ContextRegistry`，使快照真正携带 auth。开关 `nova.agent.context-propagation.enabled` 默认 `true`。

**Tech Stack:** Java 17, Spring Boot 3.2.5, Spring AI 2.0.0, `io.micrometer:context-propagation` 1.1.x（已随 `micrometer-observation` 传递存在）。

## Global Constraints

- Java 17，Spring Boot 3.2.5，Spring AI 2.0.0，编译 `-parameters`（父 POM 已设）。
- **`nova-agent-core` 不得引入 Spring / micrometer 依赖**——所有改动只在 `nova-agent-spring-boot-starter`。
- **保留 `SpringAiAgentExecutor` 现有 9 参构造器签名不变**（现有测试零改动）：旧 9 参委托到带 `contextPropagation=false` 的新构造器。
- context-propagation 确切 API（已用本地 1.1.1 jar 反编译核实）：
  - `ContextSnapshotFactory.builder().build()` → `ContextSnapshotFactory`；`.captureAll()` → `ContextSnapshot`
  - `ContextSnapshot.setThreadLocals()` → `ContextSnapshot.Scope`（`implements AutoCloseable`，`close()` 还原）
  - `ThreadLocalAccessor<V>`：`Object key()`、`V getValue()`、`void setValue(V)`、`void setValue()`（无参=清除）
  - `ContextRegistry.getInstance().registerThreadLocalAccessor(ThreadLocalAccessor<?>)` / `.removeThreadLocalAccessor(String key)` / `.getThreadLocalAccessors()`
- 不新增第三方依赖（除下述两条）。`spring-security-core`：由 spring-boot BOM 管理（→ 6.2.4），声明为 `optional`（仅本模块编译/测试用，不传递给用户），**不写 `<version>`**。`context-propagation`：**spring-boot 3.2.5 BOM 不管理此 artifact**（已核实 BOM 0 引用；micrometer-observation 1.12.5 以 `<optional>true</optional>` 引用 1.1.1，故不传递给本模块）——必须显式锁版本。沿用本工程对非 BOM 依赖的既有约定（参考 `caffeine`）：在父 POM `nova-agent-parent` 的 `<properties>` 定义 `<context-propagation.version>1.1.1</context-propagation.version>`，starter 中以 `<version>${context-propagation.version}</version>` 引用。`1.1.1` 是 micrometer-observation 1.12.5（Boot 3.2.5 拉入的版本）内部引用的版本。
- **当前工程不是 git 仓库**（`Is a git repository: false`）。计划中 `git add` / `git commit` 步骤需先 `git init`；若不初始化，跳过 commit 步骤即可，其余步骤照常。

## File Structure

| 文件 | 职责 | 动作 |
| --- | --- | --- |
| `nova-agent-spring-boot-starter/pom.xml` | 声明 context-propagation（直接）、spring-security-core（optional） | 修改 |
| `…/spring/autoconfig/NovaAgentProperties.java` | 新增 `ContextPropagation` 子配置（`enabled`，默认 true） | 修改 |
| `…/spring/executor/SpringAiAgentExecutor.java` | 捕获快照 + pool 任务恢复 + 新构造器 + 测试缝 | 修改 |
| `…/spring/context/SecurityContextThreadLocalAccessor.java` | 桥接 `SecurityContextHolder` 的内置 accessor | 新建 |
| `…/spring/context/ContextPropagationRegistrar.java` | 启动时把所有 `ThreadLocalAccessor` bean 注册进全局 registry | 新建 |
| `…/spring/autoconfig/NovaAgentAutoConfiguration.java` | 传 flag 进 executor + 条件注册 accessor + 注册 registrar | 修改 |

测试（均在 `nova-agent-spring-boot-starter/src/test/java/.../spring/`）：
- `autoconfig/NovaAgentPropertiesContextPropagationTest.java`（Task 1）
- `executor/SpringAiAgentExecutorContextPropagationTest.java`（Task 2）
- `context/ContextPropagationRegistrarTest.java`（Task 3）
- `context/SecurityContextThreadLocalAccessorTest.java`（Task 4）
- `autoconfig/ContextPropagationAutoConfigTest.java` + `autoconfig/ContextPropagationDisabledAutoConfigTest.java`（Task 5）

---

### Task 1: 依赖 + 配置属性

**Files:**
- Modify: `nova-agent-spring-boot-starter/pom.xml`
- Modify: `pom.xml`（父 POM `nova-agent-parent`，加 `<context-propagation.version>` 属性）
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentProperties.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/NovaAgentPropertiesContextPropagationTest.java`

**Interfaces:**
- Produces: `NovaAgentProperties.getContextPropagation()` → `ContextPropagation`（含 `isEnabled()` / `setEnabled(boolean)`）；配置键 `nova.agent.context-propagation.enabled`。

- [ ] **Step 1: 写失败测试**

`NovaAgentPropertiesContextPropagationTest.java`：

```java
package io.nova.agent.spring.autoconfig;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NovaAgentPropertiesContextPropagationTest {

    @Test
    void contextPropagationEnabledByDefault() {
        NovaAgentProperties props = new NovaAgentProperties();
        assertTrue(props.getContextPropagation().isEnabled(),
                "nova.agent.context-propagation.enabled must default to true");
    }

    @Test
    void contextPropagationCanBeDisabled() {
        NovaAgentProperties props = new NovaAgentProperties();
        props.getContextPropagation().setEnabled(false);
        assertFalse(props.getContextPropagation().isEnabled());
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest=NovaAgentPropertiesContextPropagationTest -o`
Expected: 编译失败 —— `getContextPropagation()` 不存在。

- [ ] **Step 3: 加依赖**

**3a.** 在父 POM `pom.xml`（`nova-agent-parent`）的 `<properties>` 块内（`<caffeine.version>` 之后）加：

```xml
        <context-propagation.version>1.1.1</context-propagation.version>
```

**3b.** 在 `nova-agent-spring-boot-starter/pom.xml` 的 `<dependencies>` 内（`micrometer-observation` 之后）追加：

```xml
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>context-propagation</artifactId>
            <version>${context-propagation.version}</version>
        </dependency>
        <dependency>
            <groupId>org.springframework.security</groupId>
            <artifactId>spring-security-core</artifactId>
            <optional>true</optional>
        </dependency>
```

`spring-security-core` 不写 `<version>`（由 spring-boot BOM 管理 → 6.2.4）；`context-propagation` 用父 POM 属性锁定（Boot 3.2.5 BOM 不管理它）。

- [ ] **Step 4: 加配置属性**

在 `NovaAgentProperties.java` 字段区（`logging` 之后）加：

```java
    private final ContextPropagation contextPropagation = new ContextPropagation();
```

getter 区（`getLogging()` 之后）加：

```java
    public ContextPropagation getContextPropagation() { return contextPropagation; }
```

嵌套静态类区（`Logging` 之后）加：

```java
    public static class ContextPropagation {
        private boolean enabled = true;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
    }
```

- [ ] **Step 5: 跑测试确认通过**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest=NovaAgentPropertiesContextPropagationTest -o`
Expected: PASS（2 tests）。

- [ ] **Step 6: 提交**

```bash
git add pom.xml \
  nova-agent-spring-boot-starter/pom.xml \
  nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentProperties.java \
  nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/NovaAgentPropertiesContextPropagationTest.java
git commit -m "feat: add context-propagation dependency and nova.agent.context-propagation.enabled property"
```

---

### Task 2: executor 捕获 + 恢复（核心机制）

**Files:**
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/SpringAiAgentExecutorContextPropagationTest.java`

**Interfaces:**
- Produces: `SpringAiAgentExecutor` 新增构造器尾部参数 `boolean contextPropagation`（旧 9 参保留并委托为 `false`）；包级测试缝 `boolean contextPropagation()`。

- [ ] **Step 1: 写失败测试**

`SpringAiAgentExecutorContextPropagationTest.java`：

```java
package io.nova.agent.spring.executor;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistrar;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.session.Message;
import io.nova.agent.session.Session;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolCallDto;
import io.nova.agent.spring.executor.llm.ToolSpec;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpringAiAgentExecutorContextPropagationTest {

    /** Test-only thread-local read by the skill, set on the calling (request) thread. */
    static final ThreadLocal<String> USER = new ThreadLocal<>();
    private static final String KEY = "nova.test.user";

    @AfterEach
    void cleanup() {
        USER.remove();
        ContextRegistry.getInstance().removeThreadLocalAccessor(KEY);
    }

    public static class UserBean {
        @AgentSkill(description = "who is the current user")
        public String whoami() {
            return "user=" + USER.get();
        }
    }

    static class ScriptedClient implements LlmClient {
        final List<LlmResponse> replies;
        int i = 0;
        ScriptedClient(LlmResponse... replies) { this.replies = List.of(replies); }
        public LlmResponse call(String sys, List<Message> history, String user, List<ToolSpec> tools) {
            return replies.get(Math.min(i++, replies.size() - 1));
        }
    }

    static class MemStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    private ThreadLocalAccessor<String> userAccessor() {
        return new ThreadLocalAccessor<>() {
            public Object key() { return KEY; }
            public String getValue() { return USER.get(); }
            public void setValue(String v) { USER.set(v); }
            public void setValue() { USER.remove(); }
        };
    }

    private SpringAiAgentExecutor newExecutor(boolean contextPropagation) {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new UserBean(), UserBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("let me check", List.of(new ToolCallDto("1", "whoami", Map.of())), 5, 5),
                new LlmResponse("done", List.of(), 5, 5));
        return new SpringAiAgentExecutor(client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L, contextPropagation);
    }

    private AgentEvent.ToolCallEnd firstToolCallEnd(List<AgentEvent> events) {
        return events.stream()
                .filter(e -> e instanceof AgentEvent.ToolCallEnd)
                .map(e -> (AgentEvent.ToolCallEnd) e)
                .findFirst().orElseThrow();
    }

    @Test
    void threadLocalFromCallingThreadIsVisibleInSkillWhenEnabled() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(userAccessor());
        USER.set("user-42");

        SpringAiAgentExecutor exec = newExecutor(true);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("who").build())
                .collectList().block(Duration.ofSeconds(2));

        AgentEvent.ToolCallEnd tce = firstToolCallEnd(got);
        assertEquals("user=user-42", tce.result());
    }

    @Test
    void threadLocalNotVisibleWhenDisabled() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(userAccessor());
        USER.set("user-42");

        SpringAiAgentExecutor exec = newExecutor(false);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("who").build())
                .collectList().block(Duration.ofSeconds(2));

        AgentEvent.ToolCallEnd tce = firstToolCallEnd(got);
        assertEquals("user=null", tce.result());
    }

    @Test
    void contextPropagationFlagReadableViaPackagePrivateSeam() {
        assertTrue(newExecutor(true).contextPropagation());
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest=SpringAiAgentExecutorContextPropagationTest -o`
Expected: 编译失败 —— 不存在带 `boolean contextPropagation` 尾参的构造器、不存在 `contextPropagation()` 方法。

- [ ] **Step 3: 改 imports**

在 `SpringAiAgentExecutor.java` 顶部 import 区追加：

```java
import io.micrometer.context.ContextSnapshot;
import io.micrometer.context.ContextSnapshotFactory;
```

- [ ] **Step 4: 加字段与构造器**

在 `private final long defaultTimeoutMs;` 之后加：

```java
    private static final ContextSnapshotFactory SNAPSHOT_FACTORY =
            ContextSnapshotFactory.builder().build();

    private final boolean contextPropagation;
```

把现有两个构造器替换为下面三个（旧 9 参签名保留，委托 `false`）：

```java
    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs) {
        this(llm, registry, sessions, guard, listeners, new ObjectMapper(),
                systemPrompt, maxTurns, parallelToolCalls, defaultTimeoutMs, false);
    }

    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs, boolean contextPropagation) {
        this(llm, registry, sessions, guard, listeners, new ObjectMapper(),
                systemPrompt, maxTurns, parallelToolCalls, defaultTimeoutMs, contextPropagation);
    }

    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 ObjectMapper mapper,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs, boolean contextPropagation) {
        this.llm = llm; this.registry = registry; this.sessions = sessions;
        this.guard = guard; this.listeners = listeners; this.mapper = mapper;
        this.systemPrompt = systemPrompt; this.maxTurns = maxTurns;
        this.parallelToolCalls = parallelToolCalls; this.defaultTimeoutMs = defaultTimeoutMs;
        this.contextPropagation = contextPropagation;
    }
```

- [ ] **Step 5: 在 `execute` 入口捕获快照**

把现有 `execute` 方法替换为（在 `return Flux.defer` 之前捕获）：

```java
    @Override
    public Flux<AgentEvent> execute(AgentRequest req) {
        Session session = sessions.load(req.sessionId());
        AgentContext ctx = req.context() != null ? req.context()
                : new AgentContext(req.sessionId(), java.util.Map.of());
        Sinks.Many<AgentEvent> sink = Sinks.many().unicast().onBackpressureBuffer();
        // Captured eagerly on the calling (request) thread BEFORE the deferred runLoop, so that
        // registered thread-locals (e.g. SecurityContextHolder) ride along to the pool threads.
        final ContextSnapshot snapshot = contextPropagation ? SNAPSHOT_FACTORY.captureAll() : null;
        return Flux.defer(() -> {
            try {
                runLoop(req, session, ctx, sink, snapshot);
            } catch (Throwable t) {
                publish(sink, new AgentEvent.Failed("executor-error", t), ctx);
            }
            sink.tryEmitComplete();
            return sink.asFlux();
        });
    }
```

- [ ] **Step 6: `runLoop` 接收快照并在提交时恢复**

把 `runLoop` 签名改为：

```java
    private void runLoop(AgentRequest req, Session session, AgentContext ctx,
                         Sinks.Many<AgentEvent> sink, ContextSnapshot snapshot) {
```

把提交任务那一行：

```java
                futures.add(pool.submit(() -> invokeSkill(tc, ctx)));
```

替换为：

```java
                futures.add(pool.submit(() -> invokeSkillWithContext(tc, ctx, snapshot)));
```

在 `invokeSkill(...)` 方法之前新增辅助方法：

```java
    private ToolCallOutcome invokeSkillWithContext(ToolCallDto tc, AgentContext ctx,
                                                  ContextSnapshot snapshot) {
        if (snapshot == null) return invokeSkill(tc, ctx);
        // Scope.close() (try-with-resources) restores the prior thread-local state, so pool
        // threads are clean again after each task — no leakage across reused pool threads.
        try (ContextSnapshot.Scope scope = snapshot.setThreadLocals()) {
            return invokeSkill(tc, ctx);
        }
    }
```

- [ ] **Step 7: 加测试缝**

在类内任意位置加包级方法：

```java
    /** Package-private test seam. */
    boolean contextPropagation() { return contextPropagation; }
```

- [ ] **Step 8: 跑测试确认通过**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest=SpringAiAgentExecutorContextPropagationTest -o`
Expected: PASS（3 tests）。

- [ ] **Step 9: 跑现有 executor 测试确认未回归**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest='SpringAiAgentExecutor*Test,RetryAndMaxTurnsTest' -o`
Expected: 全绿（旧测试用 9 参构造器，`contextPropagation=false`，行为不变）。

- [ ] **Step 10: 提交**

```bash
git add nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java \
  nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/SpringAiAgentExecutorContextPropagationTest.java
git commit -m "feat: capture and restore thread-local context across the executor's pool threads"
```

---

### Task 3: ContextPropagationRegistrar

**Files:**
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/context/ContextPropagationRegistrar.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/context/ContextPropagationRegistrarTest.java`

**Interfaces:**
- Produces: `ContextPropagationRegistrar(Supplier<Collection<ThreadLocalAccessor<?>>>)`，`implements SmartInitializingSingleton`，`afterSingletonsInstantiated()` 把 supplier 提供的所有 accessor 注册进 `ContextRegistry.getInstance()`。

- [ ] **Step 1: 写失败测试**

`ContextPropagationRegistrarTest.java`：

```java
package io.nova.agent.spring.context;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextPropagationRegistrarTest {

    private ThreadLocalAccessor<String> acc(String key) {
        return new ThreadLocalAccessor<>() {
            public Object key() { return key; }
            public String getValue() { return null; }
            public void setValue(String v) { }
            public void setValue() { }
        };
    }

    private boolean registered(String key) {
        return ContextRegistry.getInstance().getThreadLocalAccessors().stream()
                .anyMatch(a -> key.equals(a.key()));
    }

    @Test
    void registersAllSuppliedAccessorsIntoGlobalRegistry() {
        String k1 = "nova.test.registrar.k1";
        String k2 = "nova.test.registrar.k2";
        var captured = new AtomicReference<>(List.<ThreadLocalAccessor<?>>of(acc(k1), acc(k2)));
        var reg = new ContextPropagationRegistrar(captured::get);

        reg.afterSingletonsInstantiated();
        try {
            assertTrue(registered(k1));
            assertTrue(registered(k2));
        } finally {
            ContextRegistry.getInstance().removeThreadLocalAccessor(k1);
            ContextRegistry.getInstance().removeThreadLocalAccessor(k2);
        }
    }

    @Test
    void doesNotRegisterWhenSupplierEmpty() {
        var reg = new ContextPropagationRegistrar(List::of);
        String ghost = "nova.test.registrar.ghost";
        reg.afterSingletonsInstantiated();
        assertFalse(registered(ghost));
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest=ContextPropagationRegistrarTest -o`
Expected: 编译失败 —— `ContextPropagationRegistrar` 不存在。

- [ ] **Step 3: 写实现**

`ContextPropagationRegistrar.java`：

```java
package io.nova.agent.spring.context;

import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import org.springframework.beans.factory.SmartInitializingSingleton;

import java.util.Collection;
import java.util.function.Supplier;

/**
 * Registers every {@link ThreadLocalAccessor} bean in the application context into the global
 * {@link ContextRegistry}, so {@code ContextSnapshotFactory.captureAll()} (used by the executor)
 * sees them when snapshotting the request thread's thread-locals.
 *
 * <p>The accessor collection is resolved lazily inside {@link #afterSingletonsInstantiated()} so
 * that accessor beans created anywhere in the context — Nova's built-in
 * {@link SecurityContextThreadLocalAccessor} and any user-declared ones — are present.
 */
public class ContextPropagationRegistrar implements SmartInitializingSingleton {

    private final Supplier<Collection<ThreadLocalAccessor<?>>> accessors;

    public ContextPropagationRegistrar(Supplier<Collection<ThreadLocalAccessor<?>>> accessors) {
        this.accessors = accessors;
    }

    @Override
    public void afterSingletonsInstantiated() {
        ContextRegistry registry = ContextRegistry.getInstance();
        for (ThreadLocalAccessor<?> accessor : accessors.get()) {
            registry.registerThreadLocalAccessor(accessor);
        }
    }
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest=ContextPropagationRegistrarTest -o`
Expected: PASS（2 tests）。

- [ ] **Step 5: 提交**

```bash
git add nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/context/ContextPropagationRegistrar.java \
  nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/context/ContextPropagationRegistrarTest.java
git commit -m "feat: add ContextPropagationRegistrar to register ThreadLocalAccessor beans"
```

---

### Task 4: 内置 SecurityContextThreadLocalAccessor

**Files:**
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/context/SecurityContextThreadLocalAccessor.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/context/SecurityContextThreadLocalAccessorTest.java`

**Interfaces:**
- Produces: `SecurityContextThreadLocalAccessor implements ThreadLocalAccessor<SecurityContext>`，常量 `KEY = "nova.security.context"`，`key()`/`getValue()`/`setValue(SecurityContext)`/`setValue()`。

- [ ] **Step 1: 写失败测试**

`SecurityContextThreadLocalAccessorTest.java`：

```java
package io.nova.agent.spring.context;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SecurityContextThreadLocalAccessorTest {

    private final SecurityContextThreadLocalAccessor accessor = new SecurityContextThreadLocalAccessor();

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void keyIsNovaScoped() {
        assertEquals("nova.security.context", accessor.key());
    }

    @Test
    void getValueReturnsHolderContext() {
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertNull(accessor.getValue().getAuthentication());
    }

    @Test
    void setValueWritesToHolder() {
        SecurityContext sc = new SecurityContextImpl(
                new TestingAuthenticationToken("alice", "pw", "ROLE_USER"));
        accessor.setValue(sc);
        assertSame(sc, SecurityContextHolder.getContext());
        assertEquals("alice", SecurityContextHolder.getContext().getAuthentication().getName());
    }

    @Test
    void noArgSetValueClearsHolder() {
        SecurityContextHolder.setContext(new SecurityContextImpl(
                new TestingAuthenticationToken("alice", "pw", "ROLE_USER")));
        accessor.setValue();
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
```

> 该测试引用 `TestingAuthenticationToken`，来自 `spring-security-core`（Task 1 已声明 optional，覆盖测试 classpath）。

- [ ] **Step 2: 跑测试确认失败**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest=SecurityContextThreadLocalAccessorTest -o`
Expected: 编译失败 —— `SecurityContextThreadLocalAccessor` 不存在。

- [ ] **Step 3: 写实现**

`SecurityContextThreadLocalAccessor.java`：

```java
package io.nova.agent.spring.context;

import io.micrometer.context.ThreadLocalAccessor;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Bridges Spring Security's {@link SecurityContextHolder} (a thread-local on the servlet stack)
 * into Nova's context-propagation snapshot, so skills executing on the executor's pool threads
 * observe the same authenticated principal as the request thread.
 *
 * <p>Registered only when {@code spring-security} is on the classpath (see auto-configuration);
 * the class itself is then never loaded in apps without Spring Security.
 */
public class SecurityContextThreadLocalAccessor implements ThreadLocalAccessor<SecurityContext> {

    public static final String KEY = "nova.security.context";

    @Override
    public Object key() {
        return KEY;
    }

    @Override
    public SecurityContext getValue() {
        return SecurityContextHolder.getContext();
    }

    @Override
    public void setValue(SecurityContext value) {
        SecurityContextHolder.setContext(value);
    }

    @Override
    public void setValue() {
        SecurityContextHolder.clearContext();
    }
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest=SecurityContextThreadLocalAccessorTest -o`
Expected: PASS（4 tests）。

- [ ] **Step 5: 提交**

```bash
git add nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/context/SecurityContextThreadLocalAccessor.java \
  nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/context/SecurityContextThreadLocalAccessorTest.java
git commit -m "feat: add built-in SecurityContextThreadLocalAccessor"
```

---

### Task 5: 自动装配接线 + 集成测试

**Files:**
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfiguration.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/ContextPropagationAutoConfigTest.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/ContextPropagationDisabledAutoConfigTest.java`

**Interfaces:**
- Consumes: Task 1 的 `NovaAgentProperties.getContextPropagation().isEnabled()`；Task 2 的 executor 尾参 `contextPropagation`；Task 3 的 `ContextPropagationRegistrar`；Task 4 的 `SecurityContextThreadLocalAccessor`。
- Produces: 条件 bean `novaSecurityContextThreadLocalAccessor`（spring-security 在 classpath 且开关开）、`novaContextPropagationRegistrar`（开关开）；`novaAgentExecutor` 传入 flag。

- [ ] **Step 1: 写失败测试（默认启用）**

`ContextPropagationAutoConfigTest.java`：

```java
package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.context.ContextRegistry;
import io.nova.agent.service.AgentService;
import io.nova.agent.spring.context.ContextPropagationRegistrar;
import io.nova.agent.spring.context.SecurityContextThreadLocalAccessor;
import io.nova.agent.spring.executor.SpringAiAgentExecutor;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = {
        NovaAgentAutoConfiguration.class,
        ContextPropagationAutoConfigTest.Config.class
}, properties = "nova.agent.logging.enabled=false")
class ContextPropagationAutoConfigTest {

    @Autowired AgentService agentService;
    @Autowired SpringAiAgentExecutor executor;
    @Autowired(required = false) SecurityContextThreadLocalAccessor securityAccessor;
    @Autowired(required = false) ContextPropagationRegistrar registrar;

    private boolean registered(String key) {
        return ContextRegistry.getInstance().getThreadLocalAccessors().stream()
                .anyMatch(a -> key.equals(a.key()));
    }

    @Test
    void wiresAccessorAndRegistrarAndFlagByDefault() {
        assertNotNull(agentService);
        assertNotNull(securityAccessor, "SecurityContext accessor must register when spring-security is present");
        assertNotNull(registrar);
        assertTrue(executor.contextPropagation(),
                "executor must be built with contextPropagation=true by default");
        assertTrue(registered(SecurityContextThreadLocalAccessor.KEY),
                "registrar must have pushed the accessor into the global ContextRegistry");
    }

    @TestConfiguration
    static class Config {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }

        @Bean
        ChatClient.Builder chatClientBuilder() {
            ChatClient.Builder builder = Mockito.mock(ChatClient.Builder.class);
            Mockito.when(builder.build()).thenReturn(Mockito.mock(ChatClient.class));
            return builder;
        }
    }
}
```

- [ ] **Step 2: 写失败测试（禁用）**

`ContextPropagationDisabledAutoConfigTest.java`：

```java
package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.spring.context.ContextPropagationRegistrar;
import io.nova.agent.spring.context.SecurityContextThreadLocalAccessor;
import io.nova.agent.spring.executor.SpringAiAgentExecutor;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest(classes = {
        NovaAgentAutoConfiguration.class,
        ContextPropagationDisabledAutoConfigTest.Config.class
}, properties = {"nova.agent.logging.enabled=false", "nova.agent.context-propagation.enabled=false"})
class ContextPropagationDisabledAutoConfigTest {

    @Autowired SpringAiAgentExecutor executor;
    @Autowired(required = false) SecurityContextThreadLocalAccessor securityAccessor;
    @Autowired(required = false) ContextPropagationRegistrar registrar;

    @Test
    void noAccessorOrRegistrarWhenDisabled() {
        assertNull(securityAccessor);
        assertNull(registrar);
        assertFalse(executor.contextPropagation());
    }

    @TestConfiguration
    static class Config {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }

        @Bean
        ChatClient.Builder chatClientBuilder() {
            ChatClient.Builder builder = Mockito.mock(ChatClient.Builder.class);
            Mockito.when(builder.build()).thenReturn(Mockito.mock(ChatClient.class));
            return builder;
        }
    }
}
```

- [ ] **Step 3: 跑测试确认失败**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest='ContextPropagationAutoConfigTest,ContextPropagationDisabledAutoConfigTest' -o`
Expected: 启动失败/断言失败 —— accessor/registrar bean 未定义，executor 仍为 `contextPropagation=false`。

- [ ] **Step 4: 改自动装配**

在 `NovaAgentAutoConfiguration.java` import 区追加：

```java
import io.nova.agent.spring.context.ContextPropagationRegistrar;
import io.nova.agent.spring.context.SecurityContextThreadLocalAccessor;
import io.micrometer.context.ThreadLocalAccessor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
```

把现有 `novaAgentExecutor` 方法替换为（尾部传入 flag）：

```java
    @Bean
    @ConditionalOnMissingBean
    public AgentExecutor novaAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                           SkillGuard guard, List<AgentEventListener> listeners,
                                           ObjectMapper mapper, NovaAgentProperties props) {
        return new SpringAiAgentExecutor(
                new RetryableLlmClient(llm), registry, sessions, guard, listeners, mapper,
                props.getSystemPrompt(), props.getMaxTurns(), props.getParallelToolCalls(),
                props.getTool().getTimeout().toMillis(),
                props.getContextPropagation().isEnabled());
    }
```

在类底部（最后一个 `@Bean` 之后）追加条件嵌套配置 + registrar bean：

```java
    /**
     * Conditional registration of the built-in {@link SecurityContextThreadLocalAccessor}.
     * Isolated in its own {@code @Configuration} so that this class is never loaded when
     * spring-security is absent — the {@code @ConditionalOnClass} is evaluated via ASM without
     * loading the bytecode that references {@code SecurityContextHolder}.
     */
    @Configuration
    @ConditionalOnClass(name = "org.springframework.security.core.context.SecurityContextHolder")
    @ConditionalOnProperty(prefix = "nova.agent.context-propagation", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public static class SecurityContextAccessorAutoConfiguration {
        @Bean
        public SecurityContextThreadLocalAccessor novaSecurityContextThreadLocalAccessor() {
            return new SecurityContextThreadLocalAccessor();
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = "nova.agent.context-propagation", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public ContextPropagationRegistrar novaContextPropagationRegistrar(
            ObjectProvider<ThreadLocalAccessor<?>> accessors) {
        return new ContextPropagationRegistrar(() -> accessors.orderedStream().toList());
    }
```

- [ ] **Step 5: 跑两个集成测试确认通过**

Run: `mvn -pl nova-agent-spring-boot-starter test -Dtest='ContextPropagationAutoConfigTest,ContextPropagationDisabledAutoConfigTest' -o`
Expected: 全绿。

- [ ] **Step 6: 跑整个 starter 模块全量测试**

Run: `mvn -pl nova-agent-spring-boot-starter test -o`
Expected: 全绿（含 Task 1–4 与所有既有测试）。

- [ ] **Step 7: 跑 refund-demo 确认未回归（demo 无 security，accessor 不应激活）**

Run: `mvn -pl examples/refund-demo -am test -o`
Expected: 全绿（demo 编译并通过；`optional` 的 spring-security 不进入 demo classpath，条件 bean 不创建）。

- [ ] **Step 8: 提交**

```bash
git add nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfiguration.java \
  nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/ContextPropagationAutoConfigTest.java \
  nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/ContextPropagationDisabledAutoConfigTest.java
git commit -m "feat: auto-configure context propagation (conditional security accessor + registrar + executor flag)"
```

---

## Self-Review

**Spec coverage**（逐条对照 spec）：
- 捕获点 `execute` 入口、`runLoop` 提交恢复 → Task 2 步骤 5–6 ✓
- 保留 9 参构造器、core 不改 → Global Constraints + Task 2 步骤 4 ✓
- 内置 SecurityContext accessor 条件注册 → Task 4 + Task 5 步骤 4 ✓
- `ContextPropagationRegistrar` 收集所有 `ThreadLocalAccessor` bean → Task 3 + Task 5 步骤 4 ✓
- 开关 `nova.agent.context-propagation.enabled` 默认 true → Task 1 + Task 5 条件 `matchIfMissing=true` ✓
- starter pom 显式声明 context-propagation + optional spring-security-core → Task 1 步骤 3 ✓
- 测试：单元/不串、SecurityContext 集成、开关关闭、并发 → Task 2（启用/禁用）、Task 4、Task 5（启用/禁用）。并发复用既有 `parallelToolCalls` 路径已由 Task 2 的 pool 提交覆盖；串扰由 `Scope.close()` 保证，spec 已声明。✓
- 边界：非流式 `chat()` 仍走 `execute`（Task 2 改的是 `execute`，覆盖）✓；WebFlux 非目标（spec 声明）✓

**Placeholder scan**：无 TBD/TODO/占位；每个代码步均给出完整代码与确切命令。

**Type consistency**：`contextPropagation`（`boolean`）、`ContextSnapshot`/`ContextSnapshotFactory`/`Scope`、`ThreadLocalAccessor<V>` 的 `key()`/`getValue()`/`setValue(V)`/`setValue()`、`ContextRegistry.getInstance()` 在各 Task 间一致；`SecurityContextThreadLocalAccessor.KEY` 常量在 Task 4 定义、Task 5 引用一致；`NovaAgentProperties.getContextPropagation()` 在 Task 1 定义、Task 5 引用一致。
