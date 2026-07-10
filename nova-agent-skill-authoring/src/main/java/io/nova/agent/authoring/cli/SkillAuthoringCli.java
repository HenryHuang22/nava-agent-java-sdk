package io.nova.agent.authoring.cli;

import io.nova.agent.authoring.AuthoringCore;
import io.nova.agent.authoring.DefaultAuthoringCore;
import io.nova.agent.authoring.DefaultFileSystemStorage;
import io.nova.agent.pack.*;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.executor.llm.LlmClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.Callable;

/**
 * Entrypoint: {@code java -jar nova-agent-skill-authoring.jar <subcommand>}.
 * Bootstraps a minimal Spring context (via {@link BootstrapApp}) so that a {@link LlmClient} bean
 * is available exactly as it would be in a real runtime — the CLI is a Spring Boot application
 * itself, so user's ai config (model, endpoint, api key) is picked up from the usual
 * {@code application.yml}/env vars. All non-CLI logic lives in {@link CliRunner}.
 */
@Command(name = "nova skill", mixinStandardHelpOptions = true, version = "0.1",
        subcommands = { SkillAuthoringCli.NewCommand.class,
                        SkillAuthoringCli.ListCommand.class,
                        SkillAuthoringCli.ValidateCommand.class,
                        SkillAuthoringCli.LintCommand.class })
public class SkillAuthoringCli implements Runnable {

    @Override public void run() { CommandLine.usage(this, System.out); }

    public static void main(String[] args) {
        try (ConfigurableApplicationContext ctx = SpringApplication.run(BootstrapApp.class, args)) {
            int rc = new CommandLine(new SkillAuthoringCli())
                    .setExecutionStrategy(pr -> {
                        // Inject deps into every parsed subcommand in the chain before RunLast fires.
                        for (CommandLine cl : pr.asCommandLineList()) {
                            Object cmd = cl.getCommand();
                            if (cmd instanceof NeedsCore nc) nc.inject(ctx);
                        }
                        return new CommandLine.RunLast().execute(pr);
                    })
                    .execute(args);
            System.exit(rc);
        }
    }

    @SpringBootApplication
    public static class BootstrapApp {}

    interface NeedsCore { void inject(ConfigurableApplicationContext ctx); }

    @Command(name = "new", description = "Interactively draft a new skill pack.")
    public static class NewCommand implements Callable<Integer>, NeedsCore {
        @Option(names = "--dir", description = "Target directory (default: src/main/resources/META-INF/skills)")
        Path dir = Path.of("src/main/resources/META-INF/skills");

        @Parameters(arity = "0..1", description = "Initial intent; prompted if omitted.")
        String intent;

        private AuthoringCore core;

        @Override public void inject(ConfigurableApplicationContext ctx) {
            LlmClient llm = ctx.getBean(LlmClient.class);
            SkillRegistry reg = ctx.getBean(SkillRegistry.class);
            this.core = new DefaultAuthoringCore(llm, reg, new SkillManifestParser(), new SkillPackValidator());
        }

        @Override public Integer call() throws Exception {
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            PrintWriter out = new PrintWriter(System.out, true, StandardCharsets.UTF_8);
            String initial = intent;
            if (initial == null || initial.isBlank()) {
                out.print("> 你想造一个什么 skill？简单描述一下场景：\n< ");
                out.flush();
                initial = in.readLine();
            }
            return new CliRunner(in, out, core, new DefaultFileSystemStorage(dir)).runNew(initial);
        }
    }

    @Command(name = "list", description = "List discovered skill packs.")
    public static class ListCommand implements Callable<Integer>, NeedsCore {
        @Option(names = "--dir", description = "Directory to scan; if omitted, uses nova.agent.skills.paths from the runtime config.")
        Path dir;

        protected SkillPackLoader loader;

        @Override public void inject(ConfigurableApplicationContext ctx) {
            SkillRegistry reg = ctx.getBean(SkillRegistry.class);
            java.util.List<String> paths = dir != null
                    ? java.util.List.of("file:" + dir.toAbsolutePath())
                    : ctx.getBean(io.nova.agent.spring.autoconfig.NovaAgentProperties.class).getSkills().getPaths();
            this.loader = new SkillPackLoader(paths, new SkillManifestParser(), new SkillPackValidator(), reg);
        }

        @Override public Integer call() {
            for (SkillPack p : loader.loadAll()) {
                System.out.println(p.manifest().name() + " — " + p.manifest().description() + "  [" + p.source() + "]");
            }
            return 0;
        }
    }

    @Command(name = "validate", description = "Validate a single SKILL.md file.")
    public static class ValidateCommand implements Callable<Integer>, NeedsCore {
        @Parameters(index = "0", description = "Path to SKILL.md")
        Path file;

        private SkillRegistry reg;

        @Override public void inject(ConfigurableApplicationContext ctx) { this.reg = ctx.getBean(SkillRegistry.class); }

        @Override public Integer call() throws Exception {
            String content = java.nio.file.Files.readString(file);
            SkillPack pack = new SkillManifestParser().parse(content, java.util.Map.of(), file.toUri());
            new SkillPackValidator().validate(pack, reg);
            System.out.println("valid: " + pack.manifest().name());
            return 0;
        }
    }

    @Command(name = "lint", description = "Validate all skill packs under configured paths.")
    public static class LintCommand extends ListCommand {
        @Override public Integer call() {
            // Loader.loadAll() already runs validation; a non-zero return means an exception surfaced.
            int count = 0;
            for (SkillPack ignored : loader.loadAll()) count++;
            System.out.println(count + " skill pack(s), all valid");
            return 0;
        }
    }
}
