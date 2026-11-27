package com.agentfun.api;

/** The two agents. */
public enum Role {
    /** The agent that does the work and uses tools. */
    AGENT("Agent"),
    /** Rewrites the agent's final answer in fewer, clearer words. */
    OPTIMIZER("Conversation Optimizer");

    private final String displayName;

    Role(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
