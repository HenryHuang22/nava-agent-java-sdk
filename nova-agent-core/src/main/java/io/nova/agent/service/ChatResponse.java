package io.nova.agent.service;

import java.util.List;

public record ChatResponse(String answer, int turns, List<ToolCallRecord> toolCalls, TokenUsage usage) {}
