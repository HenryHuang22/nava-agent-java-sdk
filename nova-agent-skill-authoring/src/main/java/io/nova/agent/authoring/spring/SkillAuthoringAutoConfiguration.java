package io.nova.agent.authoring.spring;

import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.skill.SkillRegistry;
import io.nova.agent.spring.autoconfig.NovaAgentProperties;
import io.nova.agent.spring.executor.llm.LlmClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Auto-registers the embedded skill-authoring CLI runner whenever this module is on the
 * classpath of a Nova-enabled application (i.e. an {@link LlmClient}, {@link SkillRegistry},
 * and {@link SkillPackRegistry} bean exist). The runner is a no-op unless the app is launched
 * with the {@code nova-skill} arg, so adding this dependency never disturbs normal application
 * startup.
 */
@AutoConfiguration
@ConditionalOnClass({LlmClient.class, SkillRegistry.class, SkillPackRegistry.class, NovaAgentProperties.class})
@ConditionalOnBean(LlmClient.class)
public class SkillAuthoringAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public SkillAuthoringRunner novaSkillAuthoringRunner(LlmClient llm, SkillRegistry registry,
                                                         SkillPackRegistry packs, NovaAgentProperties props) {
        return new SkillAuthoringRunner(llm, registry, packs, props);
    }
}
