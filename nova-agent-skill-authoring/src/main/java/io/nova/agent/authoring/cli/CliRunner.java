package io.nova.agent.authoring.cli;

import io.nova.agent.authoring.*;
import io.nova.agent.pack.SkillManifestException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;

/**
 * UI-agnostic runner for the interactive {@code new} wizard. Isolated from picocli so it can be
 * unit-tested with in-memory streams and later reused by non-CLI frontends. The loop shape:
 * <pre>{@code
 *   1. Ask for initial intent (constructor arg).
 *   2. LLM draft.
 *   3. Show; prompt: accept | discard | <feedback>
 *      - accept → validate → (issues → re-loop with validation feedback) → save → exit 0
 *      - discard → exit 0 without saving
 *      - anything else → revise(feedback) → back to step 3
 * }</pre>
 */
public class CliRunner {

    private final BufferedReader in;
    private final PrintWriter out;
    private final AuthoringCore core;
    private final SkillPackStorage storage;

    public CliRunner(BufferedReader in, PrintWriter out, AuthoringCore core, SkillPackStorage storage) {
        this.in = in; this.out = out; this.core = core; this.storage = storage;
    }

    public int runNew(String initialIntent) throws IOException {
        Draft draft = core.draft(initialIntent, new DraftOptions(null));
        while (true) {
            printDraft(draft);
            out.println("\n[accept | discard | <feedback>]");
            out.flush();
            String line = in.readLine();
            if (line == null) return 0;
            line = line.trim();
            if (line.equalsIgnoreCase("discard")) {
                out.println("Discarded, nothing written.");
                return 0;
            }
            if (line.equalsIgnoreCase("accept")) {
                ValidationReport r = core.validate(draft);
                if (!r.valid()) {
                    out.println("Draft is not valid:");
                    for (String issue : r.issues()) out.println("  - " + issue);
                    out.println("Please describe how to fix, or type 'discard'.");
                    out.flush();
                    continue;
                }
                Path saved;
                try {
                    saved = core.save(draft, storage, new SaveOptions(false));
                } catch (java.nio.file.FileAlreadyExistsException fae) {
                    out.println("Skill pack '" + draft.frontmatter().name() + "' already exists. Overwrite? (y/N)");
                    out.flush();
                    String ans = in.readLine();
                    if (ans == null || !ans.trim().equalsIgnoreCase("y")) {
                        out.println("Not overwritten.");
                        continue;
                    }
                    saved = core.save(draft, storage, new SaveOptions(true));
                }
                out.println("✓ saved to " + saved);
                return 0;
            }
            // Anything else is a natural-language revision request.
            try {
                draft = core.revise(draft, line);
            } catch (SkillManifestException e) {
                out.println("LLM revision produced an unparseable SKILL.md: " + e.getMessage());
                out.println("You can try again with different wording, or 'discard'.");
            }
        }
    }

    private void printDraft(Draft draft) {
        out.println("---");
        out.println("name: " + safe(draft.frontmatter().name()));
        out.println("description: " + safe(draft.frontmatter().description()));
        out.println("when-to-use: " + safe(draft.frontmatter().whenToUse()));
        List<String> uses = draft.frontmatter().uses();
        if (uses != null && !uses.isEmpty()) out.println("uses: [" + String.join(", ", uses) + "]");
        out.println("---");
        out.println(draft.body());
    }

    private static String safe(String s) { return s == null ? "" : s; }
}
