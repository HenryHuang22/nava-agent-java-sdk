package io.nova.agent.spring.pack;

import io.nova.agent.pack.SkillPack;
import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.session.Session;

import java.util.Map;

/**
 * Builds the per-turn system prompt: {@code base + [indexBlock] + [activeSkillManuals]}.
 * The index block advertises every pack in the registry (2 lines per pack — the first
 * combines {@code name} and {@code description} as {@code - <name> — <description>}, the
 * second is {@code   when: <whenToUse>}). The manual block wraps each active pack's body
 * plus its references files in a delimited {@code <active-skill name="…">…</active-skill>}
 * envelope so the model can clearly attribute instructions to a specific skill.
 */
public class SkillPromptAssembler {

    private final SkillPackRegistry packs;

    public SkillPromptAssembler(SkillPackRegistry packs) {
        this.packs = packs;
    }

    public String assemble(String basePrompt, Session session) {
        StringBuilder sb = new StringBuilder(basePrompt == null ? "" : basePrompt);
        appendIndex(sb);
        appendActiveManuals(sb, session);
        return sb.toString();
    }

    private void appendIndex(StringBuilder sb) {
        var all = packs.all();
        if (all.isEmpty()) return;
        sb.append("\n\nAvailable Skills — call load_skill(name) to fetch the full manual before acting:\n");
        for (SkillPack p : all) {
            sb.append("- ").append(p.manifest().name())
              .append(" — ").append(p.manifest().description()).append('\n')
              .append("  when: ").append(p.manifest().whenToUse()).append('\n');
        }
    }

    private void appendActiveManuals(StringBuilder sb, Session session) {
        for (String name : session.activeSkills()) {
            packs.find(name).ifPresent(p -> {
                sb.append("\n<active-skill name=\"").append(p.manifest().name()).append("\">\n");
                sb.append(p.body());
                if (!p.references().isEmpty()) {
                    sb.append("\n## references\n");
                    for (Map.Entry<String, String> e : p.references().entrySet()) {
                        sb.append("### ").append(e.getKey()).append('\n')
                          .append(e.getValue()).append('\n');
                    }
                }
                sb.append("\n</active-skill>\n");
            });
        }
    }
}
