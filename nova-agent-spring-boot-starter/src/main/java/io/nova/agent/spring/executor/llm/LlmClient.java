package io.nova.agent.spring.executor.llm;

import io.nova.agent.session.Message;

import java.util.List;

public interface LlmClient {
    LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools);
}
