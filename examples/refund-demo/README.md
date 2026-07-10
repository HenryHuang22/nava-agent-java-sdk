# Refund Demo — with Skill Pack

演示 Nova Agent SDK 的两层能力叠加：

- **Layer 1（原子能力）** `RefundSkills.java` 里的三个 `@AgentSkill` 方法 —— `query_order` / `list_orders` / `refund`（未显式命名的 skill 按 `snake_case(methodName)` 注册）。
- **Layer 2（Skill Pack）** `src/main/resources/META-INF/skills/refund-flow/` 目录 —— 一份用 `SKILL.md` 描述的退款处理 SOP，指导 LLM 按顺序调用上述原子能力。

## 起来

```bash
mvn -pl examples/refund-demo -am spring-boot:run
```

启动日志里会看到：

```
Nova Agent registered 3 skill(s): [refund, query_order, list_orders]
skill pack 'refund-flow' loaded from file:/…/META-INF/skills/refund-flow/SKILL.md
```

启动日志里会看到：

```
Nova Agent registered 3 skill(s): [query_order, list_orders, refund]
skill pack 'refund-flow' loaded from file:/…/META-INF/skills/refund-flow/SKILL.md
```

## 走一遍完整流程

启动后向 `http://localhost:8080/chat?prompt=<message>` 发请求：

1. 先随便打个招呼看看是原始行为：
   ```
   GET /chat?prompt=你好
   ```
   模型此时只看到 skill pack 的**索引**（`refund-flow — 客服退款处理流程 … when: 用户表达"退款/退货/退单"意图…`），不会主动激活。

2. 带订单号问退款：
   ```
   GET /chat?prompt=我想退掉ORD-1
   ```
   模型判断相关，会先 tool_call `load_skill("refund-flow")` —— Nova 把 `SKILL.md` 正文 + `references/status-codes.md` + `references/tone.md` 注入 system prompt，然后模型按 SOP：`queryOrder("ORD-1")` → 状态是 `shipped` → `refund("ORD-1")` → 用 tone.md 里的话术回复。

3. 试试触发 SOP 的边界：
   ```
   GET /chat?prompt=退了ORD-3吧
   ```
   `ORD-3` 已在种子数据里被标为 `refunded`。模型会调 `queryOrder` 拿到 `refunded`，按 SOP 第 3 步不再调用 `refund`，直接回复 "该订单已退款，无需重复操作"。

## Skill Pack 目录结构

```
examples/refund-demo/src/main/resources/META-INF/skills/refund-flow/
├── SKILL.md
└── references/
    ├── status-codes.md   # 手册加载时随正文一起注入
    └── tone.md
```

`SKILL.md` frontmatter：

```yaml
---
name: refund-flow
description: 客服退款处理流程 —— 查询订单、判断状态、执行退款
when-to-use: 用户表达"退款/退货/退单"意图，并给出订单号（形如 ORD-N）时启用
uses: [query_order, list_orders, refund]
---
```

启动时 `SkillPackValidator` 会校验 `uses` 里每个能力都在 `SkillRegistry` 中真实存在 —— 如果你在 `RefundSkills.java` 里删掉 `refund` 方法，启动会失败并明确指出：
```
Skill pack 'refund-flow' declares uses: [refund], not registered
```

## 试试用 CLI 造一个新 pack

CLI 是**嵌入式的** —— 它跑在你的 Spring Boot app 里，复用 app 的 `application.yml`（模型、api-key）和已注册的 `@AgentSkill`。refund-demo 已经依赖了 `nova-agent-skill-authoring`，直接：

```bash
mvn -pl examples/refund-demo -am install -q       # 首次需要，把各 module 装进本地仓库
mvn -pl examples/refund-demo spring-boot:run \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none nova-skill new"
```

`--spring.main.web-application-type=none` 让 app 不启动 Web 容器，只跑 CLI。`nova-skill` 这个 token 把启动路由到 authoring CLI；它后面的 `new` 是子命令。其它子命令：`list`、`validate <SKILL.md 路径>`、`lint`。

进入交互式向导后：描述场景 → LLM 起草 SKILL.md → `accept` → 生成到 `src/main/resources/META-INF/skills/<name>/SKILL.md`。可以反复用自然语言让 LLM 修订，或 `discard` 放弃。

> **注意多词意图**：`spring-boot:run` 的 `-Dspring-boot.run.arguments` 按空格拆分参数，所以 `new a greeting flow` 会被拆成三个参数报错。要么用单词意图（`new refund`），要么不传意图让向导从 stdin 读取。

## 相关文档

- 用户指南：`docs/skill-packs.md`
- 设计文档：`docs/superpowers/specs/2026-07-09-skill-as-package-design.md`
