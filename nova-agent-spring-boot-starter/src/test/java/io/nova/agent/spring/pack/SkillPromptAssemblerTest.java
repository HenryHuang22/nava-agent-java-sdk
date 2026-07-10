package io.nova.agent.spring.pack;

import io.nova.agent.pack.*;
import io.nova.agent.session.Session;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SkillPromptAssemblerTest {

    private static SkillPack pack(String name, String desc, String when, String body) {
        return new SkillPack(new SkillManifest(name, desc, when, List.of(), List.of()),
                body, Map.of(), URI.create("test:draft"));
    }

    private static SkillPackRegistry registry(SkillPack... packs) {
        return new InMemorySkillPackRegistry(List.of(packs));
    }

    @Test
    void emitsIndexBlockWithAllPacks() {
        SkillPromptAssembler asm = new SkillPromptAssembler(registry(
                pack("refund-flow", "处理订单退款流程", "用户提到退款", "BODY"),
                pack("triage", "工单分类", "用户描述问题", "BODY2")));
        String out = asm.assemble("BASE", new Session("s", List.of(), 100));
        assertTrue(out.startsWith("BASE"));
        assertTrue(out.contains("Available Skills"));
        assertTrue(out.contains("refund-flow — 处理订单退款流程"));
        assertTrue(out.contains("when: 用户提到退款"));
        assertTrue(out.contains("triage — 工单分类"));
    }

    @Test
    void appendsActiveSkillManualsInOrder() {
        Session s = new Session("s", List.of(), 100);
        s.activateSkill("triage");
        s.activateSkill("refund-flow");
        SkillPromptAssembler asm = new SkillPromptAssembler(registry(
                pack("refund-flow", "d1", "w1", "REFUND_BODY"),
                pack("triage", "d2", "w2", "TRIAGE_BODY")));
        String out = asm.assemble("BASE", s);
        int idxTriage = out.indexOf("TRIAGE_BODY");
        int idxRefund = out.indexOf("REFUND_BODY");
        assertTrue(idxTriage >= 0 && idxRefund > idxTriage,
                "active skills should be injected in activation order");
        assertTrue(out.contains("<active-skill name=\"triage\">"));
        assertTrue(out.contains("<active-skill name=\"refund-flow\">"));
    }

    @Test
    void inlinesReferences() {
        SkillPack p = new SkillPack(new SkillManifest("r", "d", "w", List.of(), List.of()),
                "BODY", Map.of("policy.md", "POLICY_TEXT"), URI.create("test:draft"));
        Session s = new Session("s", List.of(), 100);
        s.activateSkill("r");
        SkillPromptAssembler asm = new SkillPromptAssembler(registry(p));
        String out = asm.assemble("BASE", s);
        assertTrue(out.contains("POLICY_TEXT"));
        assertTrue(out.contains("policy.md"));
    }

    @Test
    void indexBlockOmittedWhenNoPacks() {
        SkillPromptAssembler asm = new SkillPromptAssembler(registry());
        String out = asm.assemble("BASE", new Session("s", List.of(), 100));
        assertEquals("BASE", out);
    }
}
