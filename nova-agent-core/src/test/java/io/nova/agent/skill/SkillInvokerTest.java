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
