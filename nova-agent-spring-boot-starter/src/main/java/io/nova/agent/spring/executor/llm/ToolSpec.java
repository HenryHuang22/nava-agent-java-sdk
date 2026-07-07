package io.nova.agent.spring.executor.llm;

public record ToolSpec(String name, String description, String inputSchemaJson) {}
