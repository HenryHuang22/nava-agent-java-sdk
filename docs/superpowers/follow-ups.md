# Nova Agent SDK — Follow-up Issues

Source: final whole-branch review (2026-07-08), performed against Spring AI 2.0.0 GA.
All Criticals are concentrated in the Spring AI integration layer (`SpringAiLlmClient` +
executor history reconstruction) and are **invisible to the current test suite** because
every test injects a mock `LlmClient`. They will only surface when a real OpenAI key is
configured. MVP gate (compiles + demo builds + 45/45 mocked tests pass) is met; these
gate real-LLM correctness, not the build.

---

## Critical (blocks real-LLM runtime)

### C1. `SpringAiLlmClient` does not actually disable Spring AI's tool auto-execution
**File:** `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/SpringAiLlmClient.java:40-60, 86-100`

The code's comment claims that by *not* adding a `ToolCallingAdvisor`, `ChatClient` returns
raw tool_calls without invoking the no-op callbacks. This is false for Spring AI 2.0.0:
`DefaultChatClientBuilder` unconditionally auto-registers a `ToolCallingAdvisor`, and it
short-circuits only if `ChatClientAttributes.TOOL_CALLING_ADVISOR_AUTO_REGISTER == FALSE`
or a `ToolCallingAdvisor` is already present. The code sets neither.

**Real-LLM consequence:** when the model returns `tool_calls`, the advisor executes the
no-op `FunctionToolCallback`s (returning `" dispatched-by-nova-executor "`), feeds that
string back to the model as the tool result, and re-enters the model *before*
`spec.call().chatResponse()` returns. The Nova executor *then also* dispatches the same
calls via `SkillInvoker`. Net: double execution + the model sees the no-op string instead
of the real observation → garbage or MAX_TURNS spin.

**Fix options (pick one):**
1. Opt out properly: set `ChatClientAttributes.TOOL_CALLING_ADVISOR_AUTO_REGISTER` → `Boolean.FALSE`
   in advisor params.
2. Don't register tools with Spring AI at all — build the tool JSON Schema and inject it
   into the system prompt (tool-catalog pattern); executor stays sole dispatcher.
3. (Cleanest for 2.0) Stop fighting the framework: drop the no-op callbacks + executor's
   own dispatch loop; let the auto-registered `ToolCallingAdvisor` drive execution using
   real `ToolCallback`s backed by `SkillInvoker`, translating results into `AgentEvent`s.

### C2. Multi-turn history never sends tool observations back to the model
**Files:** `SpringAiLlmClient.java:62-69` (`toSpring`), `SpringAiAgentExecutor.java`
(`session.add(new Message(Role.ASSISTANT, resp.content(), observations))`)

After a tool turn, observations are stored inside an ASSISTANT-role `Message.toolResults`.
On the next turn `toSpring(Message)` handles `case ASSISTANT -> new AssistantMessage(m.content())`
— dropping `toolResults` and emitting an AssistantMessage whose content is usually empty
(models return only tool_calls, no natural language, on a tool turn). The `buildToolResponseMessage`
path is only reached for `case TOOL`, which the executor never produces.

**Real-LLM consequence:** on turn 2+ the model receives
`[user, assistant "" (empty, no tool_calls, no tool results), user]` — incoherent; OpenAI
often 400s on empty assistant content; spec §6.2 observation schema is never transmitted.

**Fix:** reconstruct the proper message sequence — emit the assistant turn as
`AssistantMessage` carrying the original `tool_calls`, then a `ToolResponseMessage` per
observation. Requires `Message` to preserve the assistant's `tool_calls`, the executor to
append tool-result messages with `role=TOOL`, and `toSpring` to map `toolResults` →
`ToolResponseMessage` regardless of carrying role.

### C3. `FunctionToolCallback.inputType(String.class)` mismatches an object input schema
**File:** `SpringAiLlmClient.java:93-97`

Callbacks are built with `.inputType(String.class)` but `.inputSchema(t.inputSchemaJson())`
where the schema is a JSON **object**. When the advisor deserializes model arguments it
targets `String`, so Jackson stringifies or throws. Compounds C1 but independently wrong.

**Fix:** use `.inputType(Map.class)` / `Map<String,Object>` via `ParameterizedTypeReference`,
or disappears once C1 is resolved by removing the no-op callbacks.

### C-test gap. No test exercises `SpringAiLlmClient` against even a stubbed `ChatClient`
The entire `SpringAiLlmClient` is compiled but never run. `EndToEndIntegrationTest` mocks
`ChatClient.Builder` only to satisfy bean wiring — `SpringAiLlmClient.call()` is never
invoked. **A single stubbed-`ChatModel` test of `SpringAiLlmClient` would have caught C1/C2/C3.**
This is the highest-leverage addition before any real-LLM work.

---

## Important (production hygiene; fix after Criticals)

### I1. Parallel-timing test is flaky under load
**File:** `SpringAiAgentExecutorParallelTest.java:95` (`assertTrue(elapsed < 500, ...)`)
Cap is wall-clock-based; failed at 1050ms on one cold `mvn clean test`, passed on re-run.
**Fix:** assert overlap structurally (CountDownLatch / max-concurrency counter) instead of
wall-clock; or raise cap to ≥2× serial floor and tag `@Tag("slow")`.

### I2. Per-turn `ExecutorService` created and not `awaitTermination`'d — leaked threads
**File:** `SpringAiAgentExecutor.java` (`pool = Executors.newFixedThreadPool(...)` block)
A new pool is created every turn; on FAIL_FAST/timeout `f.cancel(true)` is called but never
`awaitTermination`. Non-daemon worker threads blocked in non-interruptible skills keep the
JVM alive / leak over time. Config key `nova.agent.executor.thread-pool-size` exists but is
unwired.
**Fix:** one shared daemon-thread pool on the executor bean (sized from
`executor.thread-pool-size`), `invokeAll(coll, timeout, unit)` for bounded waits,
`shutdownNow()`+`awaitTermination` on bean destroy.

### I3. `Session.messages()` mutates as a side effect (trim-on-read); dual session ownership
**Files:** `Session.java` (`messages()` calls `trim()`), `DefaultAgentService.java:49`
(`doFinally(... sessions.save(session))`), executor (per-turn `sessions.save`).
(a) Every read of `messages()` trims — debug/metrics calls mutate state.
(b) Service captures `session` before `executor.execute` and re-saves in `doFinally`;
executor also loads+saves per turn. Works with `InMemorySessionStore` (same live reference)
but a defensive-copy store (JDBC/Redis — both documented in `extending.md`) would clobber turns.
**Fix:** `messages()` returns unmodifiable view, trim only on `add()`; pick ONE session owner
(executor per spec §4.3 "每轮结束 flush 一次") and remove the other's save.

### I4. Cancellation never emits `AgentEvent.Cancelled`; sink can leak
**File:** `SpringAiAgentExecutor.execute()` — no `doOnCancel`; `runLoop` runs synchronously
in `Flux.defer` so a downstream cancel during a blocking `llm.call` can't interrupt it.
Spec §4.3 mandates emit `Cancelled` + save partial session on disconnect.
**Fix:** cooperative cancel check (`sink.isCancelled()`) between turns/tool calls; for
`chat()` blocking path consider `boundedElastic` + `Flux.create` with cancel propagation.

### I5. `chat()` blocks with no global timeout — a hung LLM hangs the caller forever
**File:** `DefaultAgentService.java:49` (`block()` no-arg). Retry only retries thrown
exceptions, not hangs.
**Fix:** `block(Duration)` driven by a global config, or wrap `llm.call` in a timeout.

---

## Minor (polish; batch before a real release)

- **M1.** `toolCallbacks(...)` deprecated in Spring AI 2.0.0-M8+ (issue #6206) → use `.tools(...)`. `SpringAiLlmClient:53`.
- **M2.** Placeholder classes `NovaAgentCore.java` / `NovaAgentSpringStarter.java` + their `moduleName()` tests are scaffolding — delete before release.
- **M3.** `SkillBeanPostProcessor` runs during singleton pre-instantiation; a skill bean defined *after* a bean injecting `SkillRegistry` could be missed. Add `@DependsOn` or a doc note.
- **M4.** `SkillRegistrar.snake()` lowercases the whole string → `getHTTPStatus` → `get_h_t_t_p_status`. Smarter regex or doc note.
- **M5.** `JsonSchemaGenerator.objectMapper()` field is package-private + unused; `ToolObservation` creates its own `ObjectMapper`. Consolidate or drop.
- **M6.** Spec §5.1 lists 7 metrics, 5 ship. Either land the missing two (`nova.agent.session.size` gauge over `InMemorySessionStore.estimatedSize()`; `nova.agent.llm.call` timer around `LlmClient.call`) or align README to "5 of 7".
- **M7.** `nova.agent.chat` has no `skill.group` tag (spec §5.1 says "when available"); acceptable, just document.
- **M8.** `RetryableLlmClient(delegate, maxAttempts)` 2-arg ctor hardcodes 500ms backoff — matches spec §6.1 today but easy to drift; consider property-driving it.

---

## Verification gap (recommended before real-LLM work)

1. Add a stubbed-`ChatModel` unit test for `SpringAiLlmClient` (covers C1/C2/C3).
2. Add a `-Psmoke` Maven profile gated by `OPENAI_API_KEY` with one
   `@EnabledIfEnvironmentVariable` end-to-end chat test against a real provider.
3. Run the full suite 5–10× on CI (or `-Drepeat=...`) to surface I1 deterministically.
