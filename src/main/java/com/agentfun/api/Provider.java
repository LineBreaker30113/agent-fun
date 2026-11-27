package com.agentfun.api;

import java.util.List;

/**
 * Where an agent's model runs. All three accept the Anthropic message format, so the same
 * agent code talks to each of them; only the address, the key and a few settings differ.
 */
public enum Provider {

    /** Claude models from Anthropic. Needs API credits. */
    ANTHROPIC("Anthropic (Claude)",
            List.of("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5", "claude-fable-5-2"),
            List.of(Effort.values()), Effort.MEDIUM, Effort.MAX),

    /** Kimi models from Moonshot AI. Needs Kimi credits. Effort has only three levels there. */
    KIMI("Kimi (Moonshot)",
            List.of("kimi-k3.1-pro", "kimi-k3.1-pro-highspeed", "kimi-k3"),
            List.of(Effort.LOW, Effort.HIGH, Effort.MAX), Effort.HIGH, Effort.MAX),

    /** A model on this computer, served by Ollama. Free; no key. No effort setting. */
    LOCAL("Local (Ollama)",
            List.of("qwen3:8b"),
            List.of(), null, null);

    private final String displayName;
    private final List<String> models;
    private final List<Effort> efforts;
    private final Effort agentEffort;
    private final Effort optimizerEffort;

    Provider(String displayName, List<String> models, List<Effort> efforts, Effort agentEffort, Effort optimizerEffort) {
        this.displayName = displayName;
        this.models = models;
        this.efforts = efforts;
        this.agentEffort = agentEffort;
        this.optimizerEffort = optimizerEffort;
    }

    public String displayName() {
        return displayName;
    }

    /** Suggested model ids. Any other id the provider knows works too. */
    public List<String> models() {
        return models;
    }

    public String defaultModel() {
        return models.get(0);
    }

    /** The effort levels this provider accepts; empty when it has no effort setting. */
    public List<Effort> efforts() {
        return efforts;
    }

    public boolean hasEffort() {
        return !efforts.isEmpty();
    }

    /** The starting effort for each agent; null when the provider has no effort setting. */
    public Effort defaultEffort(Role role) {
        return role == Role.AGENT ? agentEffort : optimizerEffort;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
