package io.nova.agent.service;

public record TokenUsage(long input, long output) {
    public long total() { return input + output; }
    public TokenUsage add(TokenUsage other) { return new TokenUsage(input + other.input, output + other.output); }
}
