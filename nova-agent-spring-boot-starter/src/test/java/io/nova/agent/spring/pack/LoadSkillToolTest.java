package io.nova.agent.spring.pack;

import io.nova.agent.pack.*;
import io.nova.agent.session.Session;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LoadSkillToolTest {

    private static SkillPackRegistry registry(String... names) {
        List<SkillPack> ps = new java.util.ArrayList<>();
        for (String n : names) ps.add(new SkillPack(new SkillManifest(n, "d", "w", List.of(), List.of()), "b", Map.of(), URI.create("test:draft")));
        return new InMemorySkillPackRegistry(ps);
    }

    @Test
    void descriptorHasCorrectNameAndSchema() {
        LoadSkillTool tool = new LoadSkillTool(registry("a"));
        assertEquals("load_skill", tool.descriptor().name());
        String schema = tool.descriptor().inputSchema().toString();
        assertTrue(schema.contains("name"));
    }

    @Test
    void activatesSkillOnFirstCall() {
        Session s = new Session("s", List.of(), 100);
        LoadSkillTool tool = new LoadSkillTool(registry("refund-flow"));
        String result = tool.invoke("refund-flow", s);
        assertTrue(result.toLowerCase().contains("activated"));
        assertEquals(List.of("refund-flow"), s.activeSkills());
    }

    @Test
    void reportsAlreadyActiveOnRepeatCall() {
        Session s = new Session("s", List.of(), 100);
        LoadSkillTool tool = new LoadSkillTool(registry("refund-flow"));
        tool.invoke("refund-flow", s);
        String result = tool.invoke("refund-flow", s);
        assertTrue(result.toLowerCase().contains("already"));
    }

    @Test
    void reportsNotFound() {
        Session s = new Session("s", List.of(), 100);
        LoadSkillTool tool = new LoadSkillTool(registry("a"));
        String result = tool.invoke("nope", s);
        assertTrue(result.toLowerCase().contains("not found"));
    }
}
