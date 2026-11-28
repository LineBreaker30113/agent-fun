package com.agentfun.ui;

import com.agentfun.api.AgentListener;
import com.agentfun.api.Role;

import javax.swing.SwingUtilities;
import java.time.LocalTime;

/**
 * Turns each listener call into a table row. Calls arrive on the agent's thread, so every
 * change to the window is handed to the Swing thread.
 */
final class GuiListener implements AgentListener {

    private static final int SUMMARY_LENGTH = 220;

    private final Role role;
    private final AgentWindow window;
    private volatile int step;

    GuiListener(Role role, AgentWindow window) {
        this.role = role;
        this.window = window;
    }

    private void add(EventKind kind, String summary, String detail) {
        EventLog.Row row = new EventLog.Row(LocalTime.now(), role, step, kind, oneLine(summary), detail);
        SwingUtilities.invokeLater(() -> window.addEvent(row));
    }

    private static String oneLine(String text) {
        String flat = text.strip().replaceAll("\\s*\\R\\s*", "  ⏎  ");
        return flat.length() <= SUMMARY_LENGTH ? flat : flat.substring(0, SUMMARY_LENGTH) + " …";
    }

    private static String size(String text) {
        int length = text.length();
        return length < 1024 ? length + " characters" : String.format("%.1f KB", length / 1024.0);
    }

    @Override
    public void onTaskStarted(String task) {
        step = 0;
        add(EventKind.TASK, task, task);
        SwingUtilities.invokeLater(() -> window.taskStarted(role, task));
    }

    @Override
    public void onStepStarted(int step) {
        this.step = step;
        add(EventKind.STEP, "Sending request " + step, "Step " + step + ": sending a request to the model.");
    }

    @Override
    public void onRequestJson(String json) {
        add(EventKind.REQUEST, "Request body, " + size(json), json);
    }

    @Override
    public void onHttpResponse(int statusCode, String requestId, String headers) {
        add(EventKind.HTTP, "HTTP " + statusCode + "   request-id " + requestId,
                "HTTP " + statusCode + "\nRequest id: " + requestId + "\n\nHeaders:\n" + headers);
    }

    @Override
    public void onResponseJson(String json) {
        add(EventKind.RESPONSE, "Response body, " + size(json), json);
    }

    @Override
    public void onResponseInfo(String messageId, String model) {
        add(EventKind.RESPONSE_INFO, model + "   " + messageId, "Model: " + model + "\nMessage id: " + messageId);
    }

    @Override
    public void onThinking(String summary) {
        add(EventKind.THINKING, summary.isBlank() ? "(no summary returned)" : summary, summary);
    }

    @Override
    public void onRedactedThinking(String data) {
        add(EventKind.REDACTED_THINKING, "Encrypted thinking, " + size(data), data);
    }

    @Override
    public void onText(String text) {
        add(EventKind.TEXT, text, text);
    }

    @Override
    public void onToolCall(String toolUseId, String toolName, String inputJson) {
        add(EventKind.TOOL_CALL, toolName + "  " + inputJson,
                "Tool: " + toolName + "\nId: " + toolUseId + "\n\nInput:\n" + inputJson);
    }

    @Override
    public void onToolResult(String toolUseId, String toolName, String result, boolean isError) {
        add(EventKind.TOOL_RESULT, (isError ? "FAILED  " : "") + toolName + "  →  " + result,
                "Tool: " + toolName + "\nId: " + toolUseId + "\nError: " + isError + "\n\nResult sent to the model:\n" + result);
    }

    @Override
    public void onToolDenied(String toolUseId, String toolName, String inputJson) {
        add(EventKind.TOOL_DENIED, toolName + "  " + inputJson,
                "You denied this tool call.\n\nTool: " + toolName + "\nId: " + toolUseId + "\n\nInput:\n" + inputJson);
    }

    @Override
    public void onServerBlock(String type, String json) {
        add(EventKind.SERVER_BLOCK, type, json);
    }

    @Override
    public void onUnknownBlock(String json) {
        add(EventKind.UNKNOWN_BLOCK, "A block type this SDK version doesn't know", json);
    }

    @Override
    public void onUsage(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens) {
        String text = "in " + inputTokens + " · out " + outputTokens
                + " · cache read " + cacheReadTokens + " · cache write " + cacheWriteTokens;
        add(EventKind.USAGE, text, text);
        SwingUtilities.invokeLater(() -> window.addUsage(role, inputTokens, outputTokens, cacheReadTokens, cacheWriteTokens));
    }

    @Override
    public void onStopReason(String stopReason, String details) {
        String text = details.isBlank() ? stopReason : stopReason + " (" + details + ")";
        add(EventKind.STOP_REASON, text, text);
    }

    @Override
    public void onTaskFinished(String outcome, String finalText) {
        add(EventKind.FINISHED, finalText.isBlank() ? outcome : outcome + ":  " + finalText,
                "Outcome: " + outcome + "\n\n" + finalText);
        SwingUtilities.invokeLater(() -> window.taskFinished(role, outcome, finalText));
    }

    @Override
    public void onError(String message) {
        add(EventKind.ERROR, message, message);
        SwingUtilities.invokeLater(() -> window.taskError(role, message));
    }

    @Override
    public void onConversationOpened(String conversationId, String title) {
        step = 0;
        add(EventKind.CONVERSATION, "Now in: " + title, "Conversation: " + title + "\nId: " + conversationId);
        SwingUtilities.invokeLater(window::conversationOpened);
    }
}
