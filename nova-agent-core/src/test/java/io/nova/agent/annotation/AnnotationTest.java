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
