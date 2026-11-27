package com.agentfun.api;

/** Decides whether a tool call may run. */
@FunctionalInterface
public interface ToolApprover {

    /**
     * Return true to run the tool, false to refuse it (the model is told the user said no).
     * Called on the agent's worker thread; the agent waits for the answer.
     */
    boolean approve(String toolName, String inputJson);
}
