package io.nova.agent.spring.executor.llm;

import io.nova.agent.session.Message;

import java.util.List;

public class RetryableLlmClient implements LlmClient {
    private final LlmClient delegate;
    private final int maxAttempts;
    private final long initialBackoffMs;

    public RetryableLlmClient(LlmClient delegate) { this(delegate, 2, 500L); }
    public RetryableLlmClient(LlmClient delegate, int maxAttempts) { this(delegate, maxAttempts, 500L); }

    public RetryableLlmClient(LlmClient delegate, int maxAttempts, long initialBackoffMs) {
        this.delegate = delegate;
        this.maxAttempts = maxAttempts;
        this.initialBackoffMs = initialBackoffMs;
    }

    public LlmClient unwrap() { return delegate; }

    @Override
    public LlmResponse call(String systemPrompt, List<Message> history, String userInput, List<ToolSpec> tools) {
        RuntimeException last = null;
        long backoff = initialBackoffMs;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return delegate.call(systemPrompt, history, userInput, tools);
            } catch (RuntimeException ex) {
                last = ex;
                if (attempt == maxAttempts) break;
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ex;
                }
                backoff = Math.min(backoff * 2, 3000L);
            }
        }
        throw last;
    }
}
