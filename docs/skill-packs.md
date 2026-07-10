# Skill Packs

A **Skill Pack** is a directory containing a `SKILL.md` manual that the LLM loads on demand to guide
a multi-step procedure. It sits one layer above `@AgentSkill`: an atomic skill is a single
Java method the model can call; a pack is a written SOP that tells the model **how to compose
several atomic skills to accomplish a business task**. The manual is text — it does not execute
code. Once loaded, the manual is pinned into the system prompt for the rest of the session.

Use packs to encode procedures ("refund flow", "ticket triage") that would otherwise bloat
`@AgentSkill.description` or force the model to re-derive the same recipe every turn.

## Anatomy of a pack

```
skills/refund-flow/
├── SKILL.md
└── references/          # optional — files here are inlined into the manual at load time
    └── policy.md
```

`SKILL.md` is YAML frontmatter followed by Markdown body:

```yaml
---
name: refund-flow                                       # required
description: 处理订单退款流程                            # required — shown in the index
when-to-use: 用户提到"退款/退货/退单"，且带订单号        # required — shown in the index
uses: [queryOrder, checkRefundable, refund]              # optional — static-checked at load
examples:                                                # optional — advisory examples for pack authors (not injected at runtime)
  - "帮我退单 A123，昨天买的手机想退了"
---

# 退款流程

1. 用 `queryOrder(orderId)` 拉订单
2. 用 `checkRefundable(order)` 判断资格；不合格时向用户解释原因并结束
3. 金额 > 1000 时先请示人工审核
4. 调 `refund(orderId)`，把 `etaHours` 回给用户
```

Field summary:

| Field | Purpose |
| --- | --- |
| `name` | Unique id. If two packs share a name, the later load wins and a WARN is logged. |
| `description` | One-liner, shown in the index every turn. |
| `when-to-use` | Trigger cues — **the field that determines whether the model remembers to load this pack**. |
| `uses` | Atomic skills the manual expects to call. Load-time static check only; not enforced at runtime. |
| `examples` | Advisory examples for pack authors; not currently injected into the LLM's context. Consumers may put representative user phrases here for future use. |

## How it gets loaded

Packs are discovered at startup from an ordered list of paths:

```yaml
nova:
  agent:
    skills:
      paths:
        - classpath:META-INF/skills/          # default
        - file:/etc/nova/skills/              # optional — ops-controlled overlay
```

Rules:

- The default is `classpath:META-INF/skills/` — anything you ship under
  `src/main/resources/META-INF/skills/<name>/SKILL.md` in your app jar is picked up automatically.
- Same `name` in a later path overrides the earlier one and logs a WARN
  (`skill pack 'refund-flow' from file:/etc/nova/skills/ overrides earlier pack from classpath:META-INF/skills/`).
- Scanning happens **once at startup**. There is no hot-reload; restart to pick up changes.
- The directory name is a `name` fallback when the frontmatter `name` is missing (frontmatter wins).

## How the LLM uses it

Every turn, the assembled system prompt has two extra segments:

1. **Index** — two lines per pack — the first combines `name` and `description` (`- <name> — <description>`), the second is `  when: <when-to-use>` — prefixed by
   `Available Skills — call load_skill(name) to fetch the full manual before acting:`.
2. **Active manuals** — for each pack the model has already activated in this session, the full
   manual body wrapped in `<active-skill name="…">…</active-skill>`.

Activation goes through a system-level tool that Nova Agent registers automatically:

```
load_skill(name: string)
```

Flow:

1. Model sees the index, decides `refund-flow` is relevant, calls `load_skill("refund-flow")`.
2. The tool looks up the pack, adds the name to `Session.activeSkills`, returns
   `"skill 'refund-flow' activated; follow its instructions in subsequent turns"`.
3. From the next turn onwards the manual is pinned in the system prompt; the model follows it
   and calls the atomic skills it names.
4. `activeSkills` is persisted with the session, so long-lived sessions keep their loaded packs.

Loading a pack that is already active is a no-op and returns `"already active"`.

## Validation rules

Validation runs at load time. Any failure aborts startup with a `SkillManifestException`:

- Missing `name`, `description`, or `when-to-use` → fail.
- Any name in `uses` that is not present in the atomic `SkillRegistry` → fail, with a message
  identifying which pack referenced which missing skill.
- Omitting `uses` entirely skips the reference check (`uses` is advisory, not required).
- Duplicate `name` → not an error, just a WARN + override; the winning pack is re-validated.

The same validator runs inside the CLI wizard before it writes anything, so anything the CLI
saves is guaranteed to load cleanly.

## Creating a pack

The authoring CLI is **embedded** — it runs inside your Spring Boot application so it reuses
your `application.yml` model config (endpoint, api key) and your already-registered
`@AgentSkill` beans (which means `uses` validation runs against your real skills). Add
`nova-agent-skill-authoring` as a dependency of your app, then:

```bash
mvn -pl your-app spring-boot:run \
  -Dspring-boot.run.arguments="--spring.main.web-application-type=none nova-skill new"
```

The `nova-skill` token routes app startup into the CLI; everything after it is the
subcommand. `--spring.main.web-application-type=none` avoids starting a web server just to
run a CLI command. The wizard prompts you for a scenario (or take it as the last arg:
`nova-skill new "a greeting flow"`), has the LLM draft a `SKILL.md`, and loops on
natural-language revisions until you `accept`. Full command set:

| Command | Purpose |
| --- | --- |
| `new [intent]` | Interactive wizard: describe → draft → revise → save. |
| `list` | List packs from the runtime `SkillPackRegistry` (classpath + configured paths). |
| `validate <path>` | Validate a single `SKILL.md` against the registered atomic skills. |
| `lint` | Validate every pack known to the runtime registry. |

`list` and `lint` accept `--dir <path>` to scan a specific filesystem directory instead of
the runtime registry. `new` accepts `--dir <path>` to choose where the pack is written
(default `src/main/resources/META-INF/skills`).

> **Note:** the CLI is registered automatically via `SkillAuthoringAutoConfiguration` and is a
> no-op unless the app is launched with the `nova-skill` arg, so adding the dependency never
> disturbs normal application startup.

Files land in `src/main/resources/META-INF/skills/<name>/SKILL.md` by default. Override with
`--dir <path>` to write to an out-of-tree location that a `file:` entry in `nova.agent.skills.paths`
will pick up.

## Limits

The first version intentionally omits:

- **No executable scripts in packs.** The manual is only guidance text.
- **No hot-reload.** Scanning is startup-only. Restart to see changes.
- **No `unload_skill`, no cap on active packs, no LRU eviction.**
- **No runtime enforcement of `uses`.** It is a load-time static check plus documentation. The
  model can still call an atomic skill the pack did not declare, if the skill is otherwise visible.
- **No version management.** Same-name later path overrides earlier + WARN; use git for history.
- **No code-based auto-derivation** of packs from annotations.
- **No pack-to-pack nesting.** A loaded manual may not instruct the model to `load_skill` another
  pack — first version is intentionally flat.

When any of these becomes a real pain point, revisit the design; do not work around it in a pack.
