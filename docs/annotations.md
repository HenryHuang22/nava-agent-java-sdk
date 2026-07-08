# Annotations reference

Nova Agent exposes seven annotations in `io.nova.agent.annotation`. They are placed on Spring beans
(`@Component`/`@Service`/...) and read at startup by the skill scanner.

| Annotation | Target | Purpose |
| --- | --- | --- |
| [`@AgentSkill`](#agentskill) | method | Marks a bean method as an LLM-callable tool. |
| [`@AgentSkillGroup`](#agentskillgroup) | type | Optional grouping/description for a bean of related skills. |
| [`@Param`](#param) | parameter | Documents a skill parameter; overrides name/required/example. |
| [`@AgentResult`](#agentresult) | method | Documents the skill's return value for the model. |
| [`@Example`](#example--examples) | method | One input/output few-shot example. Repeatable. |
| [`@Examples`](#example--examples) | method | Container for `@Example` (rarely written by hand). |
| [`ErrorPolicy`](#errorpolicy) | enum | `RETURN_TO_MODEL` (default) or `FAIL_FAST`. |

---

## `@AgentSkill`

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AgentSkill {
    String name() default "";          // default: the method name
    String description();              // REQUIRED — shown to the LLM
    String[] examples() default {};    // inline string examples (alternatives to @Example)
    ErrorPolicy onError() default ErrorPolicy.RETURN_TO_MODEL;
    String[] tags() default {};        // free-form labels, surfaced on SkillDescriptor
    long timeoutMs() default 0;        // 0 = use nova.agent.tool.timeout
}
```

`description` is the single most important field — it is what the LLM uses to decide whether to call
the skill. Be specific about inputs, effects, and failure modes.

`timeoutMs` overrides the global `nova.agent.tool.timeout` per skill. The timeout is enforced at the
caller via `Future.get(timeout, ...)`; a reflective call cannot be truly interrupted, so the
underlying thread may keep running to completion (see spec §6.3) — the *result* is discarded and a
timeout observation is fed back to the model.

```java
@AgentSkill(
    name = "refundOrder",
    description = "Refund an order by id. Fails if the order is already refunded.",
    onError = ErrorPolicy.FAIL_FAST,
    timeoutMs = 5_000,
    tags = {"billing", "mutation"}
)
public String refund(@Param(description = "order id") String orderId) { ... }
```

## `@AgentSkillGroup`

```java
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface AgentSkillGroup {
    String value() default "";         // group name (default: bean's simple class name)
    String description() default "";
    boolean enabled() default true;    // set false to skip the whole bean at scan time
}
```

Placing `@AgentSkillGroup` on the bean class is optional. Use it to attach a human-readable
description and to disable an entire bean via `enabled = false` (useful for feature flags).

```java
@Service
@AgentSkillGroup(value = "orders", description = "Customer order query and refund operations")
public class OrderSkills { ... }
```

## `@Param`

```java
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Param {
    String name() default "";          // default: real parameter name (requires -parameters)
    String description() default "";
    boolean required() default true;   // surfaced in the JSON Schema "required" array
    String example() default "";
}
```

`@Param` is optional when real parameter names are available (compile with `-parameters`). Use it to
give the LLM richer descriptions, mark a parameter optional, or pin a name when you cannot enable
`-parameters`.

```java
@AgentSkill(description = "Search orders")
public List<String> search(
    @Param(description = "free-text query", example = "red shoes") String query,
    @Param(description = "max results", required = false) Integer limit
) { ... }
```

A parameter declared `Optional<T>` is automatically treated as not-required regardless of `@Param`.

## `@AgentResult`

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AgentResult {
    String description() default "";   // hint for the LLM about the return shape
}
```

Attaches a human description of the return value. It is not currently injected into the tool's JSON
Schema (which is derived purely from the Java type), but is retained on `SkillDescriptor` for future
use and for your own tooling.

```java
@AgentSkill(description = "List all known order ids")
@AgentResult(description = "A JSON array of order id strings, e.g. [\"ORD-1\",\"ORD-2\"]")
public List<String> listOrders() { ... }
```

## `@Example` / `@Examples`

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(Examples.class)
public @interface Example {
    String input();       // a representative user turn
    String output();      // the expected assistant answer or skill result
    String note() default "";
}

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Examples {
    Example[] value();
}
```

`@Example` is `@Repeatable`, so you can stack several on one skill. They are collected into
`SkillDescriptor.examples()` as `ExamplePair(input, output, note)` records for few-shot prompting or
evaluation harnesses. (`@AgentSkill.examples()` is a lighter-weight alternative when you only need
short string pairs.)

```java
@AgentSkill(description = "Refund an order by id")
@Example(input = "Refund ORD-2", output = "refunded:ORD-2",
         note = "Idempotent side effect; second call fails with FAIL_FAST")
@Example(input = "Refund ORD-99", output = "not-found",
         note = "Unknown order id")
public String refund(@Param(description = "order id") String orderId) { ... }
```

## `ErrorPolicy`

```java
public enum ErrorPolicy {
    RETURN_TO_MODEL,  // default — feed the exception back to the LLM as an observation
    FAIL_FAST         // abort the whole turn immediately, emit Failed("FAIL_FAST:<skill>", cause)
}
```

The two policies trade off robustness for control:

- **`RETURN_TO_MODEL`** — when the skill throws, the executor builds a `ToolObservation` describing
  the error (`invalidArgs`, `skillException`, `denied`, `timeout`) and adds it to the session as a
  tool result. The LLM sees the error and can retry with corrected arguments or apologise. Good for
  flaky skills and bad user input.
- **`FAIL_FAST`** — the executor stops the loop as soon as the skill throws and emits a `Failed`
  event with reason `FAIL_FAST:<skillName>`. Good for irreversible skills where retrying would
  double-charge, or for skills whose failure should be surfaced to the user immediately.

## Supported types

`io.nova.agent.schema.JsonSchemaGenerator` walks each skill's parameter and return types and emits a
JSON Schema that is sent to the model as the tool definition. The following Java types are supported;
anything else throws `UnsupportedTypeException` at startup with a clear message.

| Java type | JSON Schema |
| --- | --- |
| `String`, `char`, `Character` | `{"type":"string"}` |
| `int` `long` `short` `byte` (and boxed `Integer` `Long` `Short` `Byte`, `BigInteger`) | `{"type":"integer"}` |
| `float` `double` (and boxed `Float` `Double`, `BigDecimal`) | `{"type":"number"}` |
| `boolean` / `Boolean` | `{"type":"boolean"}` |
| `LocalDate` | `{"type":"string","format":"date"}` |
| `Instant`, `LocalDateTime`, `OffsetDateTime`, `ZonedDateTime` | `{"type":"string","format":"date-time"}` |
| Any `enum` | `{"type":"string","enum":[...]}` (constants' `toString()`) |
| `T[]` | `{"type":"array","items":<T>}` |
| `List<T>`, `Set<T>` | `{"type":"array","items":<T>}` |
| `Map<String, V>` (any `K`, only `V` is described) | `{"type":"object","additionalProperties":<V>}` |
| `Optional<T>` | unwrapped to `<T>` and omitted from `required` |
| `record` / POJO with fields | `{"type":"object","properties":{...},"required":[...]}` |
| Parameterized record/POJO `<T>` | same, with type variables resolved to actual type arguments |
| `void` / `Void` | `{"type":"object","description":"void; returns {\"ok\":true}"}` |

**Not supported** (will fail fast at startup):

- `java.lang.Object` — too vague for the model.
- Raw `Map`, raw `List`, raw `Set` without generic parameters.
- Arbitrary JDK types under `java.*` that aren't in the table above (e.g. `InputStream`, `Thread`).
  Use a concrete record/POJO instead.

### JSON Schema examples

**`record`**

```java
public record Address(String street, String city, String zip) {}

@AgentSkill(description = "Look up an address")
public Address findAddress(@Param(description = "customer id") String customerId) { ... }
```

Generates:

```json
{
  "type": "object",
  "description": "Address",
  "properties": {
    "street": { "type": "string" },
    "city":   { "type": "string" },
    "zip":    { "type": "string" }
  },
  "required": ["street", "city", "zip"]
}
```

**`enum`**

```java
public enum Priority { LOW, NORMAL, HIGH }
```

Generates:

```json
{ "type": "string", "enum": ["LOW", "NORMAL", "HIGH"] }
```

**`Optional<T>`**

```java
@AgentSkill(description = "Find a customer by email")
public Optional<Customer> find(@Param(description = "email") String email) { ... }
```

`Customer` becomes the schema and is omitted from any enclosing `required` array.

**`Map<String, V>`**

```java
@AgentSkill(description = "Read metadata for a key")
public Map<String, String> metadata(@Param(description = "key") String key) { ... }
```

Generates:

```json
{ "type": "object", "additionalProperties": { "type": "string" } }
```

**`List<T>` and `T[]`**

```java
public List<Order> recentOrders(...) { ... }   // {"type":"array","items":{"type":"object",...}}
public Order[] recentOrders(...) { ... }        // identical schema
```

## Compile flag reminder

Parameter names are read reflectively. Either:

- set `<parameters>true</parameters>` on `maven-compiler-plugin` (the parent POM does this), **or**
- annotate every parameter with `@Param(name = "...")`.

Without one of these, the scanner cannot tell `orderId` from `arg0` and the app will fail to start.

## Next

- [Extending Nova: SPIs](extending.md)
- [Security: implementing SkillGuard](security.md)
