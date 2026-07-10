# Changelog

本项目遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 与 [Semantic Versioning](https://semver.org/lang/zh-CN/)。

## [Unreleased]

### Changed — Platform upgrade to Spring Boot 4.1 / Java 21

Spring AI 2.0 requires Spring Boot 4.0/4.1 + Spring Framework 7 + Java 21 (it is not
compatible with Spring Boot 3.x). The project's code already used Spring AI 2.0 APIs, so the
platform was realigned to match:

- **Spring Boot 3.2.5 → 4.1.0**, **Java 17 → 21**.
- Removed `spring-boot-starter-aop` (dropped in Boot 4); Caffeine and context-propagation now
  resolve via the Boot 4.1 BOM instead of pinned older versions.
- **Jackson 2 / 3 coexistence.** Boot 4 auto-configures Jackson 3 (`tools.jackson`); Nova's
  schema/invocation code uses Jackson 2 (`com.fasterxml`). `ObjectMapper` is resolved via
  `ObjectProvider.getIfUnique(...)` — uses the app's unique Jackson 2 mapper if present, else
  falls back to `new ObjectMapper()`.
- **Skill-registration timing fix.** `novaSkillRegistry` is now a `LazySkillRegistry`
  (re-reads the `SkillBeanPostProcessor` on each call) instead of an eager snapshot — the
  registry bean is created during singleton pre-instantiation, before all `@AgentSkill` beans
  are post-processed. Skill-pack `uses` validation moved to a `SmartInitializingSingleton`
  that runs after all singletons are instantiated, so it sees the complete registry. Both
  preserve fail-fast-at-boot. (This was a latent bug masked by stubbed `LlmClient` tests.)
- **Skill-authoring CLI embedded.** The CLI no longer bootstraps its own Spring context; it
  runs as a `CommandLineRunner` (`nova-skill` arg) inside the host app, reusing its model
  config and registered skills. `SkillAuthoringAutoConfiguration` is `@AutoConfigureAfter`
  `NovaAgentAutoConfiguration` so its `@ConditionalOnBean(LlmClient.class)` evaluates in order.

### Added — Skill-as-package layer

在现有 `@AgentSkill`（原子能力）之上引入一个可插拔的 **Skill Pack** 层：一个目录 + `SKILL.md`（YAML frontmatter + Markdown 正文）就是一份 LLM 可按需加载的操作手册。手册指导模型如何**组合调用现有原子能力**——手册本身不执行任何代码。

**运行时（Layer 2）**

- **可插拔加载来源**：新增 `nova.agent.skills.paths` 配置项，默认 `["classpath:META-INF/skills/"]`。有序列表，后来的路径按同名覆盖并 WARN。启动期一次性扫描；无热更新。
- **索引常驻 + 手册按需**：每轮 system prompt 会自动拼入一段"Available Skills"索引（每 pack 两行：`- <name> — <description>` / `  when: <when-to-use>`）。模型判断相关时通过新的系统级工具 `load_skill(name)` 激活对应 pack。
- **激活语义**：`Session` 新增 `activeSkills`（`LinkedHashSet`，插入序、去重）。一旦激活，`SKILL.md` 正文 + `references/` 内容以 `<active-skill name="…">…</active-skill>` 包裹注入本 session 的 system prompt，直到 session 结束。多 pack 可叠加。
- **静态校验**：`SkillPackValidator` 在加载时检查 `name` / `description` / `when-to-use` 非空、`uses` 中每个能力在 `SkillRegistry` 中真实存在。任一失败，**启动失败**并明确报错。
- **真正的 classpath 自动发现**：`ClasspathSkillMdDiscoverer` SPI + starter 侧 `PatternResolverDiscoverer`（基于 Spring `PathMatchingResourcePatternResolver`），支持从 jar 中扫描 `META-INF/skills/**/SKILL.md` 及其 `references/`，无需人为维护 index 文件。核心模块（`nova-agent-core`）保持 Spring-free，回落到 `IndexFileDiscoverer`。
- **跨平台**：`SkillPack.source` 类型为 `URI`，`jar:file:/…!/…` 形式的 classpath 资源在 Windows 上不会再触发 `InvalidPathException`。
- **执行器改动**：`SpringAiAgentExecutor` 主构造函数新增 `SkillPromptAssembler` + `LoadSkillTool` 两个参数，`load_skill` 工具调用短路直达（不走反射 invoker，也不走 `SkillGuard`）。旧构造函数保留但标注 `@Deprecated`，回落到空 pack registry。

**新模块 `nova-agent-skill-authoring`（Layer 3-A）**

- **UI 无关的 `AuthoringCore`**：`draft(intent)` / `revise(draft, feedback)` / `validate(draft)` / `save(draft, storage)`。使用与运行时相同的 `LlmClient` SPI，配置从 `application.yml` 中自动继承。
- **`SkillPackStorage` 抽象**：默认 `DefaultFileSystemStorage` 落盘到 `<root>/<name>/SKILL.md`；接口为将来 Web 后台/DB 存储留门。
- **`SkillAuthoringCli`**：picocli 命令行工具，四个子命令 `new` / `list` / `validate` / `lint`。`new` 是交互式向导：LLM 起草 → 用户 `accept` / `edit` / 自然语言反馈修订 / `discard`。保存前必过校验。`--dir` 默认 `src/main/resources/META-INF/skills`，与 classpath 默认路径对齐。
- **picocli 严格隔离**：整个 authoring 模块只有 `SkillAuthoringCli.java` 一个类引用 picocli。未来 Web 后台可直接依赖本模块复用 `AuthoringCore`。

**其他**

- `SkillRegistry` 接口新增 `default register(…)` / `default unregister(…)`，默认抛 `UnsupportedOperationException`。为将来热更新预留 seam；本版不实现。
- 新增用户指南 `docs/skill-packs.md`，含目录结构、frontmatter 规范、加载模型、CLI 用法、验证规则、明确的非目标清单。
- 新增设计文档 `docs/superpowers/specs/2026-07-09-skill-as-package-design.md`。

### Changed

- `Session` 新增 `activeSkills` 字段。外部 `SessionStore` 实现（如自定义 JSON / DB 持久化）如需保留 skill 激活状态跨调用，需要在自己的序列化 schema 里加上该字段；否则每次 load 视为空 list（不影响功能，仅影响多轮激活的连贯性）。
- `SpringAiAgentExecutor` 增加了一个 13 参数的主构造函数。旧 10/11/12 参数构造函数保留但标注 `@Deprecated`——直接用它们会导致 `load_skill` 工具存在但索引恒空、任何 pack 名都"not found"。请改用自动配置提供的 `AgentExecutor` bean，或迁移到主构造函数。

### Non-goals（本版明确不做）

- ❌ Skill 包**不能**包含可执行脚本；正文只是给 LLM 的说明文字。
- ❌ 无热更新、无 `unload_skill`、无激活上限、无 LRU 淘汰。
- ❌ 无运行时 `uses` 权限拦截（`uses` 仅作加载期静态校验和文档）。
- ❌ 无 Skill 包版本管理（同名后覆盖前 + WARN）。
- ❌ 不从 `@AgentSkill` 代码自动派生 skill。
- ❌ Skill 之间不嵌套（一个已激活 skill 的手册不允许再触发另一 skill 的加载）。
- ❌ 无 LLM 运行时自造 skill（`save_skill` 不注册为 agent tool，仅 CLI/未来后台可写）。
- ❌ Web 后台本版不实现；结构上留门。

### 测试证据

Reactor 全绿：**121 个测试通过**（60 core + 49 starter + 12 authoring）。
新增 `PatternResolverDiscovererTest` 验证 jar 内自动发现，新增 `SkillPackLoaderTest#classpathLoadStoresJarNestedUrlAsUriWithoutThrowing` 验证 Windows-hostile URI 通过 `URI` 存储。

### 相关 issue / 文档

- 设计文档：`docs/superpowers/specs/2026-07-09-skill-as-package-design.md`
- 实施计划：`docs/superpowers/plans/2026-07-09-skill-as-package.md`
- 用户指南：`docs/skill-packs.md`
- 端到端示例：`examples/refund-demo/`（含现成的 `refund-flow` skill pack + README 步骤）
