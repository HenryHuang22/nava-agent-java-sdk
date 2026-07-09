# Skill 执行线程的 ThreadLocal 上下文透明传播

- 日期: 2026-07-08
- 状态: 设计已确认，待实现
- 适用栈: Servlet（阻塞），Spring Boot 3.2.5 / Spring AI 2.0.0

## 目标

让用户在 skill 方法体里原样写

```java
Authentication auth = SecurityContextHolder.getContext().getAuthentication();
Long userId = UserContextUtil.getCurrentUserId();
```

即可在 skill 的执行线程（Nova 自建的线程池）上拿到**正确值**——零 per-skill 配置、零 controller 改动、零注解。

## 非目标

- 不引入参数注入 API（`@ContextParam` 之类）。本设计只做"透明 ThreadLocal 传播"。
- 不改变 `SkillInvoker` / `AgentExecutor` SPI / `AgentRequest` / `nova-agent-core`。
- 不覆盖纯 WebFlux 栈（见"边界与已知限制"）。

## 根因

`SpringAiAgentExecutor.runLoop`（`nova-agent-spring-boot-starter/.../SpringAiAgentExecutor.java:120`）每个 turn 新建一个裸线程池：

```java
ExecutorService pool = Executors.newFixedThreadPool(...);
futures.add(pool.submit(() -> invokeSkill(tc, ctx)));
```

Spring / Reactor 的自动上下文传播只在 Reactor 自身 `Scheduler` 跨线程时生效，**不会**跨进这种手动 `ExecutorService.submit`。因此 `SecurityContextHolder` 等基于 `ThreadLocal` 的上下文在 pool 线程上是空的。这是 skill 里拿不到值的全部原因。

依赖前提：`io.micrometer:context-propagation` 需显式声明——spring-boot 3.2.5 BOM **不管理**此 artifact，且 `micrometer-observation` 虽以 compile scope 引用它，但标记 `<optional>true</optional>` 故不传递给本模块。版本锁在父 POM 属性 `context-propagation.version=1.1.1`（与 `micrometer-observation:1.12.5` 内部引用版本一致；沿用本工程 `caffeine` 的属性化版本约定），starter 以 `${context-propagation.version}` 引用。`spring-security-core` 由 BOM 管理（→ 6.2.4），声明为 `optional`。

## 机制：捕获 → 恢复

### 捕获点为什么选 `execute` 入口

调用链 `controller → DefaultAgentService.streamChat → SpringAiAgentExecutor.execute` 是**同步**的。`execute` 中 `Flux.defer(...)` 只把 `runLoop` 推迟到订阅时执行，但 `defer` 之前的几行（`sessions.load`、构造 `ctx`/`sink`）**立即在请求线程上运行**，而请求线程上 `SecurityContextHolder` 是有值的。

因此：在 `execute` 入口、`return Flux.defer` 之前捕获一次快照，能在请求线程上拿到完整上下文，且**不依赖** Spring 异步切换时上下文是否继续存活——这是最稳的捕获点。

### 改动示意

```java
// SpringAiAgentExecutor —— 字段
private static final ContextSnapshotFactory SNAPSHOT_FACTORY =
        ContextSnapshotFactory.builder().build();
private final boolean contextPropagation;

// execute(AgentRequest) —— Flux.defer 之前（同步、请求线程）
@Override
public Flux<AgentEvent> execute(AgentRequest req) {
    Session session = sessions.load(req.sessionId());
    AgentContext ctx = req.context() != null ? req.context()
            : new AgentContext(req.sessionId(), java.util.Map.of());
    Sinks.Many<AgentEvent> sink = Sinks.many().unicast().onBackpressureBuffer();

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

// runLoop —— 提交任务时恢复
futures.add(pool.submit(() -> {
    if (snapshot == null) return invokeSkill(tc, ctx);
    try (ContextSnapshot.Scope scope = snapshot.setThreadLocals()) {   // AutoCloseable
        return invokeSkill(tc, ctx);
    }
}));
```

`ContextSnapshot.Scope.close()` 会把 pool 线程的 ThreadLocal 还原成任务执行前的状态（fresh 线程上是 `null`）。由于 `newFixedThreadPool` 会复用线程，这一还原保证**并行任务之间、以及跨 turn 复用 pool 线程时不串**。

### 不改的东西

- `SkillInvoker.invoke(Map)` 签名不变。
- `AgentExecutor.execute(AgentRequest)` 签名不变（`snapshot` 是 executor 内部线程私有，不进 SPI）。
- `nova-agent-core` 完全不动，保持无 Spring / 无 micrometer 依赖。

## Accessor 注册（让快照真正带上 auth）

`ContextSnapshotFactory.captureAll()` 只捕获在全局 `ContextRegistry` 里**注册过 `ThreadLocalAccessor`** 的 ThreadLocal。Spring Security 在所有 setup 下并不保证自动注册 `SecurityContextHolder` 的 accessor，因此由 starter 自己保证：

### 内置 SecurityContext accessor

新类 `io.nova.agent.spring.context.SecurityContextThreadLocalAccessor`，实现 `io.micrometer.context.ThreadLocalAccessor<SecurityContext>`：

- `key()` → `"nova.security.context"`
- `getValue()` → `SecurityContextHolder.getContext()`
- `setValue(SecurityContext c)` → `SecurityContextHolder.setContext(c)`
- `setValue()`（无参，清除）→ `SecurityContextHolder.clearContext()`

仅在 classpath 有 spring-security 时生效（`@ConditionalOnClass(SecurityContextHolder.class)`）。

### 统一注册器

新类 `io.nova.agent.spring.context.ContextPropagationRegistrar`（`SmartInitializingSingleton` 或 `ApplicationRunner`，在所有 bean 就绪后执行）：收集上下文中所有 `ThreadLocalAccessor` bean（含上面的内置 SecurityContext accessor + 用户声明的），逐一注册进 `ContextRegistry.getInstance()`：

```java
void register() {
    accessors.forEach(a -> ContextRegistry.getInstance().registerThreadLocalAccessor(a));
}
```

### 用户自定义 ThreadLocal（任意业务上下文）

框架侧**不假设**业务上下文叫什么名字、是什么类型。`ContextPropagationRegistrar` 收集上下文中**所有** `ThreadLocalAccessor` bean 并注册——你为自己的任意 ThreadLocal 声明一个 bean 即可被全局捕获/恢复。key、值类型、取值来源全部由你定义：

```java
// 泛型模板：YourHolder / YourContext 换成你工程里实际的 ThreadLocal 持有者与值类型
@Bean
ThreadLocalAccessor<?, ?> myContextAccessor() {
    return new ThreadLocalAccessor<>() {
        public Object key() { return "myContext"; }
        public YourContext getValue() { return YourHolder.get(); }
        public void setValue(YourContext v) { YourHolder.set(v); }
        public void setValue() { YourHolder.clear(); }     // 无参 = 清除
    };
}
```

Nova 不绑定任何具体名字；内置的只有 `SecurityContextThreadLocalAccessor`（针对 Spring Security 标准 API），其余全部走上面这种用户自定义 bean。一次性、全局，不侵入任何 skill。

## 配置

新增 `nova.agent.context-propagation.enabled`（默认 `true`）：

- `true`（默认）：executor 捕获 + 恢复；注册器注册 accessor。skill 里 `SecurityContextHolder` 等可用。
- `false`：不捕获、不恢复（`snapshot == null`，零开销），行为退回现状。

默认值取 `true` 是因为这是本设计的核心价值；想保持旧行为可显式关闭。

## 改动清单

| 文件 | 改动 |
| --- | --- |
| `SpringAiAgentExecutor` | 构造器加 `boolean contextPropagation`；`execute` 入口捕获快照；`runLoop` 提交时恢复（约 12 行） |
| `NovaAgentAutoConfiguration` | `novaAgentExecutor` 注入 `props.getContextPropagation().isEnabled()` 传入 |
| `NovaAgentProperties` | 新增 `ContextPropagation` 子配置（`enabled`，默认 `true`） |
| 新增 `…spring.context.SecurityContextThreadLocalAccessor` | 条件内置 accessor |
| 新增 `…spring.context.ContextPropagationRegistrar` | 收集并注册所有 `ThreadLocalAccessor` bean |
| `pom.xml`（父 `nova-agent-parent`） | 加 `<context-propagation.version>1.1.1</context-propagation.version>` 属性 |
| `nova-agent-spring-boot-starter/pom.xml` | 显式声明 `context-propagation`（`<version>${context-propagation.version}</version>`，Boot BOM 不管理）；`spring-security-core` 声明为 `optional`（BOM 管理版本） |

`ContextSnapshotFactory` / `ContextSnapshot` / `ThreadLocalAccessor` / `ContextRegistry` 的确切 API 以 context-propagation 1.1.x（Spring Boot 3.2.5 对应版本）为准，实现时核对签名。

## 测试

1. **单元 / 不串**：自定义 ThreadLocal + accessor；在调用线程设值；经 `SpringAiAgentExecutor` 的 pool 执行一个断言可见该值的 skill；任务结束后再断言该 ThreadLocal 已被还原（在 pool 线程上为初始值）。覆盖 `parallelToolCalls > 1` 与 pool 线程复用。
2. **集成 / SecurityContext**：注册内置 accessor；在请求线程 `SecurityContextHolder.setContext(...)`；跑一个读 `SecurityContextHolder.getContext().getAuthentication()` 的 skill；断言 principal 正确。
3. **开关关闭**：`enabled=false`，断言不传播、不抛 NPE、`snapshot == null` 分支生效。
4. **并发**：N 个并行 skill 同时执行，各自都能读到捕获值。
5. **现有回归**：`SpringAiAgentExecutorToolTest` / `ParallelTest` / `RetryAndMaxTurnsTest` 全绿。

## 边界与已知限制

- 快照每次 `execute` 捕获一次（每次会话一次）。一个会话内 `SecurityContextHolder` 稳定，跨 turn 复用同一快照正确且高效。
- 非流式 `chat(sessionId, prompt)` 内部走 `streamChat().block()`，仍同步调用 `execute` → 捕获同样在请求线程，同样生效。
- `invokeSkill` 内 `guard.checkInvoke` 与 `d.invoker().invoke(tc.args())` 都在恢复后的 pool 线程上执行，二者都能读到上下文。
- **不在范围内**：纯 WebFlux 栈下 `SecurityContextHolder` 非 ThreadLocal（位于 Reactor Context），本设计不适用；如需支持需另走 Reactor Context + 响应式安全方案，本文档不展开。

## 向后兼容

- 默认 `enabled=true` 会改变行为（pool 线程上 `SecurityContextHolder` 从"空"变为"有值"）。这正是本设计目标，且可经 `enabled=false` 退回。
- 不改任何公开 SPI / 注解 / 方法签名。现有用户的 skill 代码、controller 代码、guard 代码均无需改动。
