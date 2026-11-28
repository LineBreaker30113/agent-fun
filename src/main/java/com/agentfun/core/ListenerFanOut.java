package com.agentfun.core;

import com.agentfun.api.AgentListener;
import com.agentfun.api.Role;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Passes every call on to all registered listeners. A listener that throws is reported on
 * stderr and skipped, so a bug in a hook never stops the agent.
 */
final class ListenerFanOut implements AgentListener {

    private final Role role;
    private final List<AgentListener> listeners = new CopyOnWriteArrayList<>();

    ListenerFanOut(Role role) {
        this.role = role;
    }

    void add(AgentListener listener) {
        listeners.add(Objects.requireNonNull(listener));
    }

    private void each(String method, Consumer<AgentListener> call) {
        for (AgentListener listener : listeners) {
            try {
                call.accept(listener);
            } catch (RuntimeException e) {
                String name = listener.getClass().getSimpleName();
                System.err.printf("[%s] %s.%s threw: %s%n", role.displayName(),
                        name.isEmpty() ? listener.getClass().getName() : name, method, e);
                e.printStackTrace();
            }
        }
    }

    @Override
    public void onTaskStarted(String task) {
        each("onTaskStarted", l -> l.onTaskStarted(task));
    }

    @Override
    public void onStepStarted(int step) {
        each("onStepStarted", l -> l.onStepStarted(step));
    }

    @Override
    public void onRequestJson(String json) {
        each("onRequestJson", l -> l.onRequestJson(json));
    }

    @Override
    public void onHttpResponse(int statusCode, String requestId, String headers) {
        each("onHttpResponse", l -> l.onHttpResponse(statusCode, requestId, headers));
    }

    @Override
    public void onResponseJson(String json) {
        each("onResponseJson", l -> l.onResponseJson(json));
    }

    @Override
    public void onResponseInfo(String messageId, String model) {
        each("onResponseInfo", l -> l.onResponseInfo(messageId, model));
    }

    @Override
    public void onThinking(String summary) {
        each("onThinking", l -> l.onThinking(summary));
    }

    @Override
    public void onRedactedThinking(String data) {
        each("onRedactedThinking", l -> l.onRedactedThinking(data));
    }

    @Override
    public void onText(String text) {
        each("onText", l -> l.onText(text));
    }

    @Override
    public void onToolCall(String toolUseId, String toolName, String inputJson) {
        each("onToolCall", l -> l.onToolCall(toolUseId, toolName, inputJson));
    }

    @Override
    public void onToolResult(String toolUseId, String toolName, String result, boolean isError) {
        each("onToolResult", l -> l.onToolResult(toolUseId, toolName, result, isError));
    }

    @Override
    public void onToolDenied(String toolUseId, String toolName, String inputJson) {
        each("onToolDenied", l -> l.onToolDenied(toolUseId, toolName, inputJson));
    }

    @Override
    public void onServerBlock(String type, String json) {
        each("onServerBlock", l -> l.onServerBlock(type, json));
    }

    @Override
    public void onUnknownBlock(String json) {
        each("onUnknownBlock", l -> l.onUnknownBlock(json));
    }

    @Override
    public void onUsage(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens) {
        each("onUsage", l -> l.onUsage(inputTokens, outputTokens, cacheReadTokens, cacheWriteTokens));
    }

    @Override
    public void onStopReason(String stopReason, String details) {
        each("onStopReason", l -> l.onStopReason(stopReason, details));
    }

    @Override
    public void onTaskFinished(String outcome, String finalText) {
        each("onTaskFinished", l -> l.onTaskFinished(outcome, finalText));
    }

    @Override
    public void onError(String message) {
        each("onError", l -> l.onError(message));
    }

    @Override
    public void onConversationOpened(String conversationId, String title) {
        each("onConversationOpened", l -> l.onConversationOpened(conversationId, title));
    }
}
