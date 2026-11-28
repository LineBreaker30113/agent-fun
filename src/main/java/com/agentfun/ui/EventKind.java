package com.agentfun.ui;

import java.awt.Color;

/** One kind per {@link com.agentfun.api.AgentListener} method, each with its own "Show" checkbox. */
enum EventKind {
    TASK("Task", "onTaskStarted", true, Colors.PURPLE),
    STEP("Step", "onStepStarted", false, Colors.GRAY),
    REQUEST("Request JSON", "onRequestJson", false, Colors.GRAY),
    HTTP("HTTP", "onHttpResponse", false, Colors.GRAY),
    RESPONSE("Response JSON", "onResponseJson", false, Colors.GRAY),
    RESPONSE_INFO("Model and id", "onResponseInfo", false, Colors.GRAY),
    THINKING("Thinking", "onThinking", true, Colors.AMBER),
    REDACTED_THINKING("Redacted thinking", "onRedactedThinking", false, Colors.AMBER),
    TEXT("Text", "onText", true, null),
    TOOL_CALL("Tool call", "onToolCall", true, Colors.BLUE),
    TOOL_RESULT("Tool result", "onToolResult", true, Colors.BLUE),
    TOOL_DENIED("Tool denied", "onToolDenied", true, Colors.RED),
    SERVER_BLOCK("Server tool block", "onServerBlock", true, Colors.BLUE),
    UNKNOWN_BLOCK("Unknown block", "onUnknownBlock", true, Colors.RED),
    USAGE("Tokens", "onUsage", false, Colors.GRAY),
    STOP_REASON("Stop reason", "onStopReason", false, Colors.GRAY),
    FINISHED("Finished", "onTaskFinished", true, Colors.GREEN),
    ERROR("Error", "onError", true, Colors.RED),
    CONVERSATION("Conversation", "onConversationOpened", true, Colors.GRAY);

    private final String label;
    private final String hook;
    private final boolean shownByDefault;
    private final Color color;

    EventKind(String label, String hook, boolean shownByDefault, Color color) {
        this.label = label;
        this.hook = hook;
        this.shownByDefault = shownByDefault;
        this.color = color;
    }

    String label() {
        return label;
    }

    /** The AgentListener method this kind comes from. */
    String hook() {
        return hook;
    }

    boolean shownByDefault() {
        return shownByDefault;
    }

    /** Text color in the table; null means the normal color. */
    Color color() {
        return color;
    }

    private static final class Colors {
        static final Color GRAY = new Color(0x6B6B6B);
        static final Color PURPLE = new Color(0x5B2A86);
        static final Color AMBER = new Color(0x8A5A00);
        static final Color BLUE = new Color(0x1F5FA8);
        static final Color RED = new Color(0xB00020);
        static final Color GREEN = new Color(0x1B7F3B);
    }
}
