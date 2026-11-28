package com.agentfun.ui;

import com.agentfun.api.AgentListener;
import com.agentfun.api.RecordedEvent;
import com.agentfun.api.Role;

import javax.swing.SwingUtilities;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns each listener call into an event (with its header text, its full content and its line
 * for the Steps column) and into chat updates.
 *
 * <p>Live, calls arrive on the agent's thread, so every change to the window is handed to the
 * Swing thread, in the order the calls came. In replay mode ({@link #replayAll}) saved calls are
 * turned into the same events, with their original times, without touching the live chat.
 */
final class GuiListener implements AgentListener {

    /** Where the results go: the window (live), or a list (replay). */
    interface Target {
        void addEvent(EventLog.Row row);

        void taskStarted(Role role, String task);

        void taskFinished(Role role, String outcome, String text);

        void addUsage(Role role, long input, long output, long cacheRead, long cacheWrite);

        void conversationOpened(String conversationId);
    }

    private static final int SUMMARY_LENGTH = 220;
    private static final String DONE = "✓";
    private static final String FAILED = "✗";
    private static final String DENIED = "⊘";
    private static final String ASKED = "→";
    private static final String NOTED = "•";
    private static final String TASK_KEY = "task";  // links a task's start to its finish

    private final Role role;
    private final Target target;
    private final boolean live;
    private volatile int step;
    private String lastError = "";                       // agent thread only
    private final Set<String> denied = new HashSet<>();  // agent thread only
    private LocalTime replayTime;                        // replay only: the saved event's time

    /** @param live true for calls from the agents' thread; false to replay saved calls on the Swing thread */
    GuiListener(Role role, Target target, boolean live) {
        this.role = role;
        this.target = target;
        this.live = live;
    }

    /** Turns saved listener calls back into events, exactly as if they had just happened. */
    static List<EventLog.Row> replayAll(List<RecordedEvent> events) {
        List<EventLog.Row> rows = new ArrayList<>();
        Target collect = new Target() {
            @Override
            public void addEvent(EventLog.Row row) {
                rows.add(row);
            }

            @Override
            public void taskStarted(Role role, String task) {
            }

            @Override
            public void taskFinished(Role role, String outcome, String text) {
            }

            @Override
            public void addUsage(Role role, long input, long output, long cacheRead, long cacheWrite) {
            }

            @Override
            public void conversationOpened(String conversationId) {
            }
        };
        Map<Role, GuiListener> listeners = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            listeners.put(role, new GuiListener(role, collect, false));
        }
        for (RecordedEvent event : events) {
            GuiListener listener = listeners.get(event.role());
            listener.replayTime = LocalTime.ofInstant(event.time(), ZoneId.systemDefault());
            event.replayTo(listener);
        }
        return rows;
    }

    /** One event: its header summary, full content, and its line in the Steps column. */
    private void add(EventKind kind, String summary, String detail, String stepSymbol, String stepLabel) {
        add(kind, summary, detail, null, "", stepSymbol, stepLabel, "");
    }

    /** @param pairKey links an event that starts something to the one that finishes it (see {@link EventLog.Row}) */
    private void add(EventKind kind, String summary, String detail, String stepSymbol, String stepLabel, String pairKey) {
        add(kind, summary, detail, null, "", stepSymbol, stepLabel, pairKey);
    }

    private void add(EventKind kind, String summary, String detail, String bubble, String outcome,
                     String stepSymbol, String stepLabel, String pairKey) {
        LocalTime time = replayTime != null ? replayTime : LocalTime.now();
        EventLog.Row row = new EventLog.Row(0, time, role, step, kind, oneLine(summary), detail,
                bubble, outcome, stepSymbol, stepLabel, pairKey, null);
        later(() -> target.addEvent(row));
    }

    private void later(Runnable change) {
        if (live) {
            SwingUtilities.invokeLater(change);
        } else {
            change.run();
        }
    }

    private static String oneLine(String text) {
        String flat = text.strip().replaceAll("\\s*\\R\\s*", "  ⏎  ");
        return flat.length() <= SUMMARY_LENGTH ? flat : flat.substring(0, SUMMARY_LENGTH) + " …";
    }

    private static String shorten(String text, int length) {
        String flat = text.strip().replaceAll("\\s+", " ");
        return flat.length() <= length ? flat : flat.substring(0, length - 1) + "…";
    }

    private static String size(String text) {
        int length = text.length();
        return length < 1024 ? length + " characters" : String.format("%.1f KB", length / 1024.0);
    }

    @Override
    public void onTaskStarted(String task) {
        step = 0;
        lastError = "";
        denied.clear();
        later(() -> target.taskStarted(role, task));
        add(EventKind.TASK, task, task, role == Role.AGENT ? task : null, "",
                NOTED, role == Role.AGENT ? "Message received" : "Optimizer started", TASK_KEY);
    }

    @Override
    public void onStepStarted(int step) {
        this.step = step;
        add(EventKind.STEP, "Sending request " + step, "Step " + step + ": sending a request to the model.",
                NOTED, "Request " + step, "request " + step);
    }

    @Override
    public void onRequestJson(String json) {
        add(EventKind.REQUEST, "Request body, " + size(json), json, NOTED, "Request sent");
    }

    @Override
    public void onHttpResponse(int statusCode, String requestId, String headers) {
        add(EventKind.HTTP, "HTTP " + statusCode + "   request-id " + requestId,
                "HTTP " + statusCode + "\nRequest id: " + requestId + "\n\nHeaders:\n" + headers,
                statusCode < 300 ? DONE : FAILED, "HTTP " + statusCode);
    }

    @Override
    public void onResponseJson(String json) {
        add(EventKind.RESPONSE, "Response body, " + size(json), json, DONE, "Response received", "request " + step);
    }

    @Override
    public void onResponseInfo(String messageId, String model) {
        add(EventKind.RESPONSE_INFO, model + "   " + messageId, "Model: " + model + "\nMessage id: " + messageId,
                NOTED, model);
    }

    @Override
    public void onThinking(String summary) {
        add(EventKind.THINKING, summary.isBlank() ? "(no summary returned)" : summary, summary, DONE, "Thought");
    }

    @Override
    public void onRedactedThinking(String data) {
        add(EventKind.REDACTED_THINKING, "Encrypted thinking, " + size(data), data, DONE, "Thought (encrypted)");
    }

    @Override
    public void onText(String text) {
        add(EventKind.TEXT, text, text, DONE, "Wrote: " + shorten(text, 28));
    }

    @Override
    public void onToolCall(String toolUseId, String toolName, String inputJson) {
        add(EventKind.TOOL_CALL, toolName + "  " + inputJson,
                "Tool: " + toolName + "\nId: " + toolUseId + "\n\nInput:\n" + inputJson, ASKED, toolName, toolUseId);
    }

    @Override
    public void onToolResult(String toolUseId, String toolName, String result, boolean isError) {
        boolean wasDenied = denied.contains(toolUseId);
        add(EventKind.TOOL_RESULT, (isError ? "FAILED  " : "") + toolName + "  →  " + result,
                "Tool: " + toolName + "\nId: " + toolUseId + "\nError: " + isError + "\n\nResult sent to the model:\n" + result,
                wasDenied ? DENIED : isError ? FAILED : DONE, wasDenied ? toolName + " (denied)" : toolName, toolUseId);
    }

    @Override
    public void onToolDenied(String toolUseId, String toolName, String inputJson) {
        denied.add(toolUseId);
        add(EventKind.TOOL_DENIED, toolName + "  " + inputJson,
                "You denied this tool call.\n\nTool: " + toolName + "\nId: " + toolUseId + "\n\nInput:\n" + inputJson,
                DENIED, toolName + " denied", toolUseId);
    }

    @Override
    public void onServerBlock(String type, String json) {
        add(EventKind.SERVER_BLOCK, type, json, DONE, type);
    }

    @Override
    public void onUnknownBlock(String json) {
        add(EventKind.UNKNOWN_BLOCK, "A block type this SDK version doesn't know", json, FAILED, "Unknown block");
    }

    @Override
    public void onUsage(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens) {
        String text = "in " + inputTokens + " · out " + outputTokens
                + " · cache read " + cacheReadTokens + " · cache write " + cacheWriteTokens;
        add(EventKind.USAGE, text, text, NOTED, String.format("%,d tokens", inputTokens + outputTokens + cacheReadTokens + cacheWriteTokens));
        later(() -> target.addUsage(role, inputTokens, outputTokens, cacheReadTokens, cacheWriteTokens));
    }

    @Override
    public void onStopReason(String stopReason, String details) {
        String text = details.isBlank() ? stopReason : stopReason + " (" + details + ")";
        add(EventKind.STOP_REASON, text, text, "refusal".equals(stopReason) ? FAILED : NOTED, "Stop: " + stopReason);
    }

    @Override
    public void onTaskFinished(String outcome, String finalText) {
        String shown = finalText.isBlank() ? lastError : finalText;
        boolean done = "done".equals(outcome);
        String label = role == Role.AGENT
                ? (done ? "Answer" : "Agent: " + outcome)
                : (done ? "Optimized" : "Optimizer: " + outcome);
        add(EventKind.FINISHED, finalText.isBlank() ? outcome : outcome + ":  " + finalText,
                "Outcome: " + outcome + "\n\n" + shown, shown, outcome, done ? DONE : FAILED, label, TASK_KEY);
        later(() -> target.taskFinished(role, outcome, shown));
    }

    @Override
    public void onError(String message) {
        lastError = message;
        add(EventKind.ERROR, message, message, FAILED, "Error");
    }

    @Override
    public void onConversationOpened(String conversationId, String title) {
        step = 0;
        later(() -> target.conversationOpened(conversationId));  // first, so the row below is filed under it
        add(EventKind.CONVERSATION, "Now in: " + title, "Conversation: " + title + "\nId: " + conversationId,
                NOTED, "Chat opened");
    }
}
