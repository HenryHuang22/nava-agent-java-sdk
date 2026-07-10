package io.nova.agent.authoring;

import java.util.List;

public record ValidationReport(boolean valid, List<String> issues) {}
