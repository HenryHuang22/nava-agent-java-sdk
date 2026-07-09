# Skill-as-package：可插拔 SOP + 交互式作坊

- 日期: 2026-07-09
- 状态: 设计已确认，待实现
- 适用栈: Spring Boot 3.2.5 / Spring AI 2.0.0，`nova-agent-core` + `nova-agent-spring-boot-starter`

## 目标

在现有 `@AgentSkill`（Java 反射方法 = **原子能力**）之上，叠加两层：

1. **Skill 包（Layer 2）**：一个目录 + `SKILL.md` 就是一个"可插拔 SOP"。LLM 按需加载，加载后手册进入 session system prompt 常驻。手册指导模型**组合调用现有原子能力**——手册本身不执行任何代码。
2. **Skill Authoring（Layer 3）**：一套"造 skill"的工具。第一版做**开发期 CLI 交互式向导**：使用者描述意图 → LLM 起草 → 使用者用自然语言/编辑器/命令修订 → 落盘成 `SKILL.md`。产物走 git review。

## 非目标

- ❌ Skill 包不能包含可执行脚本；正文只是给 LLM 的说明文字。
- ❌ 不做热更新、`unload_skill`、skill 数量上限、LRU 淘汰。
- ❌ 不做运行时权限护栏（`uses` 只作静态校验和文档，不拦截 tool_call）。
- ❌ 不做 Skill 版本管理（同名后来者覆盖前者 + WARN）。
- ❌ 不做从代码自动派生 skill（`@DerivedSkillPack` / group auto-derive 均不做）。
- ❌ 不做 Skill 之间嵌套调用（一个已激活 skill 的手册里不允许指导模型再 `load_skill` 触发嵌套 SOP——第一版限定"扁平"）。
- ❌ 不做 Web 后台（Layer 3-C），只在**结构上留门**（见「留门」小节）。
- ❌ 不覆盖 LLM 运行时自造 skill（Q2-D 已排除；`save_skill` 只由 CLI/未来后台调用，不注册为 agent tool）。

---

## 三层结构

```
┌─────────────────────────────────────────────────────┐
│  Layer 3: Skill Authoring（造 skill 的工具）        │
│    近期: CLI 向导 (nova skill new)                  │
│    远期: Web 后台 (复用同一 AuthoringCore)          │
│  产物: SKILL.md 文件                                │
└──────────────────┬──────────────────────────────────┘
                   │ 落到磁盘（或未来落到 DB）
                   ▼
┌─────────────────────────────────────────────────────┐
│  Layer 2: Skill Pack（可插拔 SOP）                  │
│    - 目录 + SKILL.md                                │
│    - 手册按需注入 system prompt                     │
│    - 指导 LLM 组合调用原子能力                      │
└──────────────────┬──────────────────────────────────┘
                   │ 手册里 tool_calls
                   ▼
┌─────────────────────────────────────────────────────┐
│  Layer 1: Atomic Skill（原子能力，已存在）          │
│    - @AgentSkillGroup + @AgentSkill                 │
│    - 强类型 tool，走 tool-calling                   │
└─────────────────────────────────────────────────────┘
```

三层各司其职、边界清晰。本 spec 覆盖 Layer 2 + Layer 3-A（CLI）。

---

## Layer 2：Skill 包

### 2.1 目录结构

```
skills/refund-flow/
├── SKILL.md
└── references/           # 可选，手册引用的补充资料，加载时按需内联
    └── policy.md
```

### 2.2 `SKILL.md` frontmatter 与正文

```yaml
---
name: refund-flow                                       # 必填
description: 处理订单退款流程                            # 必填 - 进索引
when-to-use: 用户提到"退款/退货/退单"，且带订单号        # 必填 - 进索引
uses: [queryOrder, checkRefundable, refund]              # 可选 - 静态校验
examples:                                                # 可选 - 手册加载后进入正文，默认不进索引
  - "帮我退单 A123，昨天买的手机想退了"
---

# 退款流程

1. 用 `queryOrder(orderId)` 拉订单 ...
```

**字段用途**：
- `name` — Skill 包唯一标识（同名后来者覆盖前者 + WARN）。
- `description` — 一句话作用，进索引。
- `when-to-use` — 触发线索，进索引。**这是模型能否想起来用这个 skill 的关键**。
- `uses` — 该手册期望调用的原子能力清单。**加载期静态校验**：`SkillRegistry` 里必须都存在；缺失 → 启动/加载失败，报明确错误。未声明则跳过校验。
- `examples` — 自然语言触发例，帮助模型对齐意图；仅在手册加载后拼进正文，**默认不进索引**。

### 2.3 索引常驻 + 手册按需

**索引（每轮 system prompt 尾部追加）**：

```
Available Skills — call load_skill(name) to fetch the full manual before acting:
- refund-flow — 处理订单退款流程
  when: 用户提到"退款/退货/退单"，且带订单号
- ticket-triage — 客服工单分类与自动分派
  when: 用户描述的是一个问题/投诉/建议，需要归类或分派
```

每条 3 行（`name` / `description` / `when-to-use`），来自 `SkillPackRegistry.all()`。

**手册加载（系统级工具）**：

新增 `load_skill(name: string)` 工具，作为一个特殊 `SkillDescriptor` 注入 tool 广告（跟原子能力放同一张广告表，但由 `LoadSkillTool` 直接实现，不走反射）。调用流程：

1. 查 `SkillPackRegistry.find(name)`；未找到 → 返回错误 tool_response（`"skill 'foo' not found"`）。
2. 若该 skill 已在当前 session 的 `activeSkills` 里 → 返回 `"already active"`，不重复注入。
3. 拿到 `SkillPack`：把 `SKILL.md` 正文（含 `references/` 内联展开）包在
   ```
   <active-skill name="refund-flow">
   ...手册正文...
   </active-skill>
   ```
   里，追加到本 session 的 system prompt 组装函数会读取的位置。
4. `Session.activeSkills.add(name)`；持久化随 `SessionStore.save` 走。
5. 返回 tool_response `"skill 'refund-flow' activated; follow its instructions in subsequent turns"`。

**每轮 prompt 组装**（改动 `SpringAiLlmClient` 或其上游）：`system prompt = base + <索引段> + <每个 activeSkill 的手册>`。已激活 skill 按加入顺序拼入；多个 skill 手册可叠加。

**明确不做**：`unload_skill`、激活数量上限、LRU 淘汰、超时。观察到真实痛点再补。

### 2.4 加载来源

配置：

```yaml
nova:
  agent:
    skills:
      paths:
        - classpath:META-INF/skills/          # 默认
        - file:/etc/nova/skills/              # 可选，业务方投放
```

- **有序列表**，同名后覆盖前，日志 WARN 一行（`"skill pack 'refund-flow' from file:/etc/nova/skills/ overrides classpath:META-INF/skills/"`）。
- 目录名做 `name` fallback；`frontmatter.name` 优先。
- **启动期一次性扫描**，进程内不变。
- `SkillRegistry`（原子能力那层）加 `register/unregister` 默认方法（抛 `UnsupportedOperationException`），**为将来热更新留门**——第一版不实现。

### 2.5 校验

只做**加载期静态校验**，不做运行时权限拦截：

- Frontmatter 缺 `name` / `description` / `when-to-use` → `SkillManifestException`，启动失败。
- `uses` 中的能力在原子 `SkillRegistry` 里找不到 → `SkillManifestException`，启动失败，明确报是哪个 skill 声明了哪个不存在的原子能力。
- 未声明 `uses` → 跳过校验（`uses` 是建议但不强制）。
- 同名 skill 后覆盖前 → 不报错，只 WARN；覆盖后仍需再跑一次校验。

**运行时不做权限拦截**。模型激活了 `refund-flow` 之后调了不在 `uses` 里的原子能力（假设它可见），不会被拦截。这是**明确的设计选择**：`uses` 目前只作文档 + 加载校验；等真的有多租户/分权场景再叠软/硬护栏，`SkillDescriptor` 里字段已经有了，届时只需在 executor 派发前加一层，不动 schema。

### 2.6 Layer 2 组件划分

**新增（`nova-agent-core`）**：

| 类 | 职责 |
|---|---|
| `io.nova.agent.pack.SkillManifest` | frontmatter 的强类型表示（record） |
| `io.nova.agent.pack.SkillPack` | frontmatter + 正文 + `references/` 内容 |
| `io.nova.agent.pack.SkillPackLoader` | 扫描 paths → 解析 `SKILL.md` → 交给 validator → 产 `List<SkillPack>` |
| `io.nova.agent.pack.SkillPackValidator` | 校验 frontmatter 完整性 + `uses` 存在性 |
| `io.nova.agent.pack.SkillPackRegistry` | 接口，`all() / find(name)` |
| `io.nova.agent.pack.InMemorySkillPackRegistry` | 默认实现 |
| `io.nova.agent.pack.SkillManifestException` | 加载/校验失败 |

**新增（`nova-agent-spring-boot-starter`）**：

| 类 | 职责 |
|---|---|
| `SkillPackAutoConfiguration` | 注册上面几个 bean，读 `NovaAgentProperties.skills.paths` |
| `LoadSkillTool` | 系统级工具，`load_skill(name)` 的实现体 |
| `PromptAssemblyContributor`（暂定名）| 把「索引段 + 已激活 skill 手册」拼进 system prompt |

**改动**：

| 位置 | 内容 |
|---|---|
| `NovaAgentProperties` | 加 `skills.paths: List<String>` |
| `Session` | 加 `activeSkills: List<String>`（有序，去重） |
| `SessionStore` | 持久化 `activeSkills`（若现有实现基于 JSON，加字段即可；文件格式演进需兼容旧数据） |
| `SpringAiAgentExecutor` / prompt 组装处 | 每轮组 prompt 时调用 `PromptAssemblyContributor`，注入索引段 + 手册 |
| `SkillRegistry` | 加 `register(SkillDescriptor)` / `unregister(String)` 默认方法（`throw new UnsupportedOperationException`） |

**Parsing**：`SKILL.md` frontmatter 用现有的 YAML 库解析（Jackson 已经有 `jackson-dataformat-yaml`，验证一下 starter 是否已引入；若无就加）。frontmatter 与正文按 `---\n...\n---\n` 分割。

---

## Layer 3-A：CLI 交互式向导

### 3.1 使用体验

```
$ nova skill new
> 你想造一个什么 skill？简单描述一下场景。
< 用户想退款的时候，走一遍资格判断再退

[LLM 起草 skill 骨架，展示预览]

┌─ 起草的 SKILL.md ───────────────────────────────────┐
│ name: refund-flow                                    │
│ description: 处理订单退款流程                        │
│ when-to-use: 用户提到"退款/退货/退单"...            │
│ uses: [queryOrder, checkRefundable, refund]         │
│                                                      │
│ # 退款流程                                           │
│ 1. 先用 queryOrder 拉订单 ...                       │
└──────────────────────────────────────────────────────┘

> 看起来 OK 吗？可选：
  - accept                     保存
  - edit                       打开 $EDITOR 手改
  - <任意自然语言>             让 LLM 按你的话修订
  - discard                    放弃
< 加一步：如果订单金额超过 1000，先请示人工

[LLM 修订，重新展示]

< accept
✓ 已保存到 src/main/resources/META-INF/skills/refund-flow/SKILL.md
$ git add . && git commit -m "add refund-flow skill"
```

**关键交互原则**：
- 每轮修订后**重新展示完整 SKILL.md**（不是 diff），避免使用者在小屏幕上拼上下文。
- 修订走 LLM 时把「当前 draft」+「用户反馈」一起送上下文，让 LLM 输出**完整新版**（不是 patch），CLI 侧做替换。避免部分 patch 应用歧义。
- `edit` 模式：把 draft 写到临时文件，调 `$EDITOR`（默认 `vi`），退出后读回 → 重新校验 → 再展示。
- **保存前必过校验**：`SkillPackValidator.validate(draft)`；失败列出问题、回到修订态，不落盘。

### 3.2 工程结构

**新增 Maven module**：`nova-agent-skill-authoring`

依赖：
- `nova-agent-core`（读原子 `SkillRegistry`、`SkillPackValidator`）
- `nova-agent-spring-boot-starter`（复用现成的 `LlmClient`；启动一个 minimal Spring context 提供 `LlmClient` bean，或者提供一个非 Spring 的构造方式——见「留门」中的抽象要求）
- `info.picocli:picocli`（**仅**在 `SkillAuthoringCli` 一个类里出现）

**核心 API**（`AuthoringCore`，UI 无关）：

```java
public interface AuthoringCore {
    /** 起草一份骨架 */
    Draft draft(String userIntent, DraftOptions opts);

    /** 基于自然语言反馈修订 */
    Draft revise(Draft current, String userFeedback);

    /** 校验（frontmatter 完整性 + uses 是否都在原子 registry 中） */
    ValidationReport validate(Draft draft);

    /** 落盘（默认写文件系统；storage 可替换为其他实现） */
    Path save(Draft draft, SkillPackStorage storage, SaveOptions opts);
}

public record Draft(SkillManifest frontmatter, String body) {}

public interface SkillPackStorage {
    Path write(String name, String skillMdContent) throws IOException;
    boolean exists(String name);
}
```

`DefaultFileSystemStorage` 是默认实现，落到 `<projectRoot>/src/main/resources/META-INF/skills/<name>/SKILL.md`（可用 `--dir` 覆盖）。

**LLM prompt 设计**：起草时的 system prompt 里带上：
- 当前所有原子能力清单（从 `SkillRegistry.all()` 取，`name + description`）
- SKILL.md 格式规范（frontmatter 字段说明 + 示例）
- 硬约束："`uses` 中只能出现上面清单里的原子能力名；不确定就不写"

修订时把 draft 完整送回，只加一句：`"用户反馈：<feedback>；请输出完整修订后的 SKILL.md"`。

**校验器复用**：`SkillPackValidator` 就是 Layer 2 的那个校验器。CLI 保存前调它、运行时加载也调它——**保证 CLI 造出来的东西一定能被加载器接受**。

### 3.3 CLI 命令一览

| 命令 | 作用 |
|---|---|
| `nova skill new` | 交互式向导：描述 → 起草 → 修订 → 落盘 |
| `nova skill list` | 列出当前项目 `skills/`（含所有配置路径）下所有包 |
| `nova skill validate <path>` | 校验单个 `SKILL.md` |
| `nova skill lint` | 校验所有已发现的包 |

CLI 分发命令用 `picocli`。`new` 命令的交互循环是自建的（read-print-loop），不用第三方 REPL 库。

### 3.4 落盘位置

CLI 默认写到 `<cwd>/src/main/resources/META-INF/skills/<name>/SKILL.md`——跟 Layer 2 默认 classpath 加载路径 `classpath:META-INF/skills/` 对齐，开发者 `git add .` → 打包进 jar → 部署即生效。

`--dir <path>` 覆盖，允许写外部目录（配合 `nova.agent.skills.paths` 里的 `file:...` 来源）。

### 3.5 错误处理

- LLM 起草失败（无法解析成 SKILL.md 格式） → 重试一次，仍失败则展示原始输出，请使用者手动 edit 或 discard。
- 保存时同名已存在 → 提示"已存在，覆盖 (y/N)？"，默认 N。
- 校验失败 → 列出所有问题（例："uses 中的 `checkRefundable` 不在原子 registry 里"），回到修订态。
- 用户 `Ctrl-C` → 提示"draft 未保存，确认退出 (y/N)？"

---

## 留门（为未来 Layer 3-C 做准备）

**唯一两条约束**，第一版就必须遵守，避免以后 Web 后台重写：

1. **Authoring 逻辑必须 UI 无关**。`nova-agent-skill-authoring` module 的**依赖里不能出现 `picocli`**。`picocli` 只允许出现在 `SkillAuthoringCli` 一个类的 imports 里。Web 后台未来直接依赖 `nova-agent-skill-authoring`（不含 CLI），复用 `AuthoringCore` + `SkillPackValidator` + `SkillPackStorage`。
2. **`AuthoringCore.save` 通过 `SkillPackStorage` 接口落盘**，不直接 `Files.write`。第一版只有 `DefaultFileSystemStorage`；未来 Web 后台可以传一个 `DbBackedStorage`。

**不做**的抽象（避免过早工程化）：
- 不设计 Skill 版本管理接口（Git 已经在管版本）。
- 不设计 Skill 审核工作流接口（未来后台自己做）。
- 不做 `SkillPackStorage` 的 `list()` / `delete()` 方法——CLI 用 `Files.walk` 直接扫，未来后台自己实现。

---

## 端到端场景

**造 skill**（开发者）：

```
$ nova skill new
> 描述场景... < 退款流程 ...
> ... < accept
✓ src/main/resources/META-INF/skills/refund-flow/SKILL.md 已生成
$ mvn nova:skill-lint    # 或 nova skill lint
✓ 1 skill pack, all valid
$ git add . && git commit -m "add refund-flow skill"
```

**用 skill**（运行时用户对话）：

1. 用户："帮我退 A123"
2. 模型在 system prompt 索引里看到 `refund-flow when=退款+订单号`；判断相关。
3. 模型 `tool_call load_skill("refund-flow")`。
4. `LoadSkillTool` 查 `SkillPackRegistry` → 把 `SKILL.md` 正文注入 `Session.activeSkills`；返回 `tool_response`。
5. 下一轮组 prompt 时，system prompt 尾部拼入 `<active-skill name="refund-flow">…</active-skill>`。
6. 模型按手册 → `tool_call queryOrder({orderId:"A123"})` → `checkRefundable(...)` → `refund(...)`。
7. 回复用户，含 `refund` 返回值里的 `etaHours`。

---

## 实现依赖与顺序

Layer 2 与 Layer 3-A 之间**只有单向依赖**：Authoring 依赖 Layer 2 的 `SkillPackValidator` 和 `SkillManifest`；Layer 2 不依赖 Authoring。

推荐实现顺序：

1. Layer 2 全部（`SkillManifest` / `SkillPack` / `SkillPackLoader` / `SkillPackValidator` / `SkillPackRegistry`）。
2. Layer 2 集成（`SkillPackAutoConfiguration` / `LoadSkillTool` / prompt 组装 / `Session.activeSkills` / `NovaAgentProperties.skills.paths`）。
3. Layer 3-A（`nova-agent-skill-authoring` module，含 `AuthoringCore` 与 `SkillAuthoringCli`）。

每一步都可独立验证：Layer 2 单元测试 + starter 集成测试；Authoring 用 CLI 手工跑 + `AuthoringCore` 单元测试（mock `LlmClient`）。

---

## 与现有代码的对接点

| 现有位置 | 需要改什么 |
|---|---|
| `nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistry.java` | 加 `register/unregister` 默认方法（抛 `UnsupportedOperationException`） |
| `nova-agent-core/src/main/java/io/nova/agent/session/Session.java` | 加 `activeSkills: List<String>` + 相关方法 |
| `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentProperties.java` | 加 `skills.paths` |
| `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java` | 在 `runLoop` 前/中把索引段 + 已激活 skill 手册拼进 system prompt |
| `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/SpringAiLlmClient.java` | 保持 API 不变；system prompt 由上游组装 |
| `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfiguration.java` | 引入 `SkillPackAutoConfiguration` 或直接在此注册 |

## 开放问题（本 spec 不定，实现时决定）

1. **CLI 分发方式**：作为独立可执行 jar（`java -jar nova-skill-authoring.jar skill new`）还是 Maven 插件（`mvn nova:skill-new`）？前者更通用，后者与 Java 项目集成更顺。倾向前者，实现时再定。
2. **references/ 内联策略**：把 `references/` 下所有文件全部内联进手册，还是按 `SKILL.md` 里的显式链接按需拉？第一版先全部内联，简单；若手册变太长再改。
3. **`activeSkills` 序列化**：`SessionStore` 现有格式改动的兼容性需要 verify——若是 JSON，缺字段默认空 list 即可。

这三点不影响架构，实现时判断。
