package com.agentfun.api;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The control side of the barrier: everything a front end (window, console, test) can tell
 * the two agents to do. Settings changed while a task runs apply from the next request on.
 */
public interface AgentControl extends AutoCloseable {

    /**
     * Gives the agent a task, in the background. When the agent finishes normally and the
     * optimizer is on, the Conversation Optimizer then rewrites the agent's final answer.
     * The future completes when both are done.
     *
     * @throws IllegalStateException when a task is already running
     */
    CompletableFuture<Void> submit(String task);

    /** Stops the running task as soon as possible. Does nothing when idle. */
    void stop();

    boolean isRunning();

    // ---- Conversations. All of these throw IllegalStateException while a task runs. ----

    /**
     * Starts a new, empty conversation for the Agent on its current provider and returns its
     * id. Earlier conversations stay in the list. A conversation is saved once it has a message.
     */
    String newConversation();

    /** All conversations, most recently used first. */
    List<ConversationInfo> conversations();

    ConversationInfo currentConversation();

    /** The current conversation as a chat: your messages and both agents' answers. */
    List<ChatEntry> transcript();

    /**
     * Every listener call made while the agents worked in a conversation, oldest first,
     * including those from earlier runs of the app (they are saved with the conversation).
     * Replay them to show a reopened conversation's events and steps again.
     */
    List<RecordedEvent> recordedEvents(String conversationId);

    /**
     * Continues an earlier conversation. The Agent moves to the provider and model the
     * conversation was held on.
     *
     * @throws IllegalArgumentException when that provider's key file is missing or unsafe
     */
    void openConversation(String id);

    void renameConversation(String id, String title);

    /**
     * Deletes a conversation and its saved file. If it is the current one, the most recent
     * other conversation opens, or a new one starts.
     */
    void deleteConversation(String id);

    /** Registers a receiver for all data of one agent. */
    void addListener(Role role, AgentListener listener);

    Provider provider(Role role);

    /**
     * Moves one agent to another provider and resets its model and effort to that provider's
     * defaults. Moving the Agent also starts a new conversation (unless the current one is
     * still empty), because a conversation can't be carried from one provider to another.
     *
     * @throws IllegalStateException    when a task is running
     * @throws IllegalArgumentException when the provider's key file is missing or unsafe;
     *                                  the message says how to fix it
     */
    void setProvider(Role role, Provider provider);

    String model(Role role);

    void setModel(Role role, String model);

    /** Null when the agent's provider has no effort setting. */
    Effort effort(Role role);

    /** @throws IllegalArgumentException when the agent's provider doesn't offer this level */
    void setEffort(Role role, Effort effort);

    boolean isOptimizerEnabled();

    void setOptimizerEnabled(boolean enabled);

    /** The most requests the agent may send for one task. */
    int maxSteps();

    void setMaxSteps(int maxSteps);

    /** Asked before every tool call. {@code null} lets tools run without asking. */
    void setToolApprover(ToolApprover approver);

    /** Stops everything and releases the connection. */
    @Override
    void close();
}
