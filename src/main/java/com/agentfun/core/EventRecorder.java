package com.agentfun.core;

import com.agentfun.api.AgentListener;
import com.agentfun.api.RecordedEvent;
import com.agentfun.api.Role;

import java.util.function.Consumer;

/**
 * Writes every listener call down as a {@link RecordedEvent}, so it is saved with the
 * conversation and can be replayed after a restart. Request bodies are left out: each one
 * repeats the whole conversation, which would make the files grow fast.
 */
final class EventRecorder implements AgentListener {

    static final String REQUEST_NOT_SAVED = "(Request bodies aren't saved: each one repeats the whole conversation.)";

    private final Role role;
    private final Consumer<RecordedEvent> sink;

    EventRecorder(Role role, Consumer<RecordedEvent> sink) {
        this.role = role;
        this.sink = sink;
    }

    private void record(String hook, Object... values) {
        sink.accept(RecordedEvent.of(role, hook, values));
    }

    @Override
    public void onTaskStarted(String task) {
        record("onTaskStarted", task);
    }

    @Override
    public void onStepStarted(int step) {
        record("onStepStarted", step);
    }

    @Override
    public void onRequestJson(String json) {
        record("onRequestJson", REQUEST_NOT_SAVED);
    }

    @Override
    public void onHttpResponse(int statusCode, String requestId, String headers) {
        record("onHttpResponse", statusCode, requestId, headers);
    }

    @Override
    public void onResponseJson(String json) {
        record("onResponseJson", json);
    }

    @Override
    public void onResponseInfo(String messageId, String model) {
        record("onResponseInfo", messageId, model);
    }

    @Override
    public void onThinking(String summary) {
        record("onThinking", summary);
    }

    @Override
    public void onRedactedThinking(String data) {
        record("onRedactedThinking", data);
    }

    @Override
    public void onText(String text) {
        record("onText", text);
    }

    @Override
    public void onToolCall(String toolUseId, String toolName, String inputJson) {
        record("onToolCall", toolUseId, toolName, inputJson);
    }

    @Override
    public void onToolResult(String toolUseId, String toolName, String result, boolean isError) {
        record("onToolResult", toolUseId, toolName, result, isError);
    }

    @Override
    public void onToolDenied(String toolUseId, String toolName, String inputJson) {
        record("onToolDenied", toolUseId, toolName, inputJson);
    }

    @Override
    public void onServerBlock(String type, String json) {
        record("onServerBlock", type, json);
    }

    @Override
    public void onUnknownBlock(String json) {
        record("onUnknownBlock", json);
    }

    @Override
    public void onUsage(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens) {
        record("onUsage", inputTokens, outputTokens, cacheReadTokens, cacheWriteTokens);
    }

    @Override
    public void onStopReason(String stopReason, String details) {
        record("onStopReason", stopReason, details);
    }

    @Override
    public void onTaskFinished(String outcome, String finalText) {
        record("onTaskFinished", outcome, finalText);
    }

    @Override
    public void onError(String message) {
        record("onError", message);
    }

    @Override
    public void onConversationOpened(String conversationId, String title) {
        // Switching chats isn't part of a chat's own history: not recorded.
    }
}
