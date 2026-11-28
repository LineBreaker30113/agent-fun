package com.agentfun.ui;

import com.agentfun.api.Role;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Every event received this session, each tagged with the conversation it belongs to, plus
 * what the Agent page decided to show: which kinds appear as headers in its chat, which count
 * as steps on the User page, and whether the latest step shows under the User page chat.
 * Nothing is thrown away when a kind is hidden, so ticking it again brings its earlier events
 * back. Swing thread only.
 */
final class EventLog {

    /**
     * @param id             unique within the session (0 until stored)
     * @param bubble         for your messages and the answers: the text the chat shows; otherwise null
     * @param outcome        for answers: done, stopped, error, ...; otherwise empty
     * @param stepSymbol     how the Steps column marks it: ✓ done, ✗ failed, ⊘ denied, → asked, • noted
     * @param stepLabel      its short line in the Steps column, e.g. "get_current_time" or "Answer"
     * @param pairKey        the same for an event that starts something and the one that finishes it
     *                       (a tool call and its result share the tool-use id); empty for other events
     * @param conversationId set when stored
     */
    record Row(long id, LocalTime time, Role role, int step, EventKind kind, String summary, String detail,
               String bubble, String outcome, String stepSymbol, String stepLabel, String pairKey,
               String conversationId) {

        /** The full content: the detail, or the summary when there is no more to it. */
        String content() {
            return detail.isEmpty() ? summary : detail;
        }
    }

    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final List<Row> rows = new ArrayList<>();
    private final EnumSet<EventKind> shownKinds = EnumSet.noneOf(EventKind.class);
    private final EnumSet<EventKind> stepKinds = EnumSet.noneOf(EventKind.class);
    private final EnumSet<Role> shownRoles = EnumSet.allOf(Role.class);
    private boolean lastStepInChat = true;
    private long nextId = 1;

    EventLog() {
        for (EventKind kind : EventKind.values()) {
            if (kind.shownByDefault()) {
                shownKinds.add(kind);
            }
            if (kind.stepByDefault()) {
                stepKinds.add(kind);
            }
        }
    }

    /** Stores an event as part of a conversation and returns the stored row. */
    Row add(Row row, String conversationId) {
        Row stored = new Row(nextId++, row.time(), row.role(), row.step(), row.kind(), row.summary(), row.detail(),
                row.bubble(), row.outcome(), row.stepSymbol(), row.stepLabel(), row.pairKey(), conversationId);
        rows.add(stored);
        return stored;
    }

    /** This session's events of one conversation, oldest first. */
    List<Row> rowsFor(String conversationId) {
        return rows.stream().filter(row -> row.conversationId().equals(conversationId)).toList();
    }

    // ---- Headers in the Agent page chat ----

    /** Whether the "Show events" filter lets this event's header show. */
    boolean isShown(Row row) {
        return shownKinds.contains(row.kind()) && shownRoles.contains(row.role());
    }

    boolean isKindShown(EventKind kind) {
        return shownKinds.contains(kind);
    }

    void setKindShown(EventKind kind, boolean shown) {
        set(shownKinds, kind, shown);
    }

    void showOnly(Set<EventKind> kinds) {
        shownKinds.clear();
        shownKinds.addAll(kinds);
    }

    void setRoleShown(Role role, boolean shown) {
        if (shown) {
            shownRoles.add(role);
        } else {
            shownRoles.remove(role);
        }
    }

    // ---- Steps on the User page ----

    boolean isStep(Row row) {
        return stepKinds.contains(row.kind());
    }

    boolean isStepKind(EventKind kind) {
        return stepKinds.contains(kind);
    }

    void setStepKind(EventKind kind, boolean step) {
        set(stepKinds, kind, step);
    }

    void stepsOnly(Set<EventKind> kinds) {
        stepKinds.clear();
        stepKinds.addAll(kinds);
    }

    /** Whether the User page chat shows the latest step's content while the agent works. */
    boolean isLastStepInChat() {
        return lastStepInChat;
    }

    void setLastStepInChat(boolean shown) {
        lastStepInChat = shown;
    }

    private static void set(EnumSet<EventKind> set, EventKind kind, boolean on) {
        if (on) {
            set.add(kind);
        } else {
            set.remove(kind);
        }
    }
}
