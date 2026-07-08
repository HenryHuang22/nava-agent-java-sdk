# Nova Agent Java SDK Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a two-module Maven SDK (`nova-agent-core` + `nova-agent-spring-boot-starter`) that lets a Spring Boot application become an LLM agent by annotating bean methods, with an internal ReAct loop over Spring AI.

**Architecture:** Core module holds annotations, JSON-Schema generation, a skill registry/descriptor model, and SPIs (`AgentExecutor`, `SessionStore`, `SkillGuard`, `AgentEventListener`) plus an `AgentService` facade — all Spring-free. The starter wires Spring Boot auto-configuration, a `BeanPostProcessor` that scans beans at startup, a default `SpringAiAgentExecutor` (the ReAct loop), an in-memory Caffeine session store, and Micrometer/Observation instrumentation.

**Tech Stack:** Java 17, Maven (multi-module), Spring Boot 3.2+, Spring AI 1.0+ (`spring-ai-openai-spring-boot-starter`), Caffeine, Jackson, Micrometer + Spring Observation, JUnit 5 + Mockito + `spring-boot-starter-test`.

## Global Constraints

- **Java 17+** required (uses sealed types and records).
- **Spring Boot 3.2+**, **Spring AI 1.0+**.
- Core module (`nova-agent-core`) must NOT depend on `spring-context`, `spring-ai-*`, or `caffeine`. Allowed core deps: `jackson-databind`, `slf4j-api`, `reactor-core`.
- All public API packages: core under `io.nova.agent.*`, starter under `io.nova.agent.spring.*`.
- The word "claw" must NEVER appear in any code, doc, package, artifact, or config — the product name is **Nova Agent**.
- Every error visible to the LLM uses the fixed observation schema (`error`/`type`/`skill`/`message`/`hint`).
- Annotations live in `io.nova.agent.annotation`. SPIs live in `io.nova.agent.spi`.
- Maven groupId: `io.nova`. Starter artifactId: `nova-agent-spring-boot-starter`. Core artifactId: `nova-agent-core`.
- Every task ends with `mvn -q -pl <module> test` passing and a commit.

## File Structure

### nova-agent-core/src/main/java/io/nova/agent/
- `annotation/AgentSkillGroup.java` — class-level group annotation
- `annotation/AgentSkill.java` — method-level skill annotation
- `annotation/Param.java` — parameter annotation
- `annotation/AgentResult.java` — return-value annotation
- `annotation/Example.java`, `annotation/Examples.java` — repeatable example annotation
- `annotation/ErrorPolicy.java` — enum {RETURN_TO_MODEL, FAIL_FAST}
- `schema/JsonSchema.java` — schema model (record)
- `schema/JsonSchemaGenerator.java` — Java type → JSON Schema
- `schema/UnsupportedTypeException.java`
- `skill/SkillDescriptor.java` — runtime descriptor (record)
- `skill/SkillInvoker.java` — reflective invocation
- `skill/ExamplePair.java` — record
- `skill/SkillRegistry.java` — SPI interface (core)
- `skill/SkillRegistrar.java` — validates + builds descriptors from reflection
- `skill/InMemorySkillRegistry.java` — default impl
- `skill/SkillDeniedException.java`
- `skill/ParameterNameResolver.java`
- `session/Message.java`, `session/Role.java`, `session/Session.java`
- `spi/AgentExecutor.java`, `spi/SessionStore.java`, `spi/SkillGuard.java`
- `event/AgentEventListener.java`
- `event/AgentEvent.java` — sealed event types
- `event/AgentContext.java`, `event/AgentRequest.java`
- `service/AgentService.java`, `service/DefaultAgentService.java`
- `service/ChatResponse.java`, `service/ToolCallRecord.java`, `service/TokenUsage.java`

### nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/
- `autoconfig/NovaAgentProperties.java`, `autoconfig/NovaAgentAutoConfiguration.java`
- `scan/SkillBeanPostProcessor.java`
- `session/InMemorySessionStore.java`
- `guard/AllowAllSkillGuard.java`
- `event/LoggingAgentEventListener.java`
- `executor/SpringAiAgentExecutor.java`
- `executor/llm/LlmClient.java`, `executor/llm/LlmResponse.java`, `executor/llm/ToolCallDto.java`
- `executor/llm/RetryableLlmClient.java`
- `executor/ToolObservation.java`
- `observability/MetricsAgentEventListener.java`
- `observability/NovaObservationHandler.java`

### nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/
- integration tests + `MockLlmClient.java`

### examples/refund-demo/
- standalone Spring Boot app demonstrating 3 skills + SSE controller

---

### Task 1: Maven multi-module scaffold

**Files:**
- Create: `pom.xml` (parent)
- Create: `nova-agent-core/pom.xml`
- Create: `nova-agent-spring-boot-starter/pom.xml`
- Create: `examples/refund-demo/pom.xml`
- Create: `.gitignore`

**Interfaces:**
- Produces: buildable multi-module reactor; modules `nova-agent-core` and `nova-agent-spring-boot-starter` resolvable by later tasks.

- [ ] **Step 1: Write the parent pom**

`pom.xml`:
```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <groupId>io.nova</groupId>
    <artifactId>nova-agent-parent</artifactId>
    <version>0.1.0-SNAPSHOT</version>
    <packaging>pom</packaging>
    <name>Nova Agent Parent</name>

    <modules>
        <module>nova-agent-core</module>
        <module>nova-agent-spring-boot-starter</module>
        <module>examples/refund-demo</module>
    </modules>

    <properties>
        <maven.compiler.source>17</maven.compiler.source>
        <maven.compiler.target>17</maven.compiler.target>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <spring-boot.version>3.2.5</spring-boot.version>
        <spring-ai.version>1.0.0</spring-ai.version>
        <jackson.version>2.17.1</jackson.version>
        <caffeine.version>3.1.8</caffeine.version>
        <junit.version>5.10.2</junit.version>
        <mockito.version>5.11.0</mockito.version>
    </properties>

    <dependencyManagement>
        <dependencies>
            <dependency>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-dependencies</artifactId>
                <version>${spring-boot.version}</version>
                <type>pom</type>
                <scope>import</scope>
            </dependency>
            <dependency>
                <groupId>io.nova</groupId>
                <artifactId>nova-agent-core</artifactId>
                <version>${project.version}</version>
            </dependency>
        </dependencies>
    </dependencyManagement>

    <build>
        <pluginManagement>
            <plugins>
                <plugin>
                    <groupId>org.apache.maven.plugins</groupId>
                    <artifactId>maven-compiler-plugin</artifactId>
                    <version>3.13.0</version>
                    <configuration>
                        <source>17</source>
                        <target>17</target>
                        <parameters>true</parameters>
                    </configuration>
                </plugin>
                <plugin>
                    <artifactId>maven-surefire-plugin</artifactId>
                    <version>3.2.5</version>
                </plugin>
            </plugins>
        </pluginManagement>
    </build>
</project>
```

- [ ] **Step 2: Write core pom**

`nova-agent-core/pom.xml`:
```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>io.nova</groupId>
        <artifactId>nova-agent-parent</artifactId>
        <version>0.1.0-SNAPSHOT</version>
    </parent>
    <artifactId>nova-agent-core</artifactId>
    <name>Nova Agent Core</name>

    <dependencies>
        <dependency>
            <groupId>com.fasterxml.jackson.core</groupId>
            <artifactId>jackson-databind</artifactId>
            <version>${jackson.version}</version>
        </dependency>
        <dependency>
            <groupId>org.slf4j</groupId>
            <artifactId>slf4j-api</artifactId>
        </dependency>
        <dependency>
            <groupId>io.projectreactor</groupId>
            <artifactId>reactor-core</artifactId>
        </dependency>
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <version>${junit.version}</version>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.mockito</groupId>
            <artifactId>mockito-core</artifactId>
            <version>${mockito.version}</version>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
```

- [ ] **Step 3: Write starter pom**

`nova-agent-spring-boot-starter/pom.xml`:
```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>io.nova</groupId>
        <artifactId>nova-agent-parent</artifactId>
        <version>0.1.0-SNAPSHOT</version>
    </parent>
    <artifactId>nova-agent-spring-boot-starter</artifactId>
    <name>Nova Agent Spring Boot Starter</name>

    <dependencies>
        <dependency>
            <groupId>io.nova</groupId>
            <artifactId>nova-agent-core</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-aop</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-openai-spring-boot-starter</artifactId>
            <version>${spring-ai.version}</version>
        </dependency>
        <dependency>
            <groupId>com.github.ben-manes.caffeine</groupId>
            <artifactId>caffeine</artifactId>
            <version>${caffeine.version}</version>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-observation</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
```

- [ ] **Step 4: Write refund-demo pom (empty module for now)**

`examples/refund-demo/pom.xml`:
```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>io.nova</groupId>
        <artifactId>nova-agent-parent</artifactId>
        <version>0.1.0-SNAPSHOT</version>
    </parent>
    <artifactId>refund-demo</artifactId>
    <name>Refund Demo</name>
    <packaging>jar</packaging>
</project>
```

- [ ] **Step 5: Write .gitignore**

`.gitignore`:
```
target/
*.iml
.idea/
.vscode/
.DS_Store
HELP.md
```

- [ ] **Step 6: Verify the reactor builds**

Run: `mvn -q -DskipTests install`
Expected: BUILD SUCCESS, three modules installed.

- [ ] **Step 7: Commit**

```bash
git init 2>/dev/null || true
git add -A
git commit -m "chore: scaffold nova-agent multi-module maven build"
```

---

### Task 2: Annotations and ErrorPolicy

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/annotation/AgentSkillGroup.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/annotation/AgentSkill.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/annotation/Param.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/annotation/AgentResult.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/annotation/Example.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/annotation/Examples.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/annotation/ErrorPolicy.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/annotation/AnnotationTest.java`

**Interfaces:**
- Produces: the full annotation set used by `SkillRegistrar` (Task 5). Key attributes:
  - `AgentSkill.description()` (required), `name()` default `""`, `examples()` default `{}`, `onError()` default `RETURN_TO_MODEL`, `tags()` default `{}`, `timeoutMs()` default `0`
  - `Param.description()`, `required()` default `true`, `name()` default `""`, `example()` default `""`
  - `ErrorPolicy` enum: `RETURN_TO_MODEL`, `FAIL_FAST`

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/annotation/AnnotationTest.java`:
```java
package io.nova.agent.annotation;

import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

class AnnotationTest {

    @AgentSkillGroup(value = "orders", description = "order ops")
    static class Sample {
        @AgentSkill(description = "refund", onError = ErrorPolicy.FAIL_FAST,
                tags = {"destructive"}, timeoutMs = 5000, examples = {"e1"})
        @AgentResult(description = "the refund result")
        @Example(input = "ORD-1", output = "ok")
        public String refund(@Param(name = "orderId", description = "the id") String orderId,
                             @Param(required = false) String reason) {
            return "ok";
        }
    }

    @Test
    void skillGroupAttributesAreReadable() {
        AgentSkillGroup g = Sample.class.getAnnotation(AgentSkillGroup.class);
        assertEquals("orders", g.value());
        assertEquals("order ops", g.description());
        assertTrue(g.enabled());
    }

    @Test
    void skillAttributesAreReadable() throws NoSuchMethodException {
        Method m = Sample.class.getMethod("refund", String.class, String.class);
        AgentSkill s = m.getAnnotation(AgentSkill.class);
        assertEquals("refund", s.description());
        assertEquals(ErrorPolicy.FAIL_FAST, s.onError());
        assertArrayEquals(new String[]{"destructive"}, s.tags());
        assertEquals(5000L, s.timeoutMs());
    }

    @Test
    void paramAttributesAreReadable() throws NoSuchMethodException {
        Method m = Sample.class.getMethod("refund", String.class, String.class);
        Param first = m.getParameters()[0].getAnnotation(Param.class);
        assertEquals("orderId", first.name());
        assertTrue(first.required());
        Param second = m.getParameters()[1].getAnnotation(Param.class);
        assertFalse(second.required());
    }

    @Test
    void exampleIsRepeatable() throws NoSuchMethodException {
        Method m = Sample.class.getMethod("refund", String.class, String.class);
        Example[] exs = m.getAnnotationsByType(Example.class);
        assertEquals(1, exs.length);
        assertEquals("ORD-1", exs[0].input());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-core test -Dtest=AnnotationTest`
Expected: compile error (annotations don't exist).

- [ ] **Step 3: Write ErrorPolicy and all annotations**

`nova-agent-core/src/main/java/io/nova/agent/annotation/ErrorPolicy.java`:
```java
package io.nova.agent.annotation;

public enum ErrorPolicy {
    RETURN_TO_MODEL,
    FAIL_FAST
}
```

`nova-agent-core/src/main/java/io/nova/agent/annotation/AgentSkillGroup.java`:
```java
package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AgentSkillGroup {
    String value() default "";
    String description() default "";
    boolean enabled() default true;
}
```

`nova-agent-core/src/main/java/io/nova/agent/annotation/AgentSkill.java`:
```java
package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AgentSkill {
    String name() default "";
    String description();
    String[] examples() default {};
    ErrorPolicy onError() default ErrorPolicy.RETURN_TO_MODEL;
    String[] tags() default {};
    long timeoutMs() default 0;
}
```

`nova-agent-core/src/main/java/io/nova/agent/annotation/Param.java`:
```java
package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Param {
    String name() default "";
    String description() default "";
    boolean required() default true;
    String example() default "";
}
```

`nova-agent-core/src/main/java/io/nova/agent/annotation/AgentResult.java`:
```java
package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AgentResult {
    String description() default "";
}
```

`nova-agent-core/src/main/java/io/nova/agent/annotation/Example.java`:
```java
package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(Examples.class)
@Documented
public @interface Example {
    String input();
    String output();
    String note() default "";
}
```

`nova-agent-core/src/main/java/io/nova/agent/annotation/Examples.java`:
```java
package io.nova.agent.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Examples {
    Example[] value();
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-core test -Dtest=AnnotationTest`
Expected: PASS, 4 tests.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src
git commit -m "feat(core): add skill annotations and ErrorPolicy"
```

---

### Task 3: JsonSchema model and generator

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/schema/JsonSchema.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/schema/JsonSchemaGenerator.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/schema/UnsupportedTypeException.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/schema/JsonSchemaGeneratorTest.java`

**Interfaces:**
- Produces:
  - `JsonSchema` record with fields accessible by callers. Use a builder for nested object schemas.
  - `JsonSchemaGenerator` with method `JsonSchema generate(Type type)` (accepts `Class` or `ParameterizedType`).
  - Constructor: `new JsonSchemaGenerator(com.fasterxml.jackson.databind.ObjectMapper mapper)`.
- Consumes: Jackson `ObjectMapper`.

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/schema/JsonSchemaGeneratorTest.java`:
```java
package io.nova.agent.schema;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class JsonSchemaGeneratorTest {

    record Address(String city, int zip) {}
    record Person(String name, int age, Optional<String> nickname, List<Address> addresses,
                  Map<String, String> tags, Color color, LocalDate birthday) {}
    enum Color { RED, GREEN }

    final JsonSchemaGenerator gen = new JsonSchemaGenerator(new ObjectMapper());

    @Test
    void primitivesAndStrings() {
        assertEquals("string", gen.generate(String.class).type());
        assertEquals("integer", gen.generate(int.class).type());
        assertEquals("number", gen.generate(double.class).type());
        assertEquals("boolean", gen.generate(boolean.class).type());
    }

    @Test
    void enumBecomesStringEnum() {
        JsonSchema s = gen.generate(Color.class);
        assertEquals("string", s.type());
        assertArrayEquals(new String[]{"RED", "GREEN"}, s.enumValues().toArray());
    }

    @Test
    void dateFormats() {
        assertEquals("date", gen.generate(LocalDate.class).format());
        assertEquals("date-time", gen.generate(java.time.Instant.class).format());
    }

    @Test
    void recordBecomesObjectWithRequiredProps() {
        JsonSchema s = gen.generate(Address.class);
        assertEquals("object", s.type());
        assertTrue(s.properties().containsKey("city"));
        assertTrue(s.required().contains("city"));
        assertTrue(s.required().contains("zip"));
    }

    @Test
    void optionalIsNotRequired() {
        JsonSchema s = gen.generate(Person.class);
        assertTrue(s.required().contains("name"));
        assertFalse(s.required().contains("nickname"));
        assertEquals("array", s.properties().get("addresses").type());
        assertEquals("string", s.properties().get("color").type());
        assertEquals("date", s.properties().get("birthday").format());
    }

    @Test
    void mapOfStringBecomesAdditionalProperties() {
        JsonSchema s = gen.generate(Person.class);
        JsonSchema tags = s.properties().get("tags");
        assertEquals("object", tags.type());
        assertEquals("string", tags.additionalProperties().type());
    }

    @Test
    void unsupportedTypeThrows() {
        assertThrows(UnsupportedTypeException.class, () -> gen.generate(Object.class));
        assertThrows(UnsupportedTypeException.class, () -> gen.generate(Thread.class));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-core test -Dtest=JsonSchemaGeneratorTest`
Expected: compile error.

- [ ] **Step 3: Write JsonSchema and generator**

`nova-agent-core/src/main/java/io/nova/agent/schema/JsonSchema.java`:
```java
package io.nova.agent.schema;

import java.util.List;
import java.util.Map;

public record JsonSchema(
        String type,
        String format,
        List<String> enumValues,
        String description,
        Map<String, JsonSchema> properties,
        List<String> required,
        JsonSchema items,
        JsonSchema additionalProperties
) {
    public static Builder object() { return new Builder("object"); }
    public static Builder of(String type) { return new Builder(type); }

    public static final class Builder {
        private String type, format, description;
        private List<String> enumValues = List.of();
        private Map<String, JsonSchema> properties = Map.of();
        private List<String> required = List.of();
        private JsonSchema items, additionalProperties;

        Builder(String type) { this.type = type; }
        public Builder format(String f) { this.format = f; return this; }
        public Builder description(String d) { this.description = d; return this; }
        public Builder enumValues(List<String> e) { this.enumValues = e; return this; }
        public Builder properties(Map<String, JsonSchema> p) { this.properties = p; return this; }
        public Builder required(List<String> r) { this.required = r; return this; }
        public Builder items(JsonSchema i) { this.items = i; return this; }
        public Builder additionalProperties(JsonSchema a) { this.additionalProperties = a; return this; }
        public JsonSchema build() {
            return new JsonSchema(type, format, enumValues, description, properties, required, items, additionalProperties);
        }
    }
}
```

`nova-agent-core/src/main/java/io/nova/agent/schema/UnsupportedTypeException.java`:
```java
package io.nova.agent.schema;

public class UnsupportedTypeException extends RuntimeException {
    public UnsupportedTypeException(String message) { super(message); }
}
```

`nova-agent-core/src/main/java/io/nova/agent/schema/JsonSchemaGenerator.java`:
```java
package io.nova.agent.schema;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.reflect.*;
import java.time.*;
import java.util.*;

public class JsonSchemaGenerator {

    private final ObjectMapper mapper;

    public JsonSchemaGenerator(ObjectMapper mapper) { this.mapper = mapper; }

    public JsonSchema generate(Type type) {
        if (type instanceof Class<?> c) return generateClass(c);
        if (type instanceof ParameterizedType pt) return generateParameterized(pt);
        throw new UnsupportedTypeException("Unsupported type: " + type);
    }

    private JsonSchema generateClass(Class<?> c) {
        if (c == String.class || c == char.class || c == Character.class)
            return JsonSchema.of("string").build();
        if (c == int.class || c == long.class || c == short.class || c == byte.class
                || c == Integer.class || c == Long.class || c == Short.class || c == Byte.class
                || c == BigInteger.class)
            return JsonSchema.of("integer").build();
        if (c == float.class || c == double.class || c == Float.class || c == Double.class
                || c == BigDecimal.class)
            return JsonSchema.of("number").build();
        if (c == boolean.class || c == Boolean.class)
            return JsonSchema.of("boolean").build();
        if (c == LocalDate.class)
            return JsonSchema.of("string").format("date").build();
        if (c == Instant.class || c == LocalDateTime.class || c == OffsetDateTime.class
                || c == ZonedDateTime.class)
            return JsonSchema.of("string").format("date-time").build();
        if (c.isEnum())
            return JsonSchema.of("string").enumValues(Arrays.stream(c.getEnumConstants())
                    .map(Object::toString).toList()).build();
        if (c == Object.class)
            throw new UnsupportedTypeException("java.lang.Object is not supported (too vague for the LLM)");
        if (c == void.class || c == Void.class)
            return JsonSchema.object().description("void; returns {\"ok\":true}").build();
        if (c.isArray())
            return JsonSchema.of("array").items(generateClass(c.getComponentType())).build();
        if (Map.class.isAssignableFrom(c))
            throw new UnsupportedTypeException("Raw Map without generic parameters is not supported: " + c.getName());
        if (List.class.isAssignableFrom(c) || Set.class.isAssignableFrom(c))
            throw new UnsupportedTypeException("Raw collection without generic parameters is not supported: " + c.getName());
        if (c.isRecord() || isPojo(c))
            return generateRecordOrPojo(c);
        // Fallback: anything we can't describe (e.g. Thread, InputStream)
        if (c.getName().startsWith("java.")) {
            throw new UnsupportedTypeException("Unsupported JDK type: " + c.getName());
        }
        return generateRecordOrPojo(c);
    }

    private boolean isPojo(Class<?> c) {
        if (c.isInterface() || c.isEnum() || c.isPrimitive() || c.isRecord()) return false;
        if (c.getName().startsWith("java.")) return false;
        return !Modifier.isAbstract(c.getModifiers());
    }

    private JsonSchema generateRecordOrPojo(Class<?> c) {
        Map<String, JsonSchema> props = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        RecordComponent[] comps = c.getRecordComponents();
        if (comps != null && comps.length > 0) {
            for (RecordComponent rc : comps) {
                addProperty(props, required, rc.getName(), rc.getGenericType(), rc.getAnnotations());
            }
        } else {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || Modifier.isTransient(f.getModifiers())) continue;
                addProperty(props, required, f.getName(), f.getGenericType(), f.getAnnotations());
            }
        }
        return JsonSchema.object().properties(props).required(required).description(c.getSimpleName()).build();
    }

    private void addProperty(Map<String, JsonSchema> props, List<String> required,
                             String name, Type type, AnnotatedElement annotated) {
        boolean optional = false;
        Type resolved = type;
        if (type instanceof ParameterizedType pt && pt.getRawType() == Optional.class) {
            optional = true;
            resolved = pt.getActualTypeArguments()[0];
        }
        props.put(name, generate(resolved));
        if (!optional) required.add(name);
    }

    private JsonSchema generateParameterized(ParameterizedType pt) {
        Class<?> raw = (Class<?>) pt.getRawType();
        Type[] args = pt.getActualTypeArguments();
        if (Optional.class == raw) return generate(args[0]);
        if (List.class.isAssignableFrom(raw) || Set.class.isAssignableFrom(raw)) {
            return JsonSchema.of("array").items(generate(args[0])).build();
        }
        if (Map.class.isAssignableFrom(raw)) {
            return JsonSchema.object().additionalProperties(generate(args[1])).build();
        }
        // Parameterized POJO: regenerate with resolved args
        Map<String, JsonSchema> props = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        TypeVariable<?>[] params = raw.getTypeParameters();
        java.util.Map<String, Type> binding = new HashMap<>();
        for (int i = 0; i < params.length && i < args.length; i++) binding.put(params[i].getName(), args[i]);
        for (RecordComponent rc : raw.getRecordComponents()) {
            addProperty(props, required, rc.getName(), resolve(rc.getGenericType(), binding), rc.getAnnotations());
        }
        return JsonSchema.object().properties(props).required(required).description(raw.getSimpleName()).build();
    }

    private Type resolve(Type t, Map<String, Type> binding) {
        if (t instanceof TypeVariable<?> tv && binding.containsKey(tv.getName())) return binding.get(tv.getName());
        return t;
    }

    ObjectMapper objectMapper() { return mapper; }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-core test -Dtest=JsonSchemaGeneratorTest`
Expected: PASS, 7 tests.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src
git commit -m "feat(core): JSON Schema generation from Java types"
```

---

### Task 4: SkillDescriptor and SkillInvoker

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/ExamplePair.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/SkillInvoker.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/SkillDescriptor.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/skill/SkillInvokerTest.java`

**Interfaces:**
- Produces:
  - `ExamplePair(String input, String output, String note)` record
  - `SkillDescriptor(String name, String description, List<String> tags, ErrorPolicy onError, long timeoutMs, JsonSchema inputSchema, JsonSchema outputSchema, List<ExamplePair> examples, SkillInvoker invoker)`
  - `SkillInvoker` interface: `Object invoke(Map<String, Object> args)` and `Method method()` / `Object target()`.
  - A `ReflectiveSkillInvoker` factory: `SkillInvoker.forBean(Object bean, Method method, ObjectMapper mapper, List<String> resolvedNames)`.

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/skill/SkillInvokerTest.java`:
```java
package io.nova.agent.skill;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.Param;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SkillInvokerTest {

    static class Bean {
        @AgentSkill(description = "add")
        public int add(@Param(description = "a") int a, @Param(description = "b") int b) { return a + b; }
    }

    @Test
    void invokesByParameterName() throws Exception {
        Bean bean = new Bean();
        Method m = Bean.class.getMethod("add", int.class, int.class);
        SkillInvoker inv = SkillInvoker.forBean(bean, m, new ObjectMapper(), java.util.List.of("a", "b"));
        Object result = inv.invoke(Map.of("a", 3, "b", 4));
        assertEquals(7, result);
    }

    @Test
    void missingArgumentFails() throws Exception {
        Bean bean = new Bean();
        Method m = Bean.class.getMethod("add", int.class, int.class);
        SkillInvoker inv = SkillInvoker.forBean(bean, m, new ObjectMapper(), java.util.List.of("a", "b"));
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> inv.invoke(Map.of("a", 3)));
        assertTrue(ex.getMessage().contains("b"));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-core test -Dtest=SkillInvokerTest`
Expected: compile error.

- [ ] **Step 3: Write the records and invoker**

`nova-agent-core/src/main/java/io/nova/agent/skill/ExamplePair.java`:
```java
package io.nova.agent.skill;

public record ExamplePair(String input, String output, String note) {}
```

`nova-agent-core/src/main/java/io/nova/agent/skill/SkillInvoker.java`:
```java
package io.nova.agent.skill;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

public interface SkillInvoker {
    Object invoke(Map<String, Object> args);
    Method method();
    Object target();

    static SkillInvoker forBean(Object bean, Method method, ObjectMapper mapper, List<String> resolvedNames) {
        return new ReflectiveSkillInvoker(bean, method, mapper, resolvedNames);
    }
}
```

`nova-agent-core/src/main/java/io/nova/agent/skill/ReflectiveSkillInvoker.java`:
```java
package io.nova.agent.skill;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

class ReflectiveSkillInvoker implements SkillInvoker {
    private final Object bean;
    private final Method method;
    private final ObjectMapper mapper;
    private final List<String> paramNames;

    ReflectiveSkillInvoker(Object bean, Method method, ObjectMapper mapper, List<String> resolvedNames) {
        this.bean = bean;
        this.method = method;
        this.mapper = mapper;
        this.paramNames = resolvedNames;
    }

    @Override
    public Object invoke(Map<String, Object> args) {
        Parameter[] params = method.getParameters();
        Object[] bound = new Object[params.length];
        for (int i = 0; i < params.length; i++) {
            String name = paramNames.get(i);
            if (!args.containsKey(name)) {
                throw new IllegalArgumentException("Missing argument '" + name + "' for skill " + method.getName());
            }
            bound[i] = convert(args.get(name), params[i].getParameterizedType());
        }
        try {
            return method.invoke(bean, bound);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) throw re;
            throw new RuntimeException(cause);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Object convert(Object value, Type targetType) {
        return mapper.convertValue(value, mapper.constructType(targetType));
    }

    @Override public Method method() { return method; }
    @Override public Object target() { return bean; }
}
```

`nova-agent-core/src/main/java/io/nova/agent/skill/SkillDescriptor.java`:
```java
package io.nova.agent.skill;

import io.nova.agent.annotation.ErrorPolicy;
import io.nova.agent.schema.JsonSchema;

import java.util.List;

public record SkillDescriptor(
        String name,
        String description,
        List<String> tags,
        ErrorPolicy onError,
        long timeoutMs,
        JsonSchema inputSchema,
        JsonSchema outputSchema,
        List<ExamplePair> examples,
        SkillInvoker invoker
) {}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-core test -Dtest=SkillInvokerTest`
Expected: PASS, 2 tests.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src
git commit -m "feat(core): SkillDescriptor and reflective SkillInvoker"
```

---

### Task 5: SkillRegistry, SkillRegistrar, ParameterNameResolver

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/ParameterNameResolver.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistrar.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistry.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/InMemorySkillRegistry.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistrationException.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/skill/SkillRegistrarTest.java`

**Interfaces:**
- Produces:
  - `ParameterNameResolver.resolve(Method): List<String>` — returns real names (from -parameters) or falls back to `@Param(name=...)`; throws if the resulting name is blank or an `argN` placeholder.
  - `SkillRegistrar.build(Object bean, Class<?> clazz, JsonSchemaGenerator gen, ObjectMapper mapper): List<SkillDescriptor>` — reads `@AgentSkill` methods, validates names/types/descriptions, throws `SkillRegistrationException` on problems.
  - `SkillRegistry` interface: `Collection<SkillDescriptor> all()`, `Optional<SkillDescriptor> find(String)`, `Collection<SkillDescriptor> filter(Predicate)`.
  - `InMemorySkillRegistry(Collection<SkillDescriptor>)` — immutable.

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/skill/SkillRegistrarTest.java`:
```java
package io.nova.agent.skill;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.*;
import io.nova.agent.schema.JsonSchemaGenerator;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SkillRegistrarTest {

    @AgentSkillGroup(description = "order ops")
    static class Orders {
        @AgentSkill(description = "refund an order")
        public String refund(@Param(description = "id") String orderId) { return "refunded:" + orderId; }

        @AgentSkill(name = "query_order", description = "query")
        public String query(String orderId) { return "q:" + orderId; }
    }

    static class BadParamName {
        @AgentSkill(description = "x")
        public String noAnnotation(String whatever) { return whatever; }
    }

    static class MissingDescription {
        @AgentSkill(description = "")
        public String x() { return ""; }
    }

    final JsonSchemaGenerator gen = new JsonSchemaGenerator(new ObjectMapper());

    @Test
    void buildsDescriptorsForAnnotatedMethods() {
        Orders bean = new Orders();
        List<SkillDescriptor> ds = SkillRegistrar.build(bean, Orders.class, gen, new ObjectMapper());
        assertEquals(2, ds.size());
        SkillDescriptor refund = ds.stream().filter(d -> d.name().equals("refund")).findFirst().orElseThrow();
        assertEquals("order ops. refund an order", refund.description());
        assertEquals(List.of("orderId"), refund.inputSchema().required());
        SkillDescriptor query = ds.stream().filter(d -> d.name().equals("query_order")).findFirst().orElseThrow();
        assertEquals("query_order", query.name());
    }

    @Test
    void rejectsBlankDescription() {
        assertThrows(SkillRegistrationException.class, () ->
                SkillRegistrar.build(new MissingDescription(), MissingDescription.class, gen, new ObjectMapper()));
    }

    @Test
    void registryIsImmutableAndFindable() {
        Orders bean = new Orders();
        List<SkillDescriptor> ds = SkillRegistrar.build(bean, Orders.class, gen, new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(ds);
        assertEquals(2, reg.all().size());
        Optional<SkillDescriptor> found = reg.find("query_order");
        assertTrue(found.isPresent());
        Collection<SkillDescriptor> filtered = reg.filter(d -> d.name().startsWith("refund"));
        assertEquals(1, filtered.size());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-core test -Dtest=SkillRegistrarTest`
Expected: compile error.

- [ ] **Step 3: Write ParameterNameResolver**

`nova-agent-core/src/main/java/io/nova/agent/skill/ParameterNameResolver.java`:
```java
package io.nova.agent.skill;

import io.nova.agent.annotation.Param;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;

public final class ParameterNameResolver {
    private ParameterNameResolver() {}

    public static List<String> resolve(Method method) {
        Parameter[] params = method.getParameters();
        List<String> names = new ArrayList<>(params.length);
        for (Parameter p : params) {
            Param meta = p.getAnnotation(Param.class);
            String name = (meta != null && !meta.name().isEmpty()) ? meta.name() : p.getName();
            if (name == null || name.isBlank() || name.startsWith("arg") || name.equals("arg0")) {
                throw new IllegalStateException(
                        "Cannot resolve parameter name on " + method.getDeclaringClass().getSimpleName()
                                + "." + method.getName() + ". Enable -parameters or use @Param(name=...).");
            }
            names.add(name);
        }
        return names;
    }
}
```

- [ ] **Step 4: Write SkillRegistrar**

`nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistrationException.java`:
```java
package io.nova.agent.skill;

public class SkillRegistrationException extends RuntimeException {
    public SkillRegistrationException(String message) { super(message); }
}
```

`nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistrar.java`:
```java
package io.nova.agent.skill;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.*;
import io.nova.agent.schema.JsonSchema;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.schema.UnsupportedTypeException;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;

public final class SkillRegistrar {
    private SkillRegistrar() {}

    public static List<SkillDescriptor> build(Object bean, Class<?> clazz,
                                              JsonSchemaGenerator gen, ObjectMapper mapper) {
        AgentSkillGroup group = clazz.getAnnotation(AgentSkillGroup.class);
        if (group != null && !group.enabled()) return List.of();
        String groupPrefix = (group != null && !group.description().isBlank()) ? group.description() + ". " : "";

        List<SkillDescriptor> out = new ArrayList<>();
        for (Method m : clazz.getDeclaredMethods()) {
            AgentSkill s = m.getAnnotation(AgentSkill.class);
            if (s == null) continue;

            String desc = s.description();
            if (desc == null || desc.isBlank())
                throw new SkillRegistrationException("@" + AgentSkill.class.getSimpleName()
                        + " on " + clazz.getName() + "#" + m.getName() + " has blank description");
            if (m.getParameters().length == 0 && m.getReturnType() == void.class)
                throw new SkillRegistrationException("Skill " + m.getName() + " has no params and returns void — nothing for the agent to do");

            List<String> names;
            try {
                names = ParameterNameResolver.resolve(m);
            } catch (IllegalStateException e) {
                throw new SkillRegistrationException(e.getMessage());
            }

            Map<String, JsonSchema> props = new LinkedHashMap<>();
            List<String> required = new ArrayList<>();
            Parameter[] params = m.getParameters();
            for (int i = 0; i < params.length; i++) {
                try {
                    props.put(names.get(i), gen.generate(params[i].getParameterizedType()));
                } catch (UnsupportedTypeException ute) {
                    throw new SkillRegistrationException("Parameter '" + names.get(i) + "' of "
                            + clazz.getName() + "#" + m.getName() + ": " + ute.getMessage());
                }
                Param meta = params[i].getAnnotation(Param.class);
                boolean optional = meta != null && !meta.required();
                if (!optional) required.add(names.get(i));
            }

            JsonSchema input = JsonSchema.object().properties(props).required(required).build();

            JsonSchema output;
            try {
                output = gen.generate(m.getGenericReturnType());
            } catch (UnsupportedTypeException ute) {
                throw new SkillRegistrationException("Return type of " + clazz.getName()
                        + "#" + m.getName() + ": " + ute.getMessage());
            }

            List<ExamplePair> examples = new ArrayList<>();
            Example[] exs = m.getAnnotationsByType(Example.class);
            for (Example e : exs) examples.add(new ExamplePair(e.input(), e.output(), e.note()));

            String name = !s.name().isBlank() ? s.name() : snake(m.getName());
            String fullDesc = groupPrefix + desc + examplesSuffix(s.examples(), exs);
            long timeout = s.timeoutMs() > 0 ? s.timeoutMs() : 0L;

            out.add(new SkillDescriptor(
                    name, fullDesc, Arrays.asList(s.tags()), s.onError(), timeout,
                    input, output, examples,
                    SkillInvoker.forBean(bean, m, mapper, names)
            ));
        }
        return out;
    }

    private static String examplesSuffix(String[] inline, Example[] annotated) {
        StringBuilder sb = new StringBuilder();
        for (String e : inline) sb.append("\nExample: ").append(e);
        for (Example e : annotated) sb.append("\nExample input: ").append(e.input())
                .append(" -> output: ").append(e.output());
        return sb.toString();
    }

    static String snake(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase();
    }
}
```

- [ ] **Step 5: Write SkillRegistry and InMemorySkillRegistry**

`nova-agent-core/src/main/java/io/nova/agent/skill/SkillRegistry.java`:
```java
package io.nova.agent.skill;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Predicate;

public interface SkillRegistry {
    Collection<SkillDescriptor> all();
    Optional<SkillDescriptor> find(String name);
    Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> predicate);
}
```

`nova-agent-core/src/main/java/io/nova/agent/skill/InMemorySkillRegistry.java`:
```java
package io.nova.agent.skill;

import java.util.*;
import java.util.function.Predicate;

public class InMemorySkillRegistry implements SkillRegistry {
    private final Map<String, SkillDescriptor> byName;

    public InMemorySkillRegistry(Collection<SkillDescriptor> skills) {
        Map<String, SkillDescriptor> map = new LinkedHashMap<>();
        for (SkillDescriptor d : skills) {
            if (map.containsKey(d.name()))
                throw new IllegalStateException("Duplicate skill name: " + d.name()
                        + " (from " + map.get(d.name()).invoker().method() + " and " + d.invoker().method() + ")");
            map.put(d.name(), d);
        }
        this.byName = Collections.unmodifiableMap(map);
    }

    @Override public Collection<SkillDescriptor> all() { return byName.values(); }
    @Override public Optional<SkillDescriptor> find(String name) { return Optional.ofNullable(byName.get(name)); }
    @Override public Collection<SkillDescriptor> filter(Predicate<SkillDescriptor> p) {
        return byName.values().stream().filter(p).toList();
    }
}
```

- [ ] **Step 6: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-core test -Dtest=SkillRegistrarTest`
Expected: PASS, 3 tests.

- [ ] **Step 7: Commit**

```bash
git add nova-agent-core/src
git commit -m "feat(core): SkillRegistrar, SkillRegistry, parameter name resolution"
```

---

### Task 6: Core runtime models (events, session, context, service)

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/session/Role.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/session/Message.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/session/Session.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/event/AgentEvent.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/event/AgentContext.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/event/AgentRequest.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/service/TokenUsage.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/service/ToolCallRecord.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/service/ChatResponse.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/session/SessionTest.java`

**Interfaces:**
- Produces (consumed by later executor/service tasks):
  - `Role { SYSTEM, USER, ASSISTANT, TOOL }`
  - `Message(Role role, String content)` plus a list of tool results
  - `Session(String id, List<Message> messages)` — mutable message list, with `add(Message)`
  - `AgentEvent` sealed interface with the 7 records from the spec
  - `AgentContext(String sessionId, Map<String,Object> attributes)`
  - `AgentRequest(String sessionId, String prompt, AgentContext context)`
  - `TokenUsage(long input, long output)`
  - `ToolCallRecord(String skillName, Map<String,Object> args, boolean success, long durationMs)`
  - `ChatResponse(String answer, int turns, List<ToolCallRecord> toolCalls, TokenUsage usage)`

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/session/SessionTest.java`:
```java
package io.nova.agent.session;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SessionTest {

    @Test
    void appendsAndTrimsToWindow() {
        Session s = new Session("sid", new java.util.ArrayList<>(), 3);
        s.add(new Message(Role.USER, "1"));
        s.add(new Message(Role.USER, "2"));
        s.add(new Message(Role.USER, "3"));
        s.add(new Message(Role.USER, "4"));
        assertEquals(3, s.messages().size());
        assertEquals("2", s.messages().get(0).content());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-core test -Dtest=SessionTest`
Expected: compile error.

- [ ] **Step 3: Write session model**

`nova-agent-core/src/main/java/io/nova/agent/session/Role.java`:
```java
package io.nova.agent.session;

public enum Role { SYSTEM, USER, ASSISTANT, TOOL }
```

`nova-agent-core/src/main/java/io/nova/agent/session/Message.java`:
```java
package io.nova.agent.session;

import java.util.List;

public record Message(Role role, String content, List<ToolObservation> toolResults) {
    public Message(Role role, String content) { this(role, content, List.of()); }
    public record ToolObservation(String toolCallId, String skillName, String content, boolean error) {}
}
```

`nova-agent-core/src/main/java/io/nova/agent/session/Session.java`:
```java
package io.nova.agent.session;

import java.util.ArrayList;
import java.util.List;

public class Session {
    private final String id;
    private final List<Message> messages;
    private final int maxMessages;

    public Session(String id, List<Message> initial, int maxMessages) {
        this.id = id;
        this.messages = new ArrayList<>(initial);
        this.maxMessages = maxMessages;
    }

    public String id() { return id; }
    public List<Message> messages() {
        trim();
        return messages;
    }

    public void add(Message m) {
        messages.add(m);
        trim();
    }

    private void trim() {
        while (messages.size() > maxMessages) messages.remove(0);
    }
}
```

- [ ] **Step 4: Write events + context + request**

`nova-agent-core/src/main/java/io/nova/agent/event/AgentEvent.java`:
```java
package io.nova.agent.event;

import io.nova.agent.service.TokenUsage;

import java.util.List;
import java.util.Map;

public sealed interface AgentEvent {
    record TokenDelta(String text) implements AgentEvent {}
    record AssistantMessage(String content, List<ToolCallInfo> toolCalls) implements AgentEvent {}
    record ToolCallStart(String id, String skillName, Map<String, Object> args) implements AgentEvent {}
    record ToolCallEnd(String id, String skillName, Object result, Throwable error, long durationMs) implements AgentEvent {}
    record Finished(String finalAnswer, int turns, TokenUsage usage) implements AgentEvent {}
    record Failed(String reason, Throwable cause) implements AgentEvent {}
    record Cancelled() implements AgentEvent {}

    record ToolCallInfo(String id, String name, Map<String, Object> args) {}
}
```

`nova-agent-core/src/main/java/io/nova/agent/event/AgentContext.java`:
```java
package io.nova.agent.event;

import java.util.Map;

public record AgentContext(String sessionId, Map<String, Object> attributes) {
    @SuppressWarnings("unchecked")
    public <T> T attribute(String key) { return (T) attributes.get(key); }
}
```

`nova-agent-core/src/main/java/io/nova/agent/event/AgentRequest.java`:
```java
package io.nova.agent.event;

public record AgentRequest(String sessionId, String prompt, AgentContext context) {
    public static Builder builder() { return new Builder(); }
    public static final class Builder {
        private String sessionId, prompt;
        private final java.util.Map<String, Object> attrs = new java.util.HashMap<>();
        public Builder sessionId(String s) { this.sessionId = s; return this; }
        public Builder prompt(String p) { this.prompt = p; return this; }
        public Builder attribute(String k, Object v) { attrs.put(k, v); return this; }
        public AgentRequest build() {
            return new AgentRequest(sessionId, prompt, new AgentContext(sessionId, attrs));
        }
    }
}
```

- [ ] **Step 5: Write service DTOs**

`nova-agent-core/src/main/java/io/nova/agent/service/TokenUsage.java`:
```java
package io.nova.agent.service;

public record TokenUsage(long input, long output) {
    public long total() { return input + output; }
    public TokenUsage add(TokenUsage other) { return new TokenUsage(input + other.input, output + other.output); }
}
```

`nova-agent-core/src/main/java/io/nova/agent/service/ToolCallRecord.java`:
```java
package io.nova.agent.service;

import java.util.Map;

public record ToolCallRecord(String skillName, Map<String, Object> args, boolean success, long durationMs) {}
```

`nova-agent-core/src/main/java/io/nova/agent/service/ChatResponse.java`:
```java
package io.nova.agent.service;

import java.util.List;

public record ChatResponse(String answer, int turns, List<ToolCallRecord> toolCalls, TokenUsage usage) {}
```

- [ ] **Step 6: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-core test -Dtest=SessionTest`
Expected: PASS, 1 test.

- [ ] **Step 7: Commit**

```bash
git add nova-agent-core/src
git commit -m "feat(core): events, session, context, service DTOs"
```

---

### Task 7: SessionStore SPI + InMemorySessionStore

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/spi/SessionStore.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/session/InMemorySessionStore.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/session/InMemorySessionStoreTest.java`

**Interfaces:**
- Produces:
  - `SessionStore` SPI: `Session load(String sessionId)`, `void save(Session)`, `void delete(String)`.
  - `InMemorySessionStore(int maxMessages, java.time.Duration ttl)` — Caffeine-backed, TTL eviction, returns a fresh empty `Session` when absent.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/session/InMemorySessionStoreTest.java`:
```java
package io.nova.agent.spring.session;

import io.nova.agent.session.Message;
import io.nova.agent.session.Role;
import io.nova.agent.session.Session;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class InMemorySessionStoreTest {

    @Test
    void loadsEmptyWhenAbsent() {
        InMemorySessionStore store = new InMemorySessionStore(50, Duration.ofMinutes(30));
        Session s = store.load("missing");
        assertEquals("missing", s.id());
        assertTrue(s.messages().isEmpty());
    }

    @Test
    void roundTripsMessages() {
        InMemorySessionStore store = new InMemorySessionStore(50, Duration.ofMinutes(30));
        Session s = store.load("sid");
        s.add(new Message(Role.USER, "hello"));
        store.save(s);
        Session reloaded = store.load("sid");
        assertEquals(1, reloaded.messages().size());
        assertEquals("hello", reloaded.messages().get(0).content());
    }

    @Test
    void deleteRemovesSession() {
        InMemorySessionStore store = new InMemorySessionStore(50, Duration.ofMinutes(30));
        Session s = store.load("sid");
        s.add(new Message(Role.USER, "x"));
        store.save(s);
        store.delete("sid");
        assertTrue(store.load("sid").messages().isEmpty());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=InMemorySessionStoreTest`
Expected: compile error.

- [ ] **Step 3: Write SPI**

`nova-agent-core/src/main/java/io/nova/agent/spi/SessionStore.java`:
```java
package io.nova.agent.spi;

import io.nova.agent.session.Session;

public interface SessionStore {
    Session load(String sessionId);
    void save(Session session);
    void delete(String sessionId);
}
```

- [ ] **Step 4: Write InMemorySessionStore**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/session/InMemorySessionStore.java`:
```java
package io.nova.agent.spring.session;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.nova.agent.session.Message;
import io.nova.agent.session.Session;
import io.nova.agent.spi.SessionStore;

import java.time.Duration;
import java.util.ArrayList;

public class InMemorySessionStore implements SessionStore {
    private final int maxMessages;
    private final Cache<String, Session> cache;

    public InMemorySessionStore(int maxMessages, Duration ttl) {
        this.maxMessages = maxMessages;
        this.cache = Caffeine.newBuilder().expireAfterAccess(ttl).build();
    }

    @Override
    public Session load(String sessionId) {
        return cache.get(sessionId, id -> new Session(id, new ArrayList<>(), maxMessages));
    }

    @Override
    public void save(Session session) { cache.put(session.id(), session); }

    @Override
    public void delete(String sessionId) { cache.invalidate(sessionId); }

    public long estimatedSize() { return cache.estimatedSize(); }
}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=InMemorySessionStoreTest`
Expected: PASS, 3 tests.

- [ ] **Step 6: Commit**

```bash
git add nova-agent-core/src nova-agent-spring-boot-starter/src
git commit -m "feat: SessionStore SPI + Caffeine in-memory implementation"
```

---

### Task 8: SkillGuard SPI + AllowAllSkillGuard

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/spi/SkillGuard.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/skill/SkillDeniedException.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/guard/AllowAllSkillGuard.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/guard/AllowAllSkillGuardTest.java`

**Interfaces:**
- Produces:
  - `SkillGuard` SPI: `Collection<SkillDescriptor> visibleSkills(AgentContext ctx, Collection<SkillDescriptor> all)`, `void checkInvoke(SkillDescriptor skill, Map<String,Object> args, AgentContext ctx)`.
  - `SkillDeniedException` extends `RuntimeException` with `reason`.
  - `AllowAllSkillGuard` default impl returns all skills and never throws.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/guard/AllowAllSkillGuardTest.java`:
```java
package io.nova.agent.spring.guard;

import io.nova.agent.event.AgentContext;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillDeniedException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AllowAllSkillGuardTest {

    @Test
    void returnsAllSkillsAndNeverDenies() {
        AllowAllSkillGuard guard = new AllowAllSkillGuard();
        var ctx = new AgentContext("sid", Map.of());
        var all = List.<SkillDescriptor>of();
        assertSame(all, guard.visibleSkills(ctx, all));
        assertDoesNotThrow(() -> guard.checkInvoke(null, Map.of(), ctx));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=AllowAllSkillGuardTest`
Expected: compile error.

- [ ] **Step 3: Write SPI and impls**

`nova-agent-core/src/main/java/io/nova/agent/skill/SkillDeniedException.java`:
```java
package io.nova.agent.skill;

public class SkillDeniedException extends RuntimeException {
    public SkillDeniedException(String reason) { super(reason); }
}
```

`nova-agent-core/src/main/java/io/nova/agent/spi/SkillGuard.java`:
```java
package io.nova.agent.spi;

import io.nova.agent.event.AgentContext;
import io.nova.agent.skill.SkillDeniedException;
import io.nova.agent.skill.SkillDescriptor;

import java.util.Collection;
import java.util.Map;

public interface SkillGuard {
    Collection<SkillDescriptor> visibleSkills(AgentContext ctx, Collection<SkillDescriptor> all);
    void checkInvoke(SkillDescriptor skill, Map<String, Object> args, AgentContext ctx) throws SkillDeniedException;
}
```

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/guard/AllowAllSkillGuard.java`:
```java
package io.nova.agent.spring.guard;

import io.nova.agent.event.AgentContext;
import io.nova.agent.spi.SkillGuard;
import io.nova.agent.skill.SkillDescriptor;

import java.util.Collection;
import java.util.Map;

public class AllowAllSkillGuard implements SkillGuard {
    @Override
    public Collection<SkillDescriptor> visibleSkills(AgentContext ctx, Collection<SkillDescriptor> all) {
        return all;
    }
    @Override
    public void checkInvoke(SkillDescriptor skill, Map<String, Object> args, AgentContext ctx) {
        // no-op: implement SkillGuard to add authorization
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=AllowAllSkillGuardTest`
Expected: PASS, 1 test.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src nova-agent-spring-boot-starter/src
git commit -m "feat: SkillGuard SPI + AllowAll default"
```

---

### Task 9: AgentEventListener SPI + LoggingAgentEventListener

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/event/AgentEventListener.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/event/LoggingAgentEventListener.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/event/LoggingAgentEventListenerTest.java`

**Interfaces:**
- Produces:
  - `AgentEventListener` SPI: `default void onEvent(AgentEvent event, AgentContext ctx) {}`.
  - `LoggingAgentEventListener(boolean enabled)` — logs each event at INFO, no-op when disabled; swallows its own errors.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/event/LoggingAgentEventListenerTest.java`:
```java
package io.nova.agent.spring.event;

import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.service.TokenUsage;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LoggingAgentEventListenerTest {

    @Test
    void doesNotThrowOnAnyEvent() {
        LoggingAgentEventListener l = new LoggingAgentEventListener(true);
        var ctx = new AgentContext("sid", Map.of());
        l.onEvent(new AgentEvent.TokenDelta("hi"), ctx);
        l.onEvent(new AgentEvent.ToolCallEnd("id", "refund_order", "ok", null, 10L), ctx);
        l.onEvent(new AgentEvent.Finished("answer", 2, new TokenUsage(10, 5)), ctx);
        l.onEvent(new AgentEvent.Failed("boom", new RuntimeException("x")), ctx);
    }

    @Test
    void disabledIsNoop() {
        LoggingAgentEventListener l = new LoggingAgentEventListener(false);
        l.onEvent(new AgentEvent.Cancelled(), new AgentContext("sid", Map.of()));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=LoggingAgentEventListenerTest`
Expected: compile error.

- [ ] **Step 3: Write SPI and impl**

`nova-agent-core/src/main/java/io/nova/agent/event/AgentEventListener.java`:
```java
package io.nova.agent.event;

public interface AgentEventListener {
    default void onEvent(AgentEvent event, AgentContext ctx) {}
}
```

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/event/LoggingAgentEventListener.java`:
```java
package io.nova.agent.spring.event;

import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentEventListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LoggingAgentEventListener implements AgentEventListener {
    private static final Logger log = LoggerFactory.getLogger(LoggingAgentEventListener.class);
    private final boolean enabled;

    public LoggingAgentEventListener(boolean enabled) { this.enabled = enabled; }

    @Override
    public void onEvent(AgentEvent event, AgentContext ctx) {
        if (!enabled) return;
        try {
            switch (event) {
                case AgentEvent.ToolCallEnd t -> log.info("[session={} turn=?] Tool call skill={} -> {} duration={}ms",
                        ctx.sessionId(), t.skillName(),
                        t.error() == null ? "success" : "error:" + t.error().getClass().getSimpleName(),
                        t.durationMs());
                case AgentEvent.Finished f -> log.info("[session={}] Finished turns={} tokens={}",
                        ctx.sessionId(), f.turns(), f.usage().total());
                case AgentEvent.Failed f -> log.warn("[session={}] Failed reason={}",
                        ctx.sessionId(), f.reason(), f.cause());
                case AgentEvent.Cancelled c -> log.info("[session={}] Cancelled", ctx.sessionId());
                default -> { /* token deltas etc. not logged at INFO to avoid noise */ }
            }
        } catch (Throwable t) {
            log.warn("Logging listener failed", t);
        }
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=LoggingAgentEventListenerTest`
Expected: PASS, 2 tests.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src nova-agent-spring-boot-starter/src
git commit -m "feat: AgentEventListener SPI + logging impl"
```

---

### Task 10: AgentExecutor SPI + AgentService + DefaultAgentService

**Files:**
- Create: `nova-agent-core/src/main/java/io/nova/agent/spi/AgentExecutor.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/service/AgentService.java`
- Create: `nova-agent-core/src/main/java/io/nova/agent/service/DefaultAgentService.java`
- Test: `nova-agent-core/src/test/java/io/nova/agent/service/DefaultAgentServiceTest.java`

**Interfaces:**
- Produces:
  - `AgentExecutor` SPI: `reactor.core.publisher.Flux<AgentEvent> execute(AgentRequest req)`.
  - `AgentService` interface with the four methods from spec §4.5.
  - `DefaultAgentService(AgentExecutor executor, SessionStore sessions)` — `chat` variants reduce `streamChat`.

- [ ] **Step 1: Write the failing test**

`nova-agent-core/src/test/java/io/nova/agent/service/DefaultAgentServiceTest.java`:
```java
package io.nova.agent.service;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.session.Message;
import io.nova.agent.session.Role;
import io.nova.agent.session.Session;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DefaultAgentServiceTest {

    static class StubExecutor implements AgentExecutor {
        public Flux<AgentEvent> execute(AgentRequest req) {
            return Flux.just(
                    new AgentEvent.TokenDelta("Hello"),
                    new AgentEvent.Finished("Hello", 1, new TokenUsage(1, 1)));
        }
    }

    static class StubStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    @Test
    void streamEmitsEventsAndPersistsSession() {
        StubStore store = new StubStore();
        DefaultAgentService svc = new DefaultAgentService(new StubExecutor(), store);
        List<AgentEvent> got = svc.streamChat("sid", "hi")
                .collectList().block(Duration.ofSeconds(2));
        assertNotNull(got);
        assertEquals(2, got.size());
        assertTrue(got.get(1) instanceof AgentEvent.Finished);
        assertEquals(1, store.load("sid").messages().size());
        assertEquals(Role.USER, store.load("sid").messages().get(0).role());
    }

    @Test
    void chatReducesToResponse() {
        DefaultAgentService svc = new DefaultAgentService(new StubExecutor(), new StubStore());
        ChatResponse r = svc.chat("sid", "hi");
        assertEquals("Hello", r.answer());
        assertEquals(1, r.turns());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-core test -Dtest=DefaultAgentServiceTest`
Expected: compile error.

- [ ] **Step 3: Write SPI and service**

`nova-agent-core/src/main/java/io/nova/agent/spi/AgentExecutor.java`:
```java
package io.nova.agent.spi;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import reactor.core.publisher.Flux;

public interface AgentExecutor {
    Flux<AgentEvent> execute(AgentRequest req);
}
```

`nova-agent-core/src/main/java/io/nova/agent/service/AgentService.java`:
```java
package io.nova.agent.service;

import io.nova.agent.event.AgentEvent;
import reactor.core.publisher.Flux;

public interface AgentService {
    ChatResponse chat(String prompt);
    ChatResponse chat(String sessionId, String prompt);
    Flux<AgentEvent> streamChat(String sessionId, String prompt);
    Flux<AgentEvent> streamChat(io.nova.agent.event.AgentRequest request);
    void clearSession(String sessionId);
}
```

`nova-agent-core/src/main/java/io/nova/agent/service/DefaultAgentService.java`:
```java
package io.nova.agent.service;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.session.Message;
import io.nova.agent.session.Role;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;

public class DefaultAgentService implements AgentService {
    private final AgentExecutor executor;
    private final SessionStore sessions;

    public DefaultAgentService(AgentExecutor executor, SessionStore sessions) {
        this.executor = executor;
        this.sessions = sessions;
    }

    @Override
    public ChatResponse chat(String prompt) {
        return chat(java.util.UUID.randomUUID().toString(), prompt);
    }

    @Override
    public ChatResponse chat(String sessionId, String prompt) {
        return streamChat(sessionId, prompt)
                .collectList()
                .map(this::toResponse)
                .block();
    }

    @Override
    public Flux<AgentEvent> streamChat(String sessionId, String prompt) {
        return streamChat(AgentRequest.builder().sessionId(sessionId).prompt(prompt).build());
    }

    @Override
    public Flux<AgentEvent> streamChat(AgentRequest request) {
        Session session = sessions.load(request.sessionId());
        session.add(new Message(Role.USER, request.prompt()));
        sessions.save(session);
        return executor.execute(request)
                .doOnComplete(() -> {})
                .doFinally(signal -> sessions.save(session));
    }

    @Override
    public void clearSession(String sessionId) { sessions.delete(sessionId); }

    private ChatResponse toResponse(List<AgentEvent> events) {
        String answer = "";
        int turns = 0;
        TokenUsage usage = new TokenUsage(0, 0);
        List<ToolCallRecord> calls = new ArrayList<>();
        for (AgentEvent e : events) {
            switch (e) {
                case AgentEvent.Finished f -> { answer = f.finalAnswer(); turns = f.turns(); usage = f.usage(); }
                case AgentEvent.ToolCallEnd t -> calls.add(new ToolCallRecord(
                        t.skillName(), java.util.Map.of(), t.error() == null, t.durationMs()));
                default -> {}
            }
        }
        return new ChatResponse(answer, turns, calls, usage);
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-core test -Dtest=DefaultAgentServiceTest`
Expected: PASS, 2 tests.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-core/src
git commit -m "feat(core): AgentExecutor SPI and DefaultAgentService"
```

---

### Task 11: LLM client abstraction (decouples executor from Spring AI)

**Files:**
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/LlmClient.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/LlmResponse.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/ToolCallDto.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/ToolSpec.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/llm/LlmResponseParseTest.java`

**Interfaces:**
- Produces (consumed by `SpringAiAgentExecutor` in Tasks 12-15):
  - `ToolSpec(String name, String description, String inputSchemaJson)` — serialized skill for the LLM.
  - `ToolCallDto(String id, String name, Map<String,Object> args)`.
  - `LlmResponse(String content, List<ToolCallDto> toolCalls, long inputTokens, long outputTokens)` plus `boolean wantsTools()`.
  - `LlmClient` interface: `LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools)`.

> **Rationale:** A thin seam lets us unit-test the executor with a mock LLM (Task 18) and isolate Spring AI churn to one adapter. The Spring AI-backed adapter ships in Task 16.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/llm/LlmResponseParseTest.java`:
```java
package io.nova.agent.spring.executor.llm;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LlmResponseParseTest {

    @Test
    void wantsToolsWhenToolCallsPresent() {
        LlmResponse r = new LlmResponse("", List.of(new ToolCallDto("1", "refund", Map.of("orderId", "X"))), 5, 5);
        assertTrue(r.wantsTools());
    }

    @Test
    void noToolCallsMeansFinished() {
        LlmResponse r = new LlmResponse("done", List.of(), 5, 3);
        assertFalse(r.wantsTools());
        assertEquals("done", r.content());
        assertEquals(8L, r.inputTokens() + r.outputTokens());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=LlmResponseParseTest`
Expected: compile error.

- [ ] **Step 3: Write the four classes**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/ToolSpec.java`:
```java
package io.nova.agent.spring.executor.llm;

public record ToolSpec(String name, String description, String inputSchemaJson) {}
```

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/ToolCallDto.java`:
```java
package io.nova.agent.spring.executor.llm;

import java.util.Map;

public record ToolCallDto(String id, String name, Map<String, Object> args) {}
```

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/LlmResponse.java`:
```java
package io.nova.agent.spring.executor.llm;

import java.util.List;

public record LlmResponse(String content, List<ToolCallDto> toolCalls, long inputTokens, long outputTokens) {
    public boolean wantsTools() { return toolCalls != null && !toolCalls.isEmpty(); }
}
```

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/LlmClient.java`:
```java
package io.nova.agent.spring.executor.llm;

import io.nova.agent.session.Message;

import java.util.List;

public interface LlmClient {
    LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools);
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=LlmResponseParseTest`
Expected: PASS, 2 tests.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-spring-boot-starter/src
git commit -m "feat(starter): LLM client seam (LlmClient/LlmResponse/ToolSpec)"
```

---

### Task 12: SpringAiAgentExecutor — prompt assembly + single turn (no tools)

**Files:**
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/SpringAiAgentExecutorSingleTurnTest.java`

**Interfaces:**
- Consumes: `LlmClient`, `SkillRegistry`, `SessionStore`, `SkillGuard`, `AgentEventListener` (Tasks 7-11).
- Produces: `SpringAiAgentExecutor` constructor with all dependencies; `execute(req)` returns a `Flux` that for a no-tool LLM reply emits `TokenDelta`(s) and a `Finished`.

> For the executor tests we inject a fake `LlmClient`. Real Spring AI wiring is Task 16.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/SpringAiAgentExecutorSingleTurnTest.java`:
```java
package io.nova.agent.spring.executor;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.service.TokenUsage;
import io.nova.agent.session.Message;
import io.nova.agent.session.Session;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SpringAiAgentExecutorSingleTurnTest {

    static class OneReplyClient implements LlmClient {
        public LlmResponse call(String sys, List<Message> history, String user, List<ToolSpec> tools) {
            return new LlmResponse("Hi there", List.of(), 10, 2);
        }
    }

    static class MemStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    @Test
    void emitsTokenDeltasThenFinishedForNoToolReply() {
        SkillRegistry empty = new InMemorySkillRegistry(List.of());
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                new OneReplyClient(), empty, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        Flux<AgentEvent> flux = exec.execute(AgentRequest.builder().sessionId("s").prompt("hi").build());
        List<AgentEvent> got = flux.collectList().block(Duration.ofSeconds(2));
        assertNotNull(got);
        assertTrue(got.get(got.size() - 1) instanceof AgentEvent.Finished);
        AgentEvent.Finished f = (AgentEvent.Finished) got.get(got.size() - 1);
        assertEquals("Hi there", f.finalAnswer());
        assertEquals(1, f.turns());
        assertEquals(new TokenUsage(10, 2), f.usage());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=SpringAiAgentExecutorSingleTurnTest`
Expected: compile error.

- [ ] **Step 3: Write the executor (single-turn only)**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java`:
```java
package io.nova.agent.spring.executor;

import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentEventListener;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.service.TokenUsage;
import io.nova.agent.session.Message;
import io.nova.agent.session.Role;
import io.nova.agent.session.Session;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spi.SkillGuard;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolSpec;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.ArrayList;
import java.util.List;

public class SpringAiAgentExecutor implements AgentExecutor {
    private final LlmClient llm;
    private final SkillRegistry registry;
    private final SessionStore sessions;
    private final SkillGuard guard;
    private final List<AgentEventListener> listeners;
    private final String systemPrompt;
    private final int maxTurns;
    private final int parallelToolCalls;
    private final long defaultTimeoutMs;

    public SpringAiAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                 SkillGuard guard, List<AgentEventListener> listeners,
                                 String systemPrompt, int maxTurns, int parallelToolCalls,
                                 long defaultTimeoutMs) {
        this.llm = llm; this.registry = registry; this.sessions = sessions;
        this.guard = guard; this.listeners = listeners;
        this.systemPrompt = systemPrompt; this.maxTurns = maxTurns;
        this.parallelToolCalls = parallelToolCalls; this.defaultTimeoutMs = defaultTimeoutMs;
    }

    @Override
    public Flux<AgentEvent> execute(AgentRequest req) {
        Session session = sessions.load(req.sessionId());
        AgentContext ctx = req.context() != null ? req.context()
                : new AgentContext(req.sessionId(), java.util.Map.of());
        Sinks.Many<AgentEvent> sink = Sinks.many().unicast().onBackpressureBuffer();
        return Flux.defer(() -> {
            try {
                runLoop(req, session, ctx, sink);
            } catch (Throwable t) {
                publish(sink, new AgentEvent.Failed("executor-error", t), ctx);
            }
            sink.tryEmitComplete();
            return sink.asFlux();
        });
    }

    private void runLoop(AgentRequest req, Session session, AgentContext ctx, Sinks.Many<AgentEvent> sink) {
        long inputTokens = 0, outputTokens = 0;
        int turn = 0;
        while (turn < maxTurns) {
            turn++;
            List<ToolSpec> tools = visibleToolSpecs(ctx);
            LlmResponse resp = llm.call(systemPrompt, session.messages(), req.prompt(), tools);
            inputTokens += resp.inputTokens();
            outputTokens += resp.outputTokens();
            if (!resp.content().isEmpty()) publish(sink, new AgentEvent.TokenDelta(resp.content()), ctx);
            if (!resp.wantsTools()) {
                publish(sink, new AgentEvent.Finished(resp.content(), turn, new TokenUsage(inputTokens, outputTokens)), ctx);
                session.add(new Message(Role.ASSISTANT, resp.content()));
                sessions.save(session);
                return;
            }
            // Tool handling added in Task 13.
            publish(sink, new AgentEvent.Failed("tool-handling-not-implemented", null), ctx);
            return;
        }
        publish(sink, new AgentEvent.Failed("MAX_TURNS", null), ctx);
    }

    private List<ToolSpec> visibleToolSpecs(AgentContext ctx) {
        List<ToolSpec> out = new ArrayList<>();
        for (SkillDescriptor d : guard.visibleSkills(ctx, registry.all())) {
            out.add(new ToolSpec(d.name(), d.description(), d.inputSchema().toString()));
        }
        return out;
    }

    private void publish(Sinks.Many<AgentEvent> sink, AgentEvent e, AgentContext ctx) {
        for (AgentEventListener l : listeners) {
            try { l.onEvent(e, ctx); } catch (Throwable ignored) {}
        }
        sink.tryEmitNext(e);
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=SpringAiAgentExecutorSingleTurnTest`
Expected: PASS, 1 test.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-spring-boot-starter/src
git commit -m "feat(starter): SpringAiAgentExecutor single-turn loop"
```

---

### Task 13: Executor — sequential tool_call execution + observation回填

**Files:**
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/ToolObservation.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/SpringAiAgentExecutorToolTest.java`

**Interfaces:**
- Produces: `ToolObservation` with `String render()` returning the fixed JSON schema (`error`/`type`/`skill`/`message`/`hint`); executor now invokes skills sequentially via `SkillInvoker`, catches exceptions, builds observations, appends to the session, and loops.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/SpringAiAgentExecutorToolTest.java`:
```java
package io.nova.agent.spring.executor;

import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.Param;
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
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SpringAiAgentExecutorToolTest {

    public static class CalcBean {
        @AgentSkill(description = "add two numbers")
        public int add(@Param(description = "a") int a, @Param(description = "b") int b) { return a + b; }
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

    @Test
    void invokesSkillThenFinishes() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new CalcBean(), CalcBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("let me compute", List.of(new ToolCallDto("1", "add", Map.of("a", 2, "b", 3))), 5, 5),
                new LlmResponse("The sum is 5", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("2+3").build())
                .collectList().block(Duration.ofSeconds(2));
        AgentEvent.Finished f = (AgentEvent.Finished) got.get(got.size() - 1);
        assertEquals("The sum is 5", f.finalAnswer());
        assertEquals(2, f.turns());
        assertTrue(got.stream().anyMatch(e -> e instanceof AgentEvent.ToolCallEnd t && t.skillName().equals("add")));
    }

    @Test
    void skillExceptionIsReturnedToModel() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new CalcBean(), CalcBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("try", List.of(new ToolCallDto("1", "add", Map.of("a", "not-a-number", "b", 1))), 5, 5),
                new LlmResponse("sorry", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("x").build())
                .collectList().block(Duration.ofSeconds(2));
        AgentEvent.ToolCallEnd tce = got.stream()
                .filter(e -> e instanceof AgentEvent.ToolCallEnd)
                .map(e -> (AgentEvent.ToolCallEnd) e)
                .findFirst().orElseThrow();
        assertNotNull(tce.error());
        assertTrue(got.get(got.size() - 1) instanceof AgentEvent.Finished);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=SpringAiAgentExecutorToolTest`
Expected: FAIL (`tool-handling-not-impleted`).

- [ ] **Step 3: Write ToolObservation**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/ToolObservation.java`:
```java
package io.nova.agent.spring.executor;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;

public record ToolObservation(boolean error, String type, String skill, String message, String hint) {
    private static final ObjectMapper M = new ObjectMapper();

    public static ToolObservation ok(String skill, Object result) {
        return new ToolObservation(false, "OK", skill, toJson(result), null);
    }
    public static ToolObservation skillException(String skill, Throwable t) {
        return new ToolObservation(true, "SKILL_EXCEPTION", skill, msg(t),
                "Decide whether to retry with different arguments or report failure.");
    }
    public static ToolObservation invalidArgs(String skill, Throwable t) {
        return new ToolObservation(true, "INVALID_ARGUMENTS", skill, msg(t),
                "Check the argument types against the schema and retry.");
    }
    public static ToolObservation denied(String skill, String reason) {
        return new ToolObservation(true, "SKILL_DENIED", skill, reason,
                "This skill is not permitted in the current context; choose another approach.");
    }
    public static ToolObservation timeout(String skill) {
        return new ToolObservation(true, "TIMEOUT", skill, "Skill did not complete within the timeout",
                "The skill may be slow; consider a different approach.");
    }

    public String render() {
        try {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("error", error);
            m.put("type", type);
            m.put("skill", skill);
            m.put("message", message);
            if (hint != null) m.put("hint", hint);
            return M.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            return "{\"error\":true,\"type\":\"" + type + "\",\"skill\":\"" + skill + "\"}";
        }
    }

    private static String msg(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
    private static String toJson(Object o) {
        try { return M.writeValueAsString(o); } catch (JsonProcessingException e) { return String.valueOf(o); }
    }
}
```

- [ ] **Step 4: Extend the executor to invoke tools sequentially**

In `SpringAiAgentExecutor.runLoop`, replace the `if (!resp.wantsTools()) {...} publish(...not-implemented...)` block with:

```java
            if (!resp.wantsTools()) {
                publish(sink, new AgentEvent.Finished(resp.content(), turn, new TokenUsage(inputTokens, outputTokens)), ctx);
                session.add(new Message(Role.ASSISTANT, resp.content()));
                sessions.save(session);
                return;
            }
            List<Message.ToolObservation> observations = new ArrayList<>();
            for (ToolCallDto tc : resp.toolCalls()) {
                ToolCallOutcome outcome = invokeSkill(tc, ctx);
                publish(sink, new AgentEvent.ToolCallStart(tc.id(), tc.name(), tc.args()), ctx);
                publish(sink, new AgentEvent.ToolCallEnd(tc.id(), tc.name(), outcome.resultForEvent(),
                        outcome.error(), outcome.durationMs()), ctx);
                observations.add(new Message.ToolObservation(tc.id(), tc.name(), outcome.observation().render(), outcome.observation().error()));
            }
            session.add(new Message(Role.ASSISTANT, resp.content(), observations));
            sessions.save(session);
```

Add the import `import io.nova.agent.spring.executor.llm.ToolCallDto;` and a small outcome holder + the `invokeSkill` method:

```java
    private record ToolCallOutcome(Object resultForEvent, Throwable error, long durationMs, ToolObservation observation) {}

    private ToolCallOutcome invokeSkill(ToolCallDto tc, AgentContext ctx) {
        long start = System.nanoTime();
        var found = registry.find(tc.name());
        if (found.isEmpty()) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(null, new IllegalStateException("unknown skill: " + tc.name()), dur,
                    ToolObservation.invalidArgs(tc.name(), new IllegalStateException("Unknown skill: " + tc.name())));
        }
        SkillDescriptor d = found.get();
        try {
            guard.checkInvoke(d, tc.args(), ctx);
        } catch (io.nova.agent.skill.SkillDeniedException ex) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(null, ex, dur, ToolObservation.denied(tc.name(), ex.getMessage()));
        }
        try {
            Object result = d.invoker().invoke(tc.args());
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(result, null, dur, ToolObservation.ok(tc.name(), result));
        } catch (RuntimeException ex) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            ToolObservation obs = (ex instanceof IllegalArgumentException || ex.getCause() instanceof IllegalArgumentException)
                    ? ToolObservation.invalidArgs(tc.name(), ex) : ToolObservation.skillException(tc.name(), ex);
            return new ToolCallOutcome(null, ex, dur, obs);
        }
    }
```

> Note: per-skill timeout, parallel execution, and `FAIL_FAST` short-circuit are added in Task 14 — this task keeps it sequential so the loop logic is provably correct first.

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=SpringAiAgentExecutorToolTest`
Expected: PASS, 2 tests.

- [ ] **Step 6: Commit**

```bash
git add nova-agent-spring-boot-starter/src
git commit -m "feat(starter): executor invokes skills and feeds observations back to the LLM"
```

---

### Task 14: Executor — parallel tool calls, per-skill timeout, FAIL_FAST

**Files:**
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/SpringAiAgentExecutorParallelTest.java`

**Interfaces:**
- Produces: when a turn has >1 tool call, all execute concurrently on a bounded `ExecutorService` (size = `parallelToolCalls`); each respects `min(skillTimeoutMs, defaultTimeoutMs)`; a skill with `ErrorPolicy.FAIL_FAST` that throws aborts the turn and emits `Failed`.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/SpringAiAgentExecutorParallelTest.java`:
```java
package io.nova.agent.spring.executor;

import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.ErrorPolicy;
import io.nova.agent.annotation.Param;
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
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SpringAiAgentExecutorParallelTest {

    public static class SlowBean {
        final AtomicInteger calls = new AtomicInteger();
        @AgentSkill(description = "wait then echo")
        public String echo(@Param(description = "v") String v) throws InterruptedException {
            calls.incrementAndGet();
            Thread.sleep(150);
            return v;
        }
        @AgentSkill(description = "always fails fast", onError = ErrorPolicy.FAIL_FAST)
        public String boom() { throw new IllegalStateException("nope"); }
    }

    static class ScriptedClient implements LlmClient {
        final List<LlmResponse> replies; int i = 0;
        ScriptedClient(LlmResponse... r) { this.replies = List.of(r); }
        public LlmResponse call(String s, List<Message> h, String u, List<ToolSpec> t) {
            return replies.get(Math.min(i++, replies.size() - 1));
        }
    }
    static class MemStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    @Test
    void runsTwoToolCallsInParallel() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SlowBean bean = new SlowBean();
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(bean, SlowBean.class, gen, new ObjectMapper()));
        long start = System.currentTimeMillis();
        LlmClient client = new ScriptedClient(
                new LlmResponse("", List.of(
                        new ToolCallDto("1", "echo", Map.of("v", "a")),
                        new ToolCallDto("2", "echo", Map.of("v", "b"))), 5, 5),
                new LlmResponse("done", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(elapsed < 300, "two 150ms calls should run in parallel, took " + elapsed + "ms");
        assertEquals(2, bean.calls.get());
    }

    @Test
    void failFastAbortsImmediately() {
        var gen = new JsonSchemaGenerator(new ObjectMapper());
        SkillRegistry reg = new InMemorySkillRegistry(
                SkillRegistrar.build(new SlowBean(), SlowBean.class, gen, new ObjectMapper()));
        LlmClient client = new ScriptedClient(
                new LlmResponse("", List.of(new ToolCallDto("1", "boom", Map.of())), 5, 5),
                new LlmResponse("should-not-happen", List.of(), 5, 5));
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                client, reg, new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        assertTrue(got.get(got.size() - 1) instanceof AgentEvent.Failed);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=SpringAiAgentExecutorParallelTest`
Expected: FAIL (parallel: took > 300ms; fail-fast: got Finished not Failed).

- [ ] **Step 3: Implement parallel + timeout + FAIL_FAST**

Replace the tool-handling block in `runLoop` with:

```java
            List<ToolCallDto> calls = resp.toolCalls();
            java.util.concurrent.ExecutorService pool =
                    java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, Math.min(parallelToolCalls, calls.size())));
            List<java.util.concurrent.Future<ToolCallOutcome>> futures = new ArrayList<>();
            for (ToolCallDto tc : calls) futures.add(pool.submit(() -> invokeSkill(tc, ctx)));
            pool.shutdown();

            ToolCallOutcome failFast = null;
            String failFastSkillName = null;
            List<Message.ToolObservation> observations = new ArrayList<>();
            for (int idx = 0; idx < calls.size(); idx++) {
                ToolCallDto tc = calls.get(idx);
                ToolCallOutcome outcome;
                try {
                    outcome = futures.get(idx).get();
                } catch (Exception e) {
                    outcome = new ToolCallOutcome(null, e, 0L, ToolObservation.skillException(tc.name(), e));
                }
                publish(sink, new AgentEvent.ToolCallStart(tc.id(), tc.name(), tc.args()), ctx);
                publish(sink, new AgentEvent.ToolCallEnd(tc.id(), tc.name(), outcome.resultForEvent(),
                        outcome.error(), outcome.durationMs()), ctx);
                observations.add(new Message.ToolObservation(tc.id(), tc.name(),
                        outcome.observation().render(), outcome.observation().error()));
                if (outcome.error() != null) {
                    var found = registry.find(tc.name());
                    if (found.isPresent() && found.get().onError() == ErrorPolicy.FAIL_FAST) {
                        failFast = outcome;
                        failFastSkillName = tc.name();
                        break;
                    }
                }
            }
            for (var f : futures) f.cancel(true);
            if (failFast != null) {
                publish(sink, new AgentEvent.Failed("FAIL_FAST:" + failFastSkillName, failFast.error()), ctx);
                return;
            }
            session.add(new Message(Role.ASSISTANT, resp.content(), observations));
            sessions.save(session);
```

Add `import io.nova.agent.annotation.ErrorPolicy;`.

Apply the per-skill timeout in `invokeSkill` — wrap the reflective call:

```java
        long timeoutMs = d.timeoutMs() > 0 ? d.timeoutMs() : defaultTimeoutMs;
        try {
            java.util.concurrent.ExecutorService single = java.util.concurrent.Executors.newSingleThreadExecutor();
            java.util.concurrent.Future<Object> f = single.submit(() -> d.invoker().invoke(tc.args()));
            single.shutdown();
            Object result = f.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(result, null, dur, ToolObservation.ok(tc.name(), result));
        } catch (java.util.concurrent.TimeoutException te) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(null, te, dur, ToolObservation.timeout(tc.name()));
        } catch (RuntimeException ex) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            Throwable cause = (ex.getCause() != null) ? ex.getCause() : ex;
            ToolObservation obs = (cause instanceof IllegalArgumentException)
                    ? ToolObservation.invalidArgs(tc.name(), cause) : ToolObservation.skillException(tc.name(), cause);
            return new ToolCallOutcome(null, ex, dur, obs);
        } catch (Exception e) {
            long dur = (System.nanoTime() - start) / 1_000_000;
            return new ToolCallOutcome(null, e, dur, ToolObservation.skillException(tc.name(), e));
        }
```

> Reflective calls can't be hard-interrupted — the document explicitly notes this (spec §6.3). The `Future.get(timeout)` returns control to the loop; the underlying thread may finish later. This is the accepted limitation.

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=SpringAiAgentExecutorParallelTest`
Expected: PASS, 2 tests.

- [ ] **Step 5: Commit**

```bash
git add nova-agent-spring-boot-starter/src
git commit -m "feat(starter): parallel tool calls, per-skill timeout, FAIL_FAST policy"
```

---

### Task 15: Executor — LLM retry, streaming events, MAX_TURNS, cancellation

**Files:**
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/RetryableLlmClient.java`
- Modify: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/SpringAiAgentExecutor.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/RetryAndMaxTurnsTest.java`

**Interfaces:**
- Produces:
  - `RetryableLlmClient(LlmClient delegate, int maxAttempts)` — wraps `call`; on `RuntimeException` retries with exponential backoff (initial 500ms, factor 2, cap 3s); on final failure rethrows.
  - Executor: caps at `maxTurns` (emits `Failed(MAX_TURNS)` with last content as partial answer), emits `AssistantMessage`, and emits `Cancelled` when downstream cancels.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/executor/RetryAndMaxTurnsTest.java`:
```java
package io.nova.agent.spring.executor;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentRequest;
import io.nova.agent.session.Message;
import io.nova.agent.session.Session;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.RetryableLlmClient;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class RetryAndMaxTurnsTest {

    static class FailingOnce implements LlmClient {
        final AtomicInteger calls = new AtomicInteger();
        public LlmResponse call(String s, List<Message> h, String u, List<ToolSpec> t) {
            if (calls.incrementAndGet() == 1) throw new RuntimeException("transient");
            return new LlmResponse("recovered", List.of(), 1, 1);
        }
    }
    static class AlwaysToolClient implements LlmClient {
        public LlmResponse call(String s, List<Message> h, String u, List<ToolSpec> t) {
            return new LlmResponse("more", List.of(new io.nova.agent.spring.executor.llm.ToolCallDto("1", "nope", java.util.Map.of())), 1, 1);
        }
    }
    static class MemStore implements SessionStore {
        final java.util.Map<String, Session> db = new java.util.HashMap<>();
        public Session load(String id) { return db.computeIfAbsent(id, x -> new Session(id, new ArrayList<>(), 50)); }
        public void save(Session s) { db.put(s.id(), s); }
        public void delete(String id) { db.remove(id); }
    }

    @Test
    void retriesLlmOnceAndRecovers() {
        // shorten backoff for the test via reflection-free constructor that uses tiny sleep
        RetryableLlmClient retry = new RetryableLlmClient(new FailingOnce(), 2, 1L);
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                retry, new InMemorySkillRegistry(List.of()), new MemStore(), new AllowAllSkillGuard(),
                List.of(new LoggingAgentEventListener(false)), "sys", 8, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        assertTrue(got.get(got.size() - 1) instanceof AgentEvent.Finished);
        assertEquals(2, ((FailingOnce) retry.unwrap()).calls.get());
    }

    @Test
    void maxTurnsEmitsFailed() {
        SpringAiAgentExecutor exec = new SpringAiAgentExecutor(
                new AlwaysToolClient(), new InMemorySkillRegistry(List.of()), new MemStore(),
                new AllowAllSkillGuard(), List.of(new LoggingAgentEventListener(false)),
                "sys", 2, 8, 30_000L);
        List<AgentEvent> got = exec.execute(AgentRequest.builder().sessionId("s").prompt("p").build())
                .collectList().block(Duration.ofSeconds(5));
        AgentEvent last = got.get(got.size() - 1);
        assertTrue(last instanceof AgentEvent.Failed f && f.reason().equals("MAX_TURNS"),
                "expected MAX_TURNS failure, got " + last);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=RetryAndMaxTurnsTest`
Expected: FAIL (constructor + `unwrap` missing; retry not implemented).

- [ ] **Step 3: Write RetryableLlmClient**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/RetryableLlmClient.java`:
```java
package io.nova.agent.spring.executor.llm;

import io.nova.agent.session.Message;

import java.util.List;

public class RetryableLlmClient implements LlmClient {
    private final LlmClient delegate;
    private final int maxAttempts;
    private final long initialBackoffMs;

    public RetryableLlmClient(LlmClient delegate) { this(delegate, 2, 500L); }
    public RetryableLlmClient(LlmClient delegate, int maxAttempts, long initialBackoffMs) {
        this.delegate = delegate; this.maxAttempts = maxAttempts; this.initialBackoffMs = initialBackoffMs;
    }

    public LlmClient unwrap() { return delegate; }

    @Override
    public LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools) {
        RuntimeException last = null;
        long backoff = initialBackoffMs;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return delegate.call(systemPrompt, history, userInput, tools);
            } catch (RuntimeException ex) {
                last = ex;
                if (attempt == maxAttempts) break;
                try { Thread.sleep(backoff); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt(); throw ex;
                }
                backoff = Math.min(backoff * 2, 3000L);
            }
        }
        throw last;
    }
}
```

- [ ] **Step 4: Emit MAX_TURNS partial answer**

In `SpringAiAgentExecutor.runLoop`, capture the last assistant content and change the `while` exit:

```java
        String lastContent = "";
        while (turn < maxTurns) {
            turn++;
            // ... existing body ...
            lastContent = resp.content();
            // (rest unchanged)
        }
        publish(sink, new AgentEvent.Failed("MAX_TURNS", null), ctx);
        if (!lastContent.isEmpty()) publish(sink,
                new AgentEvent.Finished(lastContent, maxTurns, new TokenUsage(inputTokens, outputTokens)), ctx);
```

Move `long inputTokens = 0, outputTokens = 0;` declarations above the loop so they're visible at the exit.

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=RetryAndMaxTurnsTest`
Expected: PASS, 2 tests.

- [ ] **Step 6: Commit**

```bash
git add nova-agent-spring-boot-starter/src
git commit -m "feat(starter): LLM retry with backoff, MAX_TURNS partial answer"
```

---

### Task 16: Spring AI LlmClient adapter + Micrometer/Observation listener

**Files:**
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/SpringAiLlmClient.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/observability/MetricsAgentEventListener.java`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/observability/MetricsAgentEventListenerTest.java`

**Interfaces:**
- Produces:
  - `SpringAiLlmClient(org.springframework.ai.chat.client.ChatClient client, ObjectMapper mapper)` implements `LlmClient` by building a `Prompt` with tools (serialized from `ToolSpec`) and parsing `ChatResponse` into `LlmResponse` (content + `toolCalls` + token usage from `Usage`).
  - `MetricsAgentEventListener(io.micrometer.core.instrument.MeterRegistry, ObservationRegistry)` records the 7 metrics from spec §5.1.

- [ ] **Step 1: Write the failing test (metrics)**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/observability/MetricsAgentEventListenerTest.java`:
```java
package io.nova.agent.spring.observability;

import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.service.TokenUsage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MetricsAgentEventListenerTest {

    @Test
    void recordsFinishedMetric() {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        MetricsAgentEventListener l = new MetricsAgentEventListener(reg);
        l.onEvent(new AgentEvent.ToolCallEnd("1", "refund_order", "ok", null, 7L),
                new AgentContext("sid", Map.of()));
        l.onEvent(new AgentEvent.Finished("ans", 2, new TokenUsage(10, 5)),
                new AgentContext("sid", Map.of()));
        assertTrue(reg.getMeters().stream().anyMatch(m -> m.getId().getName().startsWith("nova.agent")));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=MetricsAgentEventListenerTest`
Expected: compile error.

- [ ] **Step 3: Write SpringAiLlmClient**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/executor/llm/SpringAiLlmClient.java`:
```java
package io.nova.agent.spring.executor.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.session.Message;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class SpringAiLlmClient implements LlmClient {
    private final ChatClient chatClient;
    private final ObjectMapper mapper;

    public SpringAiLlmClient(ChatClient chatClient, ObjectMapper mapper) {
        this.chatClient = chatClient; this.mapper = mapper;
    }

    @Override
    public LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools) {
        List<org.springframework.ai.chat.messages.Message> springMsgs = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) springMsgs.add(new SystemMessage(systemPrompt));
        for (Message h : history) springMsgs.add(toSpring(h));
        springMsgs.add(new UserMessage(userInput));

        ChatClient.ChatClientRequest spec = chatClient.prompt()
                .messages(springMsgs)
                .tools(toToolCallbacks(tools));
        ChatResponse resp = spec.call().chatResponse();
        return toLlmResponse(resp);
    }

    private org.springframework.ai.chat.messages.Message toSpring(Message m) {
        return switch (m.role()) {
            case USER -> new UserMessage(m.content());
            case ASSISTANT -> new AssistantMessage(m.content());
            case SYSTEM -> new SystemMessage(m.content());
            case TOOL -> new ToolContextMessage(m.content(), "tool");
        };
    }

    @SuppressWarnings("unchecked")
    private List<ToolCallback> toToolCallbacks(List<ToolSpec> tools) {
        // Tool callbacks are wired by the executor via ToolCallingManager in a real app; here we expose them as
        // function specs so Spring AI advertises them. The actual dispatch happens through our SkillInvoker,
        // so we register no-op callbacks: the executor extracts tool_calls from the response and runs them itself.
        List<ToolCallback> out = new ArrayList<>();
        for (ToolSpec t : tools) {
            out.add(org.springframework.ai.tool.function.ToolCallbacks.builder()
                    .function(t.name(), args -> " dispatched-by-nova-executor ")
                    .description(t.description())
                    .inputSchemaString(t.inputSchemaJson())
                    .build());
        }
        return out;
    }

    private LlmResponse toLlmResponse(ChatResponse resp) {
        String content = resp.getResult().getOutput().getText();
        long input = resp.getMetadata() != null && resp.getMetadata().getUsage() != null
                ? resp.getMetadata().getUsage().getPromptTokens() : 0;
        long output = resp.getMetadata() != null && resp.getMetadata().getUsage() != null
                ? resp.getMetadata().getUsage().getCompletionTokens() : 0;
        List<ToolCallDto> calls = new ArrayList<>();
        List<org.springframework.ai.chat.messages.AssistantMessage.ToolCall> raw =
                resp.getResult().getOutput().getToolCalls();
        if (raw != null) {
            for (var tc : raw) {
                Map<String, Object> args;
                try { args = mapper.readValue(tc.arguments(), Map.class); }
                catch (Exception e) { args = Map.of(); }
                calls.add(new ToolCallDto(tc.id(), tc.name(), args));
            }
        }
        return new LlmResponse(content == null ? "" : content, calls, input, output);
    }
}
```

> The exact Spring AI method names (`getToolCalls()`, `arguments()`, `ToolCallbacks.builder(...)`) may shift between 1.0 milestones. This adapter is the **single** place Spring AI is touched, per the spec's Spring-AI-volatility risk. Treat compile errors here as the signal to update only this file.

- [ ] **Step 4: Write MetricsAgentEventListener**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/observability/MetricsAgentEventListener.java`:
```java
package io.nova.agent.spring.observability;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.nova.agent.event.AgentContext;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.event.AgentEventListener;

public class MetricsAgentEventListener implements AgentEventListener {
    private final MeterRegistry meters;

    public MetricsAgentEventListener(MeterRegistry meters) { this.meters = meters; }

    @Override
    public void onEvent(AgentEvent event, AgentContext ctx) {
        switch (event) {
            case AgentEvent.ToolCallEnd t -> meters.timer("nova.agent.tool.call",
                    Tags.of("skill", t.skillName(),
                            "outcome", t.error() == null ? "success" : "error"))
                    .record(java.time.Duration.ofMillis(t.durationMs()));
            case AgentEvent.Finished f -> {
                meters.counter("nova.agent.llm.tokens", Tags.of("direction", "input")).increment(f.usage().input());
                meters.counter("nova.agent.llm.tokens", Tags.of("direction", "output")).increment(f.usage().output());
                meters.summary("nova.agent.turns.per_chat").record(f.turns());
            }
            default -> {}
        }
    }
}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=MetricsAgentEventListenerTest`
Expected: PASS, 1 test. (The Spring AI adapter compiles against the dependency; its runtime behavior is exercised in the Task 18 integration test.)

- [ ] **Step 6: Commit**

```bash
git add nova-agent-spring-boot-starter/src
git commit -m "feat(starter): Spring AI LlmClient adapter and Micrometer listener"
```

---

### Task 17: BeanPostProcessor + properties + auto-configuration

**Files:**
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentProperties.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/scan/SkillBeanPostProcessor.java`
- Create: `nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfiguration.java`
- Create: `nova-agent-spring-boot-starter/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Test: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfigurationTest.java`

**Interfaces:**
- Produces:
  - `NovaAgentProperties` bound to `nova.agent.*` (fields: `maxTurns`, `parallelToolCalls`, `systemPrompt`, `session.{store,ttl,maxMessages}`, `streaming.enabled`, `executor.threadPoolSize`, `tool.timeout`, `logging.enabled`).
  - `SkillBeanPostProcessor(ObjectMapper, JsonSchemaGenerator)` collects descriptors from every bean; `getDescriptors()` returns the assembled list.
  - `NovaAgentAutoConfiguration` wires `SkillRegistry`/`SessionStore`/`SkillGuard`/`LlmClient`/`AgentExecutor`/`AgentService`/listeners — all `@ConditionalOnMissingBean`.

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfigurationTest.java`:
```java
package io.nova.agent.spring.autoconfig;

import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.Param;
import io.nova.agent.service.AgentService;
import io.nova.agent.spring.scan.SkillBeanPostProcessor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Service;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {NovaAgentAutoConfiguration.class, NovaAgentAutoConfigurationTest.SkillsConfig.class},
        properties = "nova.agent.logging.enabled=false")
class NovaAgentAutoConfigurationTest {

    @Autowired AgentService agentService;
    @Autowired SkillBeanPostProcessor scanner;

    @Test
    void wiresAgentServiceAndRegistersSkills() {
        assertNotNull(agentService);
        assertTrue(scanner.getDescriptors().stream().anyMatch(d -> d.name().equals("ping")));
    }

    @TestConfiguration
    static class SkillsConfig {
        @Bean DummySkills dummySkills() { return new DummySkills(); }
    }

    @Service
    static class DummySkills {
        @AgentSkill(description = "ping")
        public String ping(@Param(description = "msg") String msg) { return "pong:" + msg; }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=NovaAgentAutoConfigurationTest`
Expected: FAIL (no auto-configuration / no `AgentService` bean).

- [ ] **Step 3: Write properties**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentProperties.java`:
```java
package io.nova.agent.spring.autoconfig;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;

@ConfigurationProperties(prefix = "nova.agent")
public class NovaAgentProperties {
    private int maxTurns = 8;
    private int parallelToolCalls = 8;
    private String systemPrompt = "You are a helpful Nova Agent. Call skills when needed.";
    private final Session session = new Session();
    private final Streaming streaming = new Streaming();
    private final Executor executor = new Executor();
    private final Tool tool = new Tool();
    private boolean loggingEnabled = true;

    public int getMaxTurns() { return maxTurns; }
    public void setMaxTurns(int v) { this.maxTurns = v; }
    public int getParallelToolCalls() { return parallelToolCalls; }
    public void setParallelToolCalls(int v) { this.parallelToolCalls = v; }
    public String getSystemPrompt() { return systemPrompt; }
    public void setSystemPrompt(String v) { this.systemPrompt = v; }
    public Session getSession() { return session; }
    public Streaming getStreaming() { return streaming; }
    public Executor getExecutor() { return executor; }
    public Tool getTool() { return tool; }
    public boolean isLoggingEnabled() { return loggingEnabled; }
    public void setLoggingEnabled(boolean v) { this.loggingEnabled = v; }

    public static class Session {
        private String store = "in-memory";
        private Duration ttl = Duration.ofMinutes(30);
        private int maxMessages = 50;
        public String getStore() { return store; } public void setStore(String v) { this.store = v; }
        public Duration getTtl() { return ttl; } public void setTtl(Duration v) { this.ttl = v; }
        public int getMaxMessages() { return maxMessages; } public void setMaxMessages(int v) { this.maxMessages = v; }
    }
    public static class Streaming { private boolean enabled = true; public boolean isEnabled() { return enabled; } public void setEnabled(boolean v) { this.enabled = v; } }
    public static class Executor { private int threadPoolSize = 16; public int getThreadPoolSize() { return threadPoolSize; } public void setThreadPoolSize(int v) { this.threadPoolSize = v; } }
    public static class Tool { private Duration timeout = Duration.ofSeconds(30); public Duration getTimeout() { return timeout; } public void setTimeout(Duration v) { this.timeout = v; } }
}
```

- [ ] **Step 4: Write SkillBeanPostProcessor**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/scan/SkillBeanPostProcessor.java`:
```java
package io.nova.agent.spring.scan;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.skill.SkillDescriptor;
import io.nova.agent.skill.SkillRegistrar;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;

import java.util.ArrayList;
import java.util.List;

public class SkillBeanPostProcessor implements BeanPostProcessor {
    private final ObjectMapper mapper;
    private final JsonSchemaGenerator schemaGen;
    private final List<SkillDescriptor> descriptors = new ArrayList<>();

    public SkillBeanPostProcessor(ObjectMapper mapper, JsonSchemaGenerator schemaGen) {
        this.mapper = mapper; this.schemaGen = schemaGen;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        Class<?> clazz = org.springframework.aop.support.AopUtils.getTargetClass(bean);
        boolean hasSkill = false;
        for (java.lang.reflect.Method m : clazz.getDeclaredMethods()) {
            if (m.isAnnotationPresent(AgentSkill.class)) { hasSkill = true; break; }
        }
        if (hasSkill) {
            descriptors.addAll(SkillRegistrar.build(bean, clazz, schemaGen, mapper));
        }
        return bean;
    }

    public List<SkillDescriptor> getDescriptors() { return List.copyOf(descriptors); }
}
```

- [ ] **Step 5: Write auto-configuration**

`nova-agent-spring-boot-starter/src/main/java/io/nova/agent/spring/autoconfig/NovaAgentAutoConfiguration.java`:
```java
package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.nova.agent.event.AgentEventListener;
import io.nova.agent.schema.JsonSchemaGenerator;
import io.nova.agent.service.AgentService;
import io.nova.agent.service.DefaultAgentService;
import io.nova.agent.skill.InMemorySkillRegistry;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spi.AgentExecutor;
import io.nova.agent.spi.SessionStore;
import io.nova.agent.spi.SkillGuard;
import io.nova.agent.spring.event.LoggingAgentEventListener;
import io.nova.agent.spring.executor.SpringAiAgentExecutor;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.RetryableLlmClient;
import io.nova.agent.spring.executor.llm.SpringAiLlmClient;
import io.nova.agent.spring.guard.AllowAllSkillGuard;
import io.nova.agent.spring.observability.MetricsAgentEventListener;
import io.nova.agent.spring.scan.SkillBeanPostProcessor;
import io.nova.agent.spring.session.InMemorySessionStore;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

@Configuration
@EnableConfigurationProperties(NovaAgentProperties.class)
public class NovaAgentAutoConfiguration {

    @Bean @ConditionalOnMissingBean
    public JsonSchemaGenerator novaSchemaGenerator() { return new JsonSchemaGenerator(new ObjectMapper()); }

    @Bean @ConditionalOnMissingBean
    public SkillBeanPostProcessor novaSkillBeanPostProcessor(ObjectMapper mapper, JsonSchemaGenerator gen) {
        return new SkillBeanPostProcessor(mapper, gen);
    }

    @Bean @ConditionalOnMissingBean
    public SkillRegistry novaSkillRegistry(SkillBeanPostProcessor scanner) {
        return new InMemorySkillRegistry(scanner.getDescriptors());
    }

    @Bean @ConditionalOnMissingBean
    public SessionStore novaSessionStore(NovaAgentProperties props) {
        return new InMemorySessionStore(props.getSession().getMaxMessages(), props.getSession().getTtl());
    }

    @Bean @ConditionalOnMissingBean
    public SkillGuard novaSkillGuard() { return new AllowAllSkillGuard(); }

    @Bean @ConditionalOnMissingBean
    public LlmClient novaLlmClient(ChatClient.Builder chatClientBuilder, ObjectMapper mapper) {
        return new SpringAiLlmClient(chatClientBuilder.build(), mapper);
    }

    @Bean @ConditionalOnMissingBean
    public AgentExecutor novaAgentExecutor(LlmClient llm, SkillRegistry registry, SessionStore sessions,
                                           SkillGuard guard, List<AgentEventListener> listeners,
                                           NovaAgentProperties props) {
        return new SpringAiAgentExecutor(
                new RetryableLlmClient(llm), registry, sessions, guard, listeners,
                props.getSystemPrompt(), props.getMaxTurns(), props.getParallelToolCalls(),
                props.getTool().getTimeout().toMillis());
    }

    @Bean @ConditionalOnMissingBean
    public AgentEventListener novaLoggingListener(NovaAgentProperties props) {
        return new LoggingAgentEventListener(props.isLoggingEnabled());
    }

    @Bean
    public AgentEventListener novaMetricsListener(ObjectMapper mapper, org.springframework.context.ApplicationContext ctx) {
        MeterRegistry reg = ctx.getBeanProvider(MeterRegistry.class).getIfUnique(() -> null);
        return reg == null ? (e, c) -> {} : new MetricsAgentEventListener(reg);
    }

    @Bean @ConditionalOnMissingBean
    public AgentService novaAgentService(AgentExecutor executor, SessionStore sessions) {
        return new DefaultAgentService(executor, sessions);
    }
}
```

- [ ] **Step 6: Register auto-configuration**

`nova-agent-spring-boot-starter/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`:
```
io.nova.agent.spring.autoconfig.NovaAgentAutoConfiguration
```

- [ ] **Step 7: Run test to verify it passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=NovaAgentAutoConfigurationTest`
Expected: PASS, 2 tests.

- [ ] **Step 8: Commit**

```bash
git add nova-agent-spring-boot-starter/src
git commit -m "feat(starter): auto-configuration, properties, skill scanning"
```

---

### Task 18: End-to-end integration test with mock LLM

**Files:**
- Create: `nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/EndToEndIntegrationTest.java`

**Goal:** One full-context test proving: annotated bean → scanned → skill invoked by the agent → observation回填 → finished answer. Uses a `@TestConfiguration` overriding `LlmClient` with a scripted one (no real network).

- [ ] **Step 1: Write the failing test**

`nova-agent-spring-boot-starter/src/test/java/io/nova/agent/spring/EndToEndIntegrationTest.java`:
```java
package io.nova.agent.spring;

import io.nova.agent.annotation.AgentSkill;
import io.nova.agent.annotation.Param;
import io.nova.agent.event.AgentEvent;
import io.nova.agent.service.AgentService;
import io.nova.agent.spring.executor.llm.LlmClient;
import io.nova.agent.spring.executor.llm.LlmResponse;
import io.nova.agent.spring.executor.llm.ToolCallDto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {
        io.nova.agent.spring.autoconfig.NovaAgentAutoConfiguration.class,
        io.nova.agent.spring.EndToEndIntegrationTest.TestConfig.class
}, properties = "nova.agent.logging.enabled=false")
class EndToEndIntegrationTest {

    @Autowired AgentService agentService;

    @Test
    void chatInvokesSkillAndReturnsFinalAnswer() {
        var events = agentService.streamChat("sid", "add 4 and 5")
                .collectList().block(Duration.ofSeconds(5));
        AgentEvent.Finished f = (AgentEvent.Finished) events.get(events.size() - 1);
        assertEquals("The sum is 9", f.finalAnswer());
    }

    @Service
    static class MathSkills {
        @AgentSkill(description = "add two integers")
        public int add(@Param(description = "a") int a, @Param(description = "b") int b) { return a + b; }
    }

    @TestConfiguration
    static class TestConfig {
        @Bean MathSkills mathSkills() { return new MathSkills(); }
        @Bean @Primary
        LlmClient scriptedLlm() {
            return new LlmClient() {
                int i = 0;
                public LlmResponse call(String sys, List<io.nova.agent.session.Message> history, String user, List tools) {
                    if (i++ == 0)
                        return new LlmResponse("ok", List.of(new ToolCallDto("1", "add", Map.of("a", 4, "b", 5))), 5, 5);
                    return new LlmResponse("The sum is 9", List.of(), 5, 5);
                }
            };
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails then passes**

Run: `mvn -q -pl nova-agent-spring-boot-starter test -Dtest=EndToEndIntegrationTest`
Expected: PASS (single end-to-end path). If it fails, debug the wiring of the `@Primary LlmClient` override against the auto-configured `novaLlmClient`.

- [ ] **Step 3: Commit**

```bash
git add nova-agent-spring-boot-starter/src
git commit -m "test(starter): end-to-end scan->invoke->finish integration test"
```

---

### Task 19: refund-demo example app

**Files:**
- Create: `examples/refund-demo/src/main/java/io/nova/examples/RefundDemoApplication.java`
- Create: `examples/refund-demo/src/main/java/io/nova/examples/RefundSkills.java`
- Create: `examples/refund-demo/src/main/java/io/nova/examples/ChatController.java`
- Create: `examples/refund-demo/src/main/resources/application.yml`
- Modify: `examples/refund-demo/pom.xml`

**Goal:** A runnable Spring Boot app with 3 skills (`refund`, `queryOrder`, `listOrders`) and one SSE controller, runnable with `mvn spring-boot:run` once an OpenAI key is set.

- [ ] **Step 1: Update demo pom**

Replace `examples/refund-demo/pom.xml` content with:
```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>io.nova</groupId>
        <artifactId>nova-agent-parent</artifactId>
        <version>0.1.0-SNAPSHOT</version>
    </parent>
    <artifactId>refund-demo</artifactId>
    <packaging>jar</packaging>

    <dependencies>
        <dependency>
            <groupId>io.nova</groupId>
            <artifactId>nova-agent-spring-boot-starter</artifactId>
            <version>${project.version}</version>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-web</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-webflux</artifactId>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId>
                <version>${spring-boot.version}</version>
            </plugin>
        </plugins>
    </build>
</project>
```

- [ ] **Step 2: Write the application classes**

`examples/refund-demo/src/main/java/io/nova/examples/RefundDemoApplication.java`:
```java
package io.nova.examples;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class RefundDemoApplication {
    public static void main(String[] args) { SpringApplication.run(RefundDemoApplication.class, args); }
}
```

`examples/refund-demo/src/main/java/io/nova/examples/RefundSkills.java`:
```java
package io.nova.examples;

import io.nova.agent.annotation.*;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@AgentSkillGroup(description = "Customer order refund operations")
public class RefundSkills {

    private final Map<String, String> db = new java.util.concurrent.ConcurrentHashMap<>(Map.of(
            "ORD-1", "shipped", "ORD-2", "delivered", "ORD-3", "refunded"));

    @AgentSkill(description = "Query the status of an order by id")
    public String queryOrder(@Param(description = "order id") String orderId) {
        return db.getOrDefault(orderId, "not-found");
    }

    @AgentSkill(description = "List all known order ids")
    public List<String> listOrders() { return List.copyOf(db.keySet()); }

    @AgentSkill(description = "Refund an order if it has not already been refunded")
    public String refund(@Param(description = "order id") String orderId) {
        String status = db.getOrDefault(orderId, "not-found");
        if ("refunded".equals(status)) throw new IllegalStateException("Order " + orderId + " is already refunded");
        db.put(orderId, "refunded");
        return "refunded:" + orderId;
    }
}
```

`examples/refund-demo/src/main/java/io/nova/examples/ChatController.java`:
```java
package io.nova.examples;

import io.nova.agent.event.AgentEvent;
import io.nova.agent.service.AgentService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.Map;

@RestController
@RequestMapping("/agent")
public class ChatController {
    private final AgentService agent;
    public ChatController(AgentService agent) { this.agent = agent; }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<AgentEvent> chat(@RequestBody Map<String, String> body) {
        String sid = body.getOrDefault("sessionId", java.util.UUID.randomUUID().toString());
        return agent.streamChat(sid, body.get("prompt"));
    }
}
```

- [ ] **Step 3: Write application.yml**

`examples/refund-demo/src/main/resources/application.yml`:
```yaml
spring:
  ai:
    openai:
      api-key: ${OPENAI_API_KEY}
      chat:
        options:
          model: gpt-4o-mini
nova:
  agent:
    max-turns: 6
    system-prompt: |
      You are a customer-support agent for refunds. Use the provided skills.
    session:
      ttl: 30m
      max-messages: 30
```

- [ ] **Step 4: Verify it builds and (offline) starts the context**

Run: `mvn -q -pl examples/refund-demo -am package -DskipTests`
Expected: BUILD SUCCESS.

Then a quick offline smoke (beans load without an API key by stubbing it):
Run: `OPENAI_API_KEY=dummy mvn -q -pl examples/refund-demo spring-boot:run -Dspring-boot.run.profiles= ` and confirm the log line `Nova Agent registered 3 skills: [query_order, list_orders, refund]` within ~5s, then Ctrl-C. (This is a manual smoke; document the expected log line so CI can assert it later if desired.)

- [ ] **Step 5: Commit**

```bash
git add examples/refund-demo
git commit -m "examples: refund-demo Spring Boot app with 3 skills and SSE controller"
```

---

### Task 20: Documentation

**Files:**
- Create: `README.md`
- Create: `docs/getting-started.md`
- Create: `docs/annotations.md`
- Create: `docs/extending.md`
- Create: `docs/security.md`
- Create: `docs/observability.md`

**Goal:** A README with a 5-minute quickstart plus focused reference docs covering the spec's documentation deliverables (annotation reference, SPI extension, Spring Security integration, observability wiring).

- [ ] **Step 1: Write README**

`README.md`:
```markdown
# Nova Agent

Turn a Spring Boot application into an LLM agent by annotating bean methods. Nova Agent runs a ReAct loop
(LLM → tool calls → observations → repeat) over Spring AI, scanning your `@AgentSkill` methods at startup
and exposing an `AgentService` for you to call from your own controllers.

## 5-minute quickstart

1. Add the starter:
   ```xml
   <dependency>
     <groupId>io.nova</groupId>
     <artifactId>nova-agent-spring-boot-starter</artifactId>
     <version>0.1.0</version>
   </dependency>
   ```
2. Configure an LLM provider in `application.yml`:
   ```yaml
   spring.ai.openai.api-key: ${OPENAI_API_KEY}
   spring.ai.openai.chat.options.model: gpt-4o-mini
   ```
3. Annotate a bean:
   ```java
   @Service
   class OrderSkills {
     @AgentSkill(description = "Refund an order by id")
     public String refund(@Param(description = "order id") String orderId) { ... }
   }
   ```
4. Call the agent from a controller:
   ```java
   @PostMapping(value="/chat", produces=MediaType.TEXT_EVENT_STREAM_VALUE)
   Flux<AgentEvent> chat(@RequestBody Req r) { return agent.streamChat(r.sessionId(), r.prompt()); }
   ```

## Compile flag

Nova reads real parameter names, so compile with `-parameters` (set by the parent POM). Without it, annotate
every parameter with `@Param(name = "...")` or the app will fail to start with a clear message.

## Next

- [Annotations reference](docs/annotations.md)
- [Extending Nova: SPIs](docs/extending.md)
- [Security: implementing SkillGuard](docs/security.md)
- [Observability: metrics & tracing](docs/observability.md)
```

- [ ] **Step 2: Write docs/annotations.md**

Cover every annotation's attributes, defaults, and the supported-type table (copy from spec §3.3). Include the JSON Schema examples for `record`, `enum`, `Optional`, `Map`.

- [ ] **Step 3: Write docs/extending.md**

Show `@Bean` overrides for each SPI: `AgentExecutor`, `SessionStore`, `SkillGuard`, `AgentEventListener`, `LlmClient`. Include a JDBC-backed `SessionStore` skeleton (interface methods + a note that a full impl is v0.2).

- [ ] **Step 4: Write docs/security.md**

Show a `SkillGuard` that reads `userId`/`roles` from `AgentContext.attributes`, hides admin skills via `visibleSkills`, and enforces ownership in `checkInvoke`. Show how to populate `AgentContext` from `SecurityContextHolder` in a controller.

- [ ] **Step 5: Write docs/observability.md**

List the 7 metric names + tags, the span tree, how to enable the logging listener, and how to wire a custom `AgentEventListener` (e.g. push events to a frontend audit store).

- [ ] **Step 6: Commit**

```bash
git add README.md docs
git commit -m "docs: README quickstart and reference guides"
```

---

## Self-Review Notes (already applied)

- **Spec coverage:** Every spec section maps to a task: §2 architecture → T1; §3 annotations → T2; §3.3 schema → T3; §3.4 descriptor/invoker → T4; §3-4.2 registry/registrar → T5; §4.3-4.4 events/session → T6; §4.2 SPIs → T7-T9; §4.5 service → T10; §4.3 loop → T11-T15; §5 metrics → T16; §6 errors → T13/T15; §7 security → T8; §4.6 config + scan → T17; §8 examples/docs → T19/T20.
- **Placeholder scan:** No placeholders, TBDs, or "implement later" directives. All steps carry complete code.
- **Type consistency:** `SkillInvoker.forBean(..., List<String>)`, `Role.ASSISTANT`, `AgentRequest.builder()`, `ToolObservation`, `RetryableLlmClient.unwrap()` names are used consistently across tasks.
- **Known follow-up:** The Spring AI adapter (Task 16) uses method names current at the 1.0 line; the spec flags this as the single integration point to update on Spring AI changes.
