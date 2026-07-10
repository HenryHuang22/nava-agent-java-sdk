package io.nova.agent.authoring.cli;

import io.nova.agent.authoring.AuthoringCore;
import io.nova.agent.authoring.DefaultAuthoringCore;
import io.nova.agent.authoring.DefaultFileSystemStorage;
import io.nova.agent.pack.*;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.autoconfig.NovaAgentProperties;
import io.nova.agent.spring.executor.llm.LlmClient;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/**
 * picocli command tree for the skill-authoring CLI: {@code nova-skill new|list|validate|lint}.
 *
 * <p><b>How it runs.</b> The CLI is <em>embedded</em> — it does not bootstrap its own Spring
 * context. It is driven by {@link io.nova.agent.authoring.spring.SkillAuthoringRunner} (a
 * {@code CommandLineRunner} registered via auto-configuration) from inside your Spring Boot
 * application, so it reuses your app's already-configured {@link LlmClient} (model, endpoint,
 * api key from {@code application.yml}), your already-registered {@code @AgentSkill} beans, and
 * the {@link SkillPackRegistry} built by the starter (which sees classpath packs in jars).
 * Invoke it with:
 * <pre>{@code
 *   mvn -pl your-app spring-boot:run \
 *     -Dspring-boot.run.arguments="--spring.main.web-application-type=none nova-skill new"
 * }</pre>
 * The {@code nova-skill} token routes to this CLI; everything after it is the subcommand + args.
 *
 * <p>All non-CLI logic (the interactive draft/revise/accept loop) lives in {@link CliRunner}.
 */
@Command(name = "nova-skill", mixinStandardHelpOptions = true, version = "0.1",
        subcommands = { SkillAuthoringCli.NewCommand.class,
                        SkillAuthoringCli.ListCommand.class,
                        SkillAuthoringCli.ValidateCommand.class,
                        SkillAuthoringCli.LintCommand.class })
public class SkillAuthoringCli implements Runnable {

    /** Dependencies the CLI needs, supplied by the embedding Spring context. */
    public record Deps(LlmClient llm, SkillRegistry registry, SkillPackRegistry packs,
                       NovaAgentProperties props) {}

    @Override public void run() { CommandLine.usage(this, System.out); }

    /**
     * Drive the CLI with already-resolved {@link Deps}. Returns the process exit code. Used by
     * {@link io.nova.agent.authoring.spring.SkillAuthoringRunner}; not a {@code main} method
     * because the CLI is embedded.
     */
    public static int execute(String[] args, Deps deps, BufferedReader in, PrintWriter out) {
        CommandLine cl = new CommandLine(new SkillAuthoringCli());
        for (CommandLine sub : cl.getSubcommands().values()) {
            if (sub.getCommand() instanceof Bound b) b.bind(deps, in, out);
        }
        return cl.execute(args);
    }

    /** Subcommands implement this so {@link #execute} can hand them their deps + streams. */
    interface Bound { void bind(Deps deps, BufferedReader in, PrintWriter out); }

    @Command(name = "new", description = "Interactively draft a new skill pack with the LLM.")
    public static class NewCommand implements Runnable, Bound {
        @Option(names = "--dir", description = "Target directory (default: src/main/resources/META-INF/skills)")
        Path dir = Path.of("src/main/resources/META-INF/skills");

        @Parameters(arity = "0..1", description = "Initial intent; prompted if omitted.")
        String intent;

        private Deps deps;
        private BufferedReader in;
        private PrintWriter out;

        @Override public void bind(Deps deps, BufferedReader in, PrintWriter out) {
            this.deps = deps; this.in = in; this.out = out;
        }

        @Override public void run() {
            AuthoringCore core = new DefaultAuthoringCore(
                    deps.llm(), deps.registry(), new SkillManifestParser(), new SkillPackValidator());
            String initial = intent;
            try {
                if (initial == null || initial.isBlank()) {
                    out.print("> 你想造一个什么 skill？简单描述一下场景：\n< ");
                    out.flush();
                    initial = in.readLine();
                }
                int rc = new CliRunner(in, out, core, new DefaultFileSystemStorage(dir)).runNew(initial);
                if (rc != 0) throw new CommandLine.ExecutionException(new CommandLine(this), "aborted");
            } catch (java.io.IOException e) {
                throw new CommandLine.ExecutionException(new CommandLine(this), "I/O error: " + e.getMessage(), e);
            }
        }
    }

    @Command(name = "list", description = "List discovered skill packs.")
    public static class ListCommand implements Runnable, Bound {
        @Option(names = "--dir", description = "Filesystem directory to scan; if omitted, lists packs from the runtime SkillPackRegistry (classpath + configured paths).")
        Path dir;

        protected Deps deps;
        protected PrintWriter out;

        @Override public void bind(Deps deps, BufferedReader in, PrintWriter out) {
            this.deps = deps; this.out = out;
        }

        protected Collection<SkillPack> packs() {
            if (dir != null) {
                return new SkillPackLoader(List.of("file:" + dir.toAbsolutePath()),
                        new SkillManifestParser(), new SkillPackValidator(), deps.registry()).loadAll();
            }
            return deps.packs().all();
        }

        @Override public void run() {
            for (SkillPack p : packs()) {
                out.println(p.manifest().name() + " — " + p.manifest().description() + "  [" + p.source() + "]");
            }
        }
    }

    @Command(name = "validate", description = "Validate a single SKILL.md file against the registered atomic skills.")
    public static class ValidateCommand implements Runnable, Bound {
        @Parameters(index = "0", description = "Path to SKILL.md")
        Path file;

        private Deps deps;
        private PrintWriter out;

        @Override public void bind(Deps deps, BufferedReader in, PrintWriter out) {
            this.deps = deps; this.out = out;
        }

        @Override public void run() {
            try {
                String content = java.nio.file.Files.readString(file);
                SkillPack pack = new SkillManifestParser().parse(content, java.util.Map.of(), file.toUri());
                new SkillPackValidator().validate(pack, deps.registry());
                out.println("valid: " + pack.manifest().name());
            } catch (java.io.IOException e) {
                throw new CommandLine.ExecutionException(new CommandLine(this), "read error: " + e.getMessage(), e);
            }
        }
    }

    @Command(name = "lint", description = "Validate all skill packs known to the runtime registry.")
    public static class LintCommand extends ListCommand {
        @Override public void run() {
            Collection<SkillPack> all = packs();
            SkillPackValidator v = new SkillPackValidator();
            for (SkillPack p : all) v.validate(p, deps.registry());
            out.println(all.size() + " skill pack(s), all valid");
        }
    }
}
