package com.agentfun.api;

import java.time.Instant;

/**
 * One conversation as the sidebar lists it.
 *
 * @param provider where the conversation is held; it continues there when opened
 * @param model    the Agent's model in its latest turn
 * @param turns    how many messages you have sent in it
 */
public record ConversationInfo(String id, String title, Provider provider, String model,
                               Instant created, Instant updated, int turns) {
}
