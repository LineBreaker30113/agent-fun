package com.agentfun.api;

import java.time.Instant;

/**
 * One message in a conversation as a person reads it: your message, the agent's answer, or
 * the Conversation Optimizer's rewrite of it.
 *
 * @param outcome empty for your messages; for answers: done, stopped, error, max_steps, ...
 */
public record ChatEntry(Speaker speaker, String text, String outcome, Instant time) {

    public enum Speaker {
        YOU, AGENT, OPTIMIZER
    }
}
