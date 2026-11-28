package com.agentfun.core;

import com.agentfun.api.ChatEntry;
import com.agentfun.api.ConversationInfo;
import com.agentfun.api.Provider;
import com.agentfun.api.RecordedEvent;
import com.anthropic.models.messages.MessageParam;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One conversation: what a person reads ({@link #transcript}) and what the model gets sent
 * ({@link #history}: every message, including tool calls, tool results and thinking blocks).
 * Guarded by the {@link AgentSystem} that owns it; the history is changed only by the
 * agent's worker thread while a task runs.
 */
final class Conversation {

    static final String DEFAULT_TITLE = "New conversation";

    final String id;
    final Instant created;
    String title;
    Provider provider;
    String model;
    Instant updated;
    final List<ChatEntry> transcript = new ArrayList<>();
    final List<MessageParam> history = new ArrayList<>();
    /** Every listener call while the agents worked here, so events and steps survive a restart. */
    final List<RecordedEvent> events = new ArrayList<>();

    Conversation(String id, String title, Provider provider, String model, Instant created, Instant updated) {
        this.id = id;
        this.title = title;
        this.provider = provider;
        this.model = model;
        this.created = created;
        this.updated = updated;
    }

    boolean isEmpty() {
        return transcript.isEmpty();
    }

    int turns() {
        return (int) transcript.stream().filter(entry -> entry.speaker() == ChatEntry.Speaker.YOU).count();
    }

    /** Names the conversation after its first message, unless it was renamed already. */
    void titleFrom(String firstMessage) {
        if (!DEFAULT_TITLE.equals(title)) {
            return;
        }
        String line = firstMessage.strip().lines().findFirst().orElse("").strip();
        title = line.length() <= 48 ? line : line.substring(0, 47).strip() + "…";
        if (title.isEmpty()) {
            title = DEFAULT_TITLE;
        }
    }

    ConversationInfo info() {
        return new ConversationInfo(id, title, provider, model, created, updated, turns());
    }
}
