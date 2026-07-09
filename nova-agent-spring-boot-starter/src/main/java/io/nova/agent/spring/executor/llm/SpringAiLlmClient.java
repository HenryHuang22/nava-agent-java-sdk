package io.nova.agent.spring.executor.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.session.Message;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionEligibilityChecker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Adapter that maps our {@link LlmClient} SPI onto Spring AI's {@link ChatClient}. This is the
 * <em>single</em> point of contact with Spring AI: per the spec's Spring-AI volatility rule, any
 * upstream API drift should only touch this file.
 *
 * <p><b>Tool execution ownership.</b> Spring AI 2.0 auto-registers a {@link ToolCallingAdvisor}
 * on every {@code ChatClient} call, which would invoke any tool callbacks itself and hide the
 * raw {@code tool_calls} from us. We defeat that by registering our <em>own</em>
 * {@code ToolCallingAdvisor} carrying a {@link #NEVER_EXECUTE never-execute eligibility checker}:
 * its presence short-circuits auto-registration, and the checker guarantees the advisor never
 * dispatches. The tool callbacks registered via {@code toolCallbacks(...)} are advertisement
 * only — they feed the model the tool name/description/schema. Our executor remains the sole
 * dispatcher (parallel calls, per-skill timeout, FAIL_FAST, SkillGuard) and reads
 * {@code tool_calls} straight off the response.
 */
public class SpringAiLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(SpringAiLlmClient.class);

    /** "I see tool calls in this response, but Nova's executor handles dispatch — do not execute." */
    private static final ToolExecutionEligibilityChecker NEVER_EXECUTE = resp -> Boolean.FALSE;

    private final ChatClient chatClient;
    private final ObjectMapper mapper;
    private final ToolCallingAdvisor handsOffAdvisor;

    public SpringAiLlmClient(ChatClient chatClient, ObjectMapper mapper) {
        this.chatClient = chatClient;
        this.mapper = mapper;
        // A default-configured manager that will NEVER be invoked (NEVER_EXECUTE sees to that),
        // but is required by the builder. Its presence also stops ChatClient's auto-registration
        // of its own ToolCallingAdvisor.
        this.handsOffAdvisor = ToolCallingAdvisor.builder()
                .toolCallingManager(DefaultToolCallingManager.builder().build())
                .toolExecutionEligibilityChecker(NEVER_EXECUTE)
                .build();
    }

    @Override
    public LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools) {
        List<org.springframework.ai.chat.messages.Message> springMsgs = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            springMsgs.add(new SystemMessage(systemPrompt));
        }
        for (Message h : history) {
            springMsgs.add(toSpring(h));
        }
        springMsgs.add(new UserMessage(userInput));

        logPrompt(systemPrompt, history, userInput, tools);

        ChatResponse resp = chatClient.prompt()
                .messages(springMsgs)
                .toolCallbacks(toToolCallbacks(tools))
                .advisors(handsOffAdvisor)
                .call()
                .chatResponse();
        return toLlmResponse(resp);
    }

    /**
     * Full prompt dump. INFO logs a compact summary; DEBUG dumps the whole thing verbatim so you
     * can see exactly what the LLM was fed (system + history + user + tool advertisements).
     */
    private void logPrompt(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools) {
        if (log.isInfoEnabled()) {
            log.info("LLM request: systemLen={} historyMsgs={} userLen={} tools={}",
                    systemPrompt == null ? 0 : systemPrompt.length(),
                    history == null ? 0 : history.size(),
                    userInput == null ? 0 : userInput.length(),
                    tools == null ? List.of() : tools.stream().map(ToolSpec::name).toList());
        }
        if (!log.isDebugEnabled()) return;

        StringBuilder sb = new StringBuilder("\n----- LLM prompt -----\n");
        sb.append("[system]\n").append(systemPrompt == null ? "" : systemPrompt).append('\n');
        if (history != null) {
            int i = 0;
            for (Message h : history) {
                sb.append('[').append(h.role().name().toLowerCase()).append(' ').append(i++).append("]\n")
                        .append(h.content() == null ? "" : h.content()).append('\n');
            }
        }
        sb.append("[user]\n").append(userInput == null ? "" : userInput).append('\n');
        if (tools != null && !tools.isEmpty()) {
            sb.append("[tools]\n").append(
                    tools.stream()
                            .map(t -> "- " + t.name() + ": " + t.description() + "\n  schema=" + t.inputSchemaJson())
                            .collect(Collectors.joining("\n")))
                    .append('\n');
        }
        sb.append("----------------------");
        log.debug("{}", sb);
    }

    private org.springframework.ai.chat.messages.Message toSpring(Message m) {
        return switch (m.role()) {
            case USER -> new UserMessage(m.content());
            case ASSISTANT -> new AssistantMessage(m.content());
            case SYSTEM -> new SystemMessage(m.content());
            case TOOL -> buildToolResponseMessage(m);
        };
    }

    private ToolResponseMessage buildToolResponseMessage(Message m) {
        // Our executor stores tool observations in the ASSISTANT message's toolResults list, not as
        // Message(role=TOOL). If a TOOL role ever appears in history we translate best-effort into a
        // ToolResponseMessage carrying a single unnamed response so Spring AI accepts it.
        List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>();
        if (m.toolResults() != null && !m.toolResults().isEmpty()) {
            for (Message.ToolObservation o : m.toolResults()) {
                responses.add(new ToolResponseMessage.ToolResponse(o.toolCallId(), o.skillName(), o.content()));
            }
        } else {
            responses.add(new ToolResponseMessage.ToolResponse("unknown", "tool", m.content()));
        }
        return ToolResponseMessage.builder().responses(responses).build();
    }

    private List<ToolCallback> toToolCallbacks(List<ToolSpec> tools) {
        // Advertisement-only callbacks: NEVER_EXECUTE ensures these are never invoked, so the
        // inputType/function body are irrelevant at runtime. Map.class is the defensively-correct
        // shape matching an object input schema, in case Spring AI ever validates it eagerly.
        List<ToolCallback> out = new ArrayList<>();
        if (tools == null) return out;
        for (ToolSpec t : tools) {
            java.util.function.Function<Map<String, Object>, String> noop = args -> "dispatched-by-nova-executor";
            out.add(FunctionToolCallback.builder(t.name(), noop)
                    .description(t.description())
                    .inputSchema(t.inputSchemaJson())
                    .inputType(Map.class)
                    .build());
        }
        return out;
    }

    private LlmResponse toLlmResponse(ChatResponse resp) {
        Generation gen = resp.getResult();
        AssistantMessage output = gen != null ? gen.getOutput() : null;
        String content = output != null ? output.getText() : "";
        if (content == null) content = "";

        ChatResponseMetadata md = resp.getMetadata();
        Usage usage = md != null ? md.getUsage() : null;
        long input = usage != null && usage.getPromptTokens() != null ? usage.getPromptTokens() : 0L;
        long outputTokens = usage != null && usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0L;

        List<ToolCallDto> calls = new ArrayList<>();
        if (output != null && output.getToolCalls() != null) {
            for (AssistantMessage.ToolCall tc : output.getToolCalls()) {
                Map<String, Object> args;
                try {
                    args = mapper.readValue(tc.arguments(), Map.class);
                } catch (Exception e) {
                    args = Map.of();
                }
                calls.add(new ToolCallDto(tc.id(), tc.name(), args));
            }
        }
        return new LlmResponse(content, calls, input, outputTokens);
    }
}
