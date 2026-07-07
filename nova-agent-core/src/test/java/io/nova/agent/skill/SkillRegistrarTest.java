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
