package io.nova.agent.authoring.spring;

import io.nova.agent.authoring.cli.SkillAuthoringCli;
import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.autoconfig.NovaAgentProperties;
import io.nova.agent.spring.executor.llm.LlmClient;
import org.springframework.boot.CommandLineRunner;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Embeds the skill-authoring CLI into a Nova-enabled Spring Boot application. When the app is
 * launched with the literal token {@code nova-skill} among its args, this runner strips that
 * token and everything before it, hands the rest to {@link SkillAuthoringCli#execute}, and exits
 * the JVM with the CLI's exit code. When {@code nova-skill} is absent, the runner is a no-op and
 * the application boots normally.
 *
 * <p>Because the CLI reuses the embedding app's Spring context, the LLM client picks up the
 * app's {@code application.yml} (model, endpoint, api key), the {@link SkillRegistry} carries
 * the app's already-registered {@code @AgentSkill} beans, and the {@link SkillPackRegistry}
 * sees classpath packs — so {@code uses} validation and {@code list} run against real skills
 * and real packs.
 *
 * <p>Recommended invocation (note {@code web-application-type=none} so no web server starts just
 * to run a CLI command):
 * <pre>{@code
 *   mvn -pl your-app spring-boot:run \
 *     -Dspring-boot.run.arguments="--spring.main.web-application-type=none nova-skill new"
 * }</pre>
 */
public class SkillAuthoringRunner implements CommandLineRunner {

    /** The arg token that routes application startup into the authoring CLI. */
    public static final String TOKEN = "nova-skill";

    private final LlmClient llm;
    private final SkillRegistry registry;
    private final SkillPackRegistry packs;
    private final NovaAgentProperties props;

    public SkillAuthoringRunner(LlmClient llm, SkillRegistry registry,
                                SkillPackRegistry packs, NovaAgentProperties props) {
        this.llm = llm; this.registry = registry; this.packs = packs; this.props = props;
    }

    @Override
    public void run(String... args) {
        int idx = indexOfToken(args);
        if (idx < 0) return; // normal app boot — CLI not requested

        String[] cliArgs = Arrays.copyOfRange(args, idx + 1, args.length);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(System.out, true, StandardCharsets.UTF_8);
        int rc = dispatch(cliArgs, in, out);
        out.flush();
        System.exit(rc);
    }

    /**
     * Dispatch the CLI subcommand with the embedding context's deps. Returns the exit code
     * without calling {@code System.exit} — testable. The {@link #run} wrapper applies the exit.
     */
    public int dispatch(String[] cliArgs, BufferedReader in, PrintWriter out) {
        return SkillAuthoringCli.execute(cliArgs, new SkillAuthoringCli.Deps(llm, registry, packs, props), in, out);
    }

    private static int indexOfToken(String[] args) {
        if (args == null) return -1;
        for (int i = 0; i < args.length; i++) {
            if (TOKEN.equals(args[i])) return i;
        }
        return -1;
    }
}
