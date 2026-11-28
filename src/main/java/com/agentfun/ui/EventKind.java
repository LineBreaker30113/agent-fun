package com.agentfun.ui;

import java.awt.Color;

/**
 * One kind per {@link com.agentfun.api.AgentListener} method. On the Agent page each kind has
 * two checkboxes: whether its events show as headers in the chat, and whether they count as
 * steps in the User page's Steps column. Task and Finished don't show as headers by default,
 * because the chat bubbles already show your messages and the answers.
 */
enum EventKind {
    //                                                  in chat  as step
    TASK("Task", "onTaskStarted",                        false,  false, Theme.PURPLE),
    STEP("Step", "onStepStarted",                        false,  false, Theme.COMMENT),
    REQUEST("Request JSON", "onRequestJson",             false,  false, Theme.COMMENT),
    HTTP("HTTP", "onHttpResponse",                       false,  false, Theme.COMMENT),
    RESPONSE("Response JSON", "onResponseJson",          false,  false, Theme.COMMENT),
    RESPONSE_INFO("Model and id", "onResponseInfo",      false,  false, Theme.COMMENT),
    THINKING("Thinking", "onThinking",                   true,   false, Theme.ORANGE),
    REDACTED_THINKING("Redacted thinking", "onRedactedThinking", false, false, Theme.ORANGE),
    TEXT("Text", "onText",                               true,   false, Theme.FOREGROUND),
    TOOL_CALL("Tool call", "onToolCall",                 true,   false, Theme.CYAN),
    TOOL_RESULT("Tool result", "onToolResult",           true,   true,  Theme.CYAN),
    TOOL_DENIED("Tool denied", "onToolDenied",           true,   false, Theme.RED),
    SERVER_BLOCK("Server tool block", "onServerBlock",   true,   true,  Theme.CYAN),
    UNKNOWN_BLOCK("Unknown block", "onUnknownBlock",     true,   false, Theme.RED),
    USAGE("Tokens", "onUsage",                           false,  false, Theme.COMMENT),
    STOP_REASON("Stop reason", "onStopReason",           false,  false, Theme.COMMENT),
    FINISHED("Finished", "onTaskFinished",               false,  true,  Theme.GREEN),
    ERROR("Error", "onError",                            true,   false, Theme.RED),
    CONVERSATION("Conversation", "onConversationOpened", true,   false, Theme.COMMENT);

    private final String label;
    private final String hook;
    private final boolean shownByDefault;
    private final boolean stepByDefault;
    private final Color color;

    EventKind(String label, String hook, boolean shownByDefault, boolean stepByDefault, Color color) {
        this.label = label;
        this.hook = hook;
        this.shownByDefault = shownByDefault;
        this.stepByDefault = stepByDefault;
        this.color = color;
    }

    String label() {
        return label;
    }

    /** The AgentListener method this kind comes from. */
    String hook() {
        return hook;
    }

    /** Shown as a header in the Agent page chat unless you change it. */
    boolean shownByDefault() {
        return shownByDefault;
    }

    /** Listed in the User page's Steps column unless you change it. */
    boolean stepByDefault() {
        return stepByDefault;
    }

    Color color() {
        return color;
    }

    /**
     * The kind of event that finishes what an event of this kind starts, or null: a task is
     * finished by Finished, a request by its response, a tool call by its result. Until then the
     * Steps column shows it as in progress.
     */
    EventKind finishedBy() {
        return switch (this) {
            case TASK -> FINISHED;
            case STEP -> RESPONSE;
            case TOOL_CALL -> TOOL_RESULT;
            default -> null;
        };
    }
}
