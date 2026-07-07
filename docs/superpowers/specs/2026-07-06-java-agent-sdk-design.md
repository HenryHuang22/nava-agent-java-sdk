# Nova Agent Java SDK — 设计文档

- 状态:草案(brainstorming 阶段产出)
- 日期:2026-07-06
- 作者:@houruihuang(与 Claude 协作)

## 1. 背景与目标

给 Java 应用(第一版聚焦 Spring Boot)提供一个 SDK,让开发者只需在业务方法上加注解,应用即可成为一个能听懂自然语言、自主调用自身方法完成任务的 Agent。

- **定位**:对内嵌入 Agent 主流程。SDK 内部跑 LLM ↔ tool 循环,应用对外提供 Agent 入口。
- **技术栈**:Spring Boot 优先,基于 Spring AI 的 `ChatClient` 抽象。
- **接入体验**:引入一个 starter + 在业务方法上加注解 + 自己写一个 Controller,零其它配置即可跑通。

### 非目标(明确不做)

- 把方法暴露为 MCP Server / HTTP Function-Calling endpoint(留给未来 transport 模块)
- 多 Agent 编排 / Sub-agent
- RAG / 向量检索(交给使用者用 Spring AI 自行组合)
- Prompt 版本化管理、成本预算控制、Skill 热更新
- 非 Spring 环境适配(Quarkus / Micronaut starter)

## 2. 总体架构

采用 **core + starter** 两模块划分:

```
┌──────────────────────────────────────────────────────────────┐
│  nova-agent-spring-boot-starter                              │
│  · NovaAgentAutoConfiguration 自动装配                       │
│  · SkillBeanPostProcessor(扫描 Spring Bean 上的注解)        │
│  · SpringAiAgentExecutor(默认 Executor,基于 ChatClient)    │
│  · InMemorySessionStore(默认实现,Caffeine)                │
│  · LoggingAgentEventListener + Micrometer/Observation 埋点  │
│  · 暴露 AgentService Bean 作为唯一对外入口                   │
└──────────────────────────────┬───────────────────────────────┘
                               │ depends on
                               ▼
┌──────────────────────────────────────────────────────────────┐
│  nova-agent-core                                             │
│  · 注解:@AgentSkillGroup / @AgentSkill / @Param /           │
│         @AgentResult / @Example                              │
│  · SkillDescriptor + SkillRegistry                           │
│  · JsonSchemaGenerator(参数/结果 → JSON Schema)             │
│  · AgentExecutor SPI                                         │
│  · SessionStore SPI + Message 模型                          │
│  · SkillGuard SPI                                            │
│  · AgentEventListener + AgentEvent 模型                     │
│  · AgentService 接口                                         │
└──────────────────────────────────────────────────────────────┘
```

**边界约束**:`core` 不依赖 `spring-context`、`spring-ai-*`。core 依赖仅:`jackson-databind`(schema 生成)、`slf4j-api`、`reactor-core`(流式 API)。

**starter** 依赖:`nova-agent-core` + `spring-boot-starter` + `spring-ai-client`(使用者自选 provider,如 `spring-ai-openai-spring-boot-starter`)+ `micrometer-observation` + `caffeine`。

### 使用者体验目标

```xml
<dependency>
  <groupId>io.nova</groupId>
  <artifactId>nova-agent-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

```yaml
spring:
  ai:
    openai:
      api-key: ${OPENAI_KEY}
      chat.options.model: gpt-4o-mini
nova:
  agent:
    max-turns: 8
    session:
      store: in-memory
      ttl: 30m
    streaming:
      enabled: true
```

```java
@Service
class RefundSkills {
  @AgentSkill(description = "根据订单号发起退款")
  public RefundResult refund(
      @Param(description = "订单号") String orderId,
      @Param(description = "退款原因", required = false) String reason) { ... }
}

@RestController
class ChatController {
  private final AgentService agent;
  ChatController(AgentService a) { this.agent = a; }

  @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  Flux<AgentEvent> chat(@RequestBody ChatReq req) {
    return agent.streamChat(req.sessionId(), req.prompt());
  }
}
```

## 3. 注解与 Skill 元模型

### 3.1 注解集合

```java
// core:io.nova.agent.annotation

/** 标在类上:声明这个类里包含若干 skill,可选。 */
@Target(TYPE) @Retention(RUNTIME)
public @interface AgentSkillGroup {
  /** 组名,用于日志、metrics tag 和 SkillGuard 匹配;默认取类简单名。 */
  String value() default "";
  /** 组级描述,拼到每个方法的 description 前缀,供 LLM 消歧。 */
  String description() default "";
  /** 组级开关,false 时组内所有 skill 都不注册;默认 true。 */
  boolean enabled() default true;
}

/** 标在方法上:声明该方法可被 Agent 调用。 */
@Target(METHOD) @Retention(RUNTIME)
public @interface AgentSkill {
  /** 对外暴露的 skill 名(LLM 看到的 name);默认取方法名 → snake_case。 */
  String name() default "";
  /** 一句话描述,LLM 依据它判断是否调用;必填(空则启动期报错)。 */
  String description();
  /** 使用示例,拼到 description 尾部。 */
  String[] examples() default {};
  /** 抛异常时的策略;默认回填给 LLM 让它自愈。 */
  ErrorPolicy onError() default ErrorPolicy.RETURN_TO_MODEL;
  /** 标签,用于 SkillGuard/metrics 过滤(如 "read-only", "destructive")。 */
  String[] tags() default {};
  /** 单次调用超时(ms),0 表示走全局默认。 */
  long timeoutMs() default 0;
}

/** 标在参数上:细化参数元数据(可选)。 */
@Target(PARAMETER) @Retention(RUNTIME)
public @interface Param {
  String name() default "";
  String description() default "";
  boolean required() default true;
  String example() default "";
}

/** 标在方法上:细化返回值元数据(可选)。 */
@Target(METHOD) @Retention(RUNTIME)
public @interface AgentResult {
  String description() default "";
}

/** 标在方法上:显式示例(输入 → 输出),可重复。 */
@Target(METHOD) @Retention(RUNTIME)
@Repeatable(Examples.class)
public @interface Example {
  String input();
  String output();
  String note() default "";
}

public enum ErrorPolicy { RETURN_TO_MODEL, FAIL_FAST }
```

### 3.2 参数名策略

- 优先读 Java 8 `-parameters` 编译产物(`Parameter#getName()`)
- 没开时 fallback 到 `@Param(name=...)`
- 两者都没有:**启动期报错并列出问题方法**(fail fast,不容忍 `arg0`/`arg1` 传给 LLM)

### 3.3 支持的类型 → JSON Schema

| Java 类型 | JSON Schema |
|---|---|
| `String` / `char` | `string` |
| `int/long/Integer/Long/BigInteger` | `integer` |
| `float/double/BigDecimal` | `number` |
| `boolean/Boolean` | `boolean` |
| `LocalDate` | `string` + `format: date` |
| `LocalDateTime/Instant/OffsetDateTime` | `string` + `format: date-time` |
| `enum` | `string` + `enum: [...]` |
| POJO(有 getter/record) | `object` + 递归 properties |
| `List<T>/Set<T>/T[]` | `array` |
| `Map<String, V>` | `object` + `additionalProperties` |
| `Optional<T>` | `T` 且 `required: false` |
| `void` 返回值 | 统一返回 `{"ok": true}` |

**不支持,启动期报错**:`Object`、原始 `Map`(无泛型)、递归自引用类型、`Mono/Flux` 作为参数或返回值(第一版 skill 方法只支持同步)。

### 3.4 SkillDescriptor(runtime 内部模型)

```java
public record SkillDescriptor(
    String name,                    // "refund_order"
    String description,             // 组描述 + 方法描述 + examples 拼接
    String[] tags,
    ErrorPolicy onError,
    long timeoutMs,
    JsonSchema inputSchema,
    JsonSchema outputSchema,
    List<ExamplePair> examples,
    SkillInvoker invoker            // 封装 bean + Method + 参数绑定 + 反射调用
) {}
```

`SkillInvoker` 内部持有 Spring Bean 引用(含 AOP 代理),接收 `Map<String, Object>` 参数,按 name 绑定回 Method 形参,反射调用。参数反序列化用 Jackson,反序列化失败**不抛给上游**,包成 `ToolExecutionError` 事件走错误策略。

### 3.5 命名冲突

同名 skill 出现两次 → 启动期报错,消息列出两个方法的完整签名。使用者可用 `@AgentSkill(name = "...")` 显式命名解决。

## 4. 运行时:Registry / Executor / Session

### 4.1 启动流程

```
Spring Boot 启动
   ▼
NovaAgentAutoConfiguration 装配 Bean
   ▼
SkillBeanPostProcessor 在每个 Bean 初始化后:
   · 扫描类上 @AgentSkillGroup
   · 扫描方法上 @AgentSkill
   · 构建 SkillDescriptor(生成 JSON Schema、封装 SkillInvoker)
   · 冲突检查 / 参数名检查 / 类型支持检查:有问题直接抛,Boot 起不来
   · 注册到 SkillRegistry
   ▼
启动完成后 SkillRegistry immutable
   ▼
INFO 日志:"Nova Agent registered N skills: [refund_order, ...]"
```

**为什么在 BeanPostProcessor 里做**:比 `ApplicationRunner` 早,坏注解让 Boot 直接失败;拿到的是真实 Bean(含 AOP 代理),`SkillInvoker` 天然继承事务/Security。

### 4.2 四个核心 SPI

```java
public interface SkillRegistry {
    Collection<SkillDescriptor> all();
    Optional<SkillDescriptor> find(String name);
    Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> p);
}

public interface AgentExecutor {
    Flux<AgentEvent> execute(AgentRequest req);   // 同步 chat 内部也走这个
}

public interface SessionStore {
    Session load(String sessionId);
    void save(Session session);
    void delete(String sessionId);
}

public interface SkillGuard {
    /** 每轮 prompt 组装前调用,过滤 LLM 可见 skill;默认放行全部。 */
    Collection<SkillDescriptor> visibleSkills(AgentContext ctx, Collection<SkillDescriptor> all);
    /** 单次调用前的最终闸门;抛 SkillDeniedException 会作为错误 observation 回填。 */
    void checkInvoke(SkillDescriptor skill, Map<String, Object> args, AgentContext ctx);
}
```

**starter 提供的默认实现**:
- `InMemorySkillRegistry`(HashMap,启动后 immutable)
- `SpringAiAgentExecutor`
- `InMemorySessionStore`(Caffeine,TTL 默认 30 分钟)
- `AllowAllSkillGuard`(放行,仅日志)

均以 `@ConditionalOnMissingBean` 装配,使用者标 `@Bean` 覆盖即可。

### 4.3 SpringAiAgentExecutor 主循环

```
loop turn = 1..maxTurns:
  1. 组装 Prompt:
       system prompt(可覆盖)
     + session 历史
     + 本轮用户输入
     + SkillGuard.visibleSkills 过滤后的 skill 列表
  2. ChatClient.stream():
       · token 流 → 发 AgentEvent.TokenDelta
       · assistant 消息 → AgentEvent.AssistantMessage
  3. 无 tool_calls → 发 AgentEvent.Finished, break
  4. 对每个 tool_call(并行,默认并发 8):
       · SkillGuard.checkInvoke:拒绝 → SkillDenied observation
       · AgentEvent.ToolCallStart
       · SkillInvoker.invoke:
           成功 → observation = 结果 JSON
           异常 + RETURN_TO_MODEL → 错误 observation,继续
           异常 + FAIL_FAST → AgentEvent.Failed, break
       · AgentEvent.ToolCallEnd(耗时、成败)
  5. observations 拼进 session 历史,下一轮

turn > maxTurns → AgentEvent.Failed(reason=MAX_TURNS)
```

**Session 持久化时机**:每轮结束 flush 一次;崩溃恢复粒度 = 一轮。

**取消**:`Flux` 被下游 cancel(用户断连)→ 中断当前循环、发 `AgentEvent.Cancelled`、把已完成部分写回 session。

### 4.4 AgentEvent(sealed)

```java
public sealed interface AgentEvent {
    record TokenDelta(String text) implements AgentEvent {}
    record AssistantMessage(String content, List<ToolCall> toolCalls) implements AgentEvent {}
    record ToolCallStart(String id, String skillName, Map<String,Object> args) implements AgentEvent {}
    record ToolCallEnd(String id, String skillName, Object result, Throwable error, long durationMs) implements AgentEvent {}
    record Finished(String finalAnswer, int turns, TokenUsage usage) implements AgentEvent {}
    record Failed(String reason, Throwable cause) implements AgentEvent {}
    record Cancelled() implements AgentEvent {}
}
```

流式和同步共用一套事件:`chat()` 内部对 `streamChat().reduce(...)` 合成 `ChatResponse`,不写两套控制流。

### 4.5 AgentService(唯一对外 API)

```java
public interface AgentService {
    ChatResponse chat(String prompt);
    ChatResponse chat(String sessionId, String prompt);
    Flux<AgentEvent> streamChat(String sessionId, String prompt);
    void clearSession(String sessionId);
}

public record ChatResponse(
    String answer,
    int turns,
    List<ToolCallRecord> toolCalls,
    TokenUsage usage
) {}
```

`AgentContext` 由使用者在调用点构造,SDK 不侵入 `SecurityContextHolder`:

```java
AgentRequest.builder()
    .sessionId(sid).prompt(userPrompt)
    .attribute("userId", currentUser.getId())
    .attribute("roles", currentUser.getRoles())
    .build();
```

### 4.6 配置项

```yaml
nova:
  agent:
    max-turns: 8
    parallel-tool-calls: 8
    system-prompt: |
      You are a helpful agent...
    session:
      store: in-memory        # in-memory | custom
      ttl: 30m
      max-messages: 50        # 单 session 消息滑窗
    streaming:
      enabled: true
    executor:
      thread-pool-size: 16
    tool:
      timeout: 30s            # skill 调用全局默认超时
```

## 5. 可观测性

### 5.1 Metrics(Micrometer)

指标全部带 `application`、`skill.group`、`skill.name` 标签(可用时)。

| Metric | 类型 | 说明 |
|---|---|---|
| `nova.agent.chat` | Timer | 端到端耗时;tag `outcome=finished\|failed\|cancelled` |
| `nova.agent.turn` | Counter | 累计轮数;tag `outcome` |
| `nova.agent.turns.per_chat` | DistributionSummary | 每次 chat 的轮数分布 |
| `nova.agent.llm.call` | Timer | LLM 调用耗时;tag `model` |
| `nova.agent.llm.tokens` | Counter | token 消耗;tag `direction=input\|output`, `model` |
| `nova.agent.tool.call` | Timer | skill 调用耗时;tag `skill`, `group`, `outcome=success\|error\|denied` |
| `nova.agent.session.size` | Gauge | 活跃 session 数(仅 in-memory 实现) |

### 5.2 Tracing(Spring Observation)

每次 chat 一个根 span,内部嵌套:

```
nova.agent.chat  (root)
├─ nova.agent.turn (turn=1)
│  ├─ nova.agent.llm.call
│  └─ nova.agent.tool.call (skill=refund_order)
├─ nova.agent.turn (turn=2)
│  └─ nova.agent.llm.call
```

Span 属性:`session.id`(哈希前缀,不落原文)、`skill.name`、`turn.index`、`llm.model`、`llm.tokens.input/output`。

### 5.3 AgentEventListener SPI

```java
public interface AgentEventListener {
    default void onEvent(AgentEvent event, AgentContext ctx) {}
}
```

多个 Listener Bean 都会注册,顺序调用。Listener 抛异常不影响主循环(catch + warn 日志)。

starter 内置 `LoggingAgentEventListener`(可通过 `nova.agent.logging.enabled=false` 关):

```
INFO  [session=abc123 turn=1] LLM call model=gpt-4o-mini tokens=in:512/out:87 duration=812ms
INFO  [session=abc123 turn=1] Tool call skill=refund_order args={orderId=ORD-42} → success duration=124ms
INFO  [session=abc123]        Finished turns=2 total_duration=1.4s
```

## 6. 错误处理

### 6.1 四类错误

| 来源 | 处理 | 是否终止 Agent |
|---|---|---|
| 参数反序列化失败(LLM 传了错的 JSON) | `ToolExecutionError` 回填给 LLM | 否 |
| Skill 方法抛业务异常 | 按 `@AgentSkill.onError` 处理(默认 `RETURN_TO_MODEL`) | 取决于 policy |
| SkillGuard 拒绝(`SkillDeniedException`) | 包成 observation 告知 LLM"无权限" | 否 |
| LLM 调用失败(网络/限流/token) | Executor 内一次指数退避重试(初始 500ms,倍数 2,上限 3s);仍失败 → `AgentEvent.Failed` | 是 |

### 6.2 回填给 LLM 的错误 observation(固定 schema)

```json
{
  "error": true,
  "type": "SKILL_EXCEPTION | INVALID_ARGUMENTS | SKILL_DENIED | TIMEOUT",
  "skill": "refund_order",
  "message": "订单已退款,不能重复退款",
  "hint": "检查订单状态后再决定要不要重试"
}
```

### 6.3 超时

- 每个 skill 默认 30s 超时,全局可通过 `nova.agent.tool.timeout` 改,方法级可通过 `@AgentSkill(timeoutMs=...)` 覆盖
- 靠 `Future.get(timeout)` 实现;超时不能真正中断反射调用中的线程,方法可能继续跑到完
- 文档明说这一限制,推荐 skill 方法内部自己检查 `Thread.interrupted()`

### 6.4 MAX_TURNS

达到 `max-turns` 但 LLM 仍在要 tool_call → `AgentEvent.Failed(reason=MAX_TURNS)`,把最后一轮 LLM 的自然语言回复作为"部分答案"带出。

## 7. 安全

### 7.1 AgentContext 桥接

使用者从自己的 `SecurityContextHolder` / HTTP header 取当前用户,填 `AgentContext.attributes`。SDK **不**直接读 `SecurityContextHolder`。

### 7.2 SkillGuard 两层防御

- `visibleSkills(ctx, all)`:每轮 prompt 组装前调用,过滤 LLM 可见 skill(推荐用法:管理员工具对普通用户完全不可见)
- `checkInvoke(skill, args, ctx)`:每次调用前的最终闸门,可拿具体 args 做细粒度判断(如"只能退款自己订单"),拒绝抛 `SkillDeniedException`

**双层理由**:让 LLM 根本看不见 > 让它看见后拒绝(避免反复尝试禁用工具浪费轮数);`checkInvoke` 是防御纵深,防止 `visibleSkills` 逻辑写漏。

### 7.3 默认与文档

- 默认 `AllowAllSkillGuard`:放行,只 debug 日志提示"如需鉴权,实现 SkillGuard"
- 文档提供"接 Spring Security"的样例代码
- 所有 `SkillDenied` 事件走 `AgentEvent.ToolCallEnd`,使用者接 Logger/DB 都行
- SDK **不**过滤 skill 参数/返回值中的敏感数据;文档给"方法内脱敏"和"EventListener 出站脱敏"两种最佳实践

## 8. MVP 交付清单

| 分类 | 交付项 |
|---|---|
| 模块 | `nova-agent-core`、`nova-agent-spring-boot-starter` |
| 注解 | `@AgentSkillGroup`、`@AgentSkill`、`@Param`、`@AgentResult`、`@Example` |
| 发现 | `SkillBeanPostProcessor`,启动期完整校验 |
| Schema | 参数与返回类型 → JSON Schema(第 3.3 节支持类型) |
| Registry | `InMemorySkillRegistry`(启动后 immutable) |
| Executor | `SpringAiAgentExecutor`:ReAct 循环、并行 tool_call |
| SPI | Registry、Executor、SessionStore、SkillGuard 四个核心 SPI(`@ConditionalOnMissingBean` 覆盖)+ AgentEventListener 扩展点 |
| 会话 | `InMemorySessionStore`(Caffeine,TTL 30m,滑窗 50 条) |
| API | `AgentService` Bean 四个方法(第 4.5 节) |
| 事件 | `AgentEvent` sealed 类型 7 种,流式/同步共用 |
| 可观测 | Micrometer 7 指标 + Spring Observation Span + `LoggingAgentEventListener` |
| 错误 | 4 类错误统一 observation JSON;LLM 一次退避重试;skill 默认 30s 超时 |
| 安全 | `AllowAllSkillGuard` 默认;`AgentContext.attribute(...)` 桥接使用者 SecurityContext |
| 配置 | `nova.agent.*` 命名空间;`NovaAgentAutoConfiguration` |
| 示例 | `examples/refund-demo` Spring Boot 项目,含 3 个 skill + 一个 SSE Controller |
| 文档 | `README.md`(五分钟上手)+ `docs/`(注解参考、SPI 扩展、Spring Security 接入、可观测性对接) |
| 测试 | 每个模块 ≥ 80% 覆盖;`spring-boot-starter-test` 集成测试跑通"扫描 → chat → tool → 事件"全链路 |

### 版本路线

- **v0.1.0(MVP)**:上表内容,发 Maven Central preview
- **v0.2.0**:MCP transport + JDBC 会话存储参考实现
- **v0.3.0**:人工审批(Human-in-the-loop)+ 多 Agent 编排

### 兼容性目标

- Java 17+(使用 sealed types、records)
- Spring Boot 3.2+
- Spring AI 1.0+(GA 后锁版本)

## 9. 风险与缓解

| 风险 | 缓解 |
|---|---|
| Spring AI API 未稳定,可能破坏性变更 | Executor SPI 隔离,升级时只改 `SpringAiAgentExecutor` |
| Schema 生成对复杂 POJO 不完备 | 启动期显式列出不支持类型并抛错,不留运行时坑 |
| 反射调用无法真正中断超时 skill | 文档明说;推荐方法内检查 `Thread.interrupted()` |
| LLM 幻觉调不存在的 skill / 传错参数 | 回填错误 observation,LLM 自愈;metrics 高频计数提示 description 需要改进 |
| 使用者未开 `-parameters` 编译 | 启动期显式报错,列出问题方法;文档强调 Maven/Gradle 编译配置 |
