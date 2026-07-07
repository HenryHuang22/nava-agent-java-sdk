package io.nova.agent.spring.executor.llm;

import java.util.List;

public record LlmResponse(String content, List<ToolCallDto> toolCalls, long inputTokens, long outputTokens) {
    public boolean wantsTools() { return toolCalls != null && !toolCalls.isEmpty(); }
}
