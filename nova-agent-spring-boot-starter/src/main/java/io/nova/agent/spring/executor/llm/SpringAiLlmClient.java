package io.nova.agent.spring.executor.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nova.agent.session.Message;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Adapter that maps our {@link LlmClient} SPI onto Spring AI's {@link ChatClient}. This is the
 * <em>single</em> point of contact with Spring AI: per the spec's Spring-AI volatility rule, any
 * upstream API drift should only touch this file.
 *
 * <p>Tool callbacks registered here are placeholders. The executor extracts tool calls from the
 * assistant response and dispatches them itself through {@code SkillInvoker}; the ChatClient's
 * callback mechanism is not used at runtime — callbacks only advertise tool specs to the model.
 */
public class SpringAiLlmClient implements LlmClient {

    private final ChatClient chatClient;
    private final ObjectMapper mapper;

    public SpringAiLlmClient(ChatClient chatClient, ObjectMapper mapper) {
        this.chatClient = chatClient;
        this.mapper = mapper;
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

        ChatClient.ChatClientRequestSpec spec = chatClient.prompt()
                .messages(springMsgs)
                .toolCallbacks(toToolCallbacks(tools));
        // Note: We intentionally do NOT add a ToolCallingAdvisor to the ChatClient chain.
        // In Spring AI 2.0.0, tool execution is driven by the advisor chain — without it,
        // ChatClient returns the raw model response (including tool_calls) without invoking
        // the no-op callbacks. Our executor extracts tool_calls and dispatches via SkillInvoker.
        ChatResponse resp = spec.call().chatResponse();
        return toLlmResponse(resp);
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
        // Register no-op function callbacks: the executor extracts tool_calls from the response and
        // runs them itself through SkillInvoker. These callbacks only advertise tool specs to the model.
        List<ToolCallback> out = new ArrayList<>();
        if (tools == null) return out;
        for (ToolSpec t : tools) {
            java.util.function.Function<String, String> noop = args -> " dispatched-by-nova-executor ";
            out.add(FunctionToolCallback.builder(t.name(), noop)
                    .description(t.description())
                    .inputSchema(t.inputSchemaJson())
                    .inputType(String.class)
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
