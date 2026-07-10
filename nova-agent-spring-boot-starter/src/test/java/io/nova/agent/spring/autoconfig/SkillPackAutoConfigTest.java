package io.nova.agent.spring.autoconfig;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.pack.SkillPackRegistry;
import io.nova.agent.spring.pack.LoadSkillTool;
import io.nova.agent.spring.pack.SkillPromptAssembler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.annotation.DirtiesContext;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext
class SkillPackAutoConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NovaAgentAutoConfiguration.class))
            .withUserConfiguration(ChatClientTestConfig.class);

    @Test
    void registersPackBeans(@TempDir Path tmp) throws Exception {
        Path dir = tmp.resolve("hello");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"),
                "---\nname: hello\ndescription: d\nwhen-to-use: w\n---\nBODY\n");
        runner.withPropertyValues(
                "nova.agent.skills.paths=file:" + tmp.toAbsolutePath())
              .run(ctx -> {
                  assertThat(ctx).hasSingleBean(SkillPackRegistry.class);
                  assertThat(ctx).hasSingleBean(LoadSkillTool.class);
                  assertThat(ctx).hasSingleBean(SkillPromptAssembler.class);
                  SkillPackRegistry packs = ctx.getBean(SkillPackRegistry.class);
                  assertThat(packs.find("hello")).isPresent();
              });
    }

    @Configuration
    static class ChatClientTestConfig {
        @Bean
        ObjectMapper objectMapper() { return new ObjectMapper(); }

        @Bean
        ChatClient.Builder chatClientBuilder() {
            ChatClient.Builder builder = Mockito.mock(ChatClient.Builder.class);
            ChatClient client = Mockito.mock(ChatClient.class);
            Mockito.when(builder.build()).thenReturn(client);
            return builder;
        }
    }
}
