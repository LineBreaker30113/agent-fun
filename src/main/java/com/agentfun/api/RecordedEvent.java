package com.agentfun.api;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One {@link AgentListener} call, saved with its conversation so it can be shown again after
 * a restart. {@code hook} is the method's name and {@code values} are its arguments as text,
 * in order. {@link #replayTo} makes the same call again.
 *
 * <p>Saved for everything except request bodies: those repeat the whole conversation at
 * every step, so a placeholder is saved instead.
 */
public record RecordedEvent(Role role, Instant time, String hook, List<String> values) {

    public static RecordedEvent of(Role role, String hook, Object... values) {
        List<String> text = new ArrayList<>();
        for (Object value : values) {
            text.add(String.valueOf(value));
        }
        return new RecordedEvent(role, Instant.now(), hook, List.copyOf(text));
    }

    /** Calls the listener method this event recorded, with the same arguments. */
    public void replayTo(AgentListener listener) {
        switch (hook) {
            case "onTaskStarted" -> listener.onTaskStarted(text(0));
            case "onStepStarted" -> listener.onStepStarted(Integer.parseInt(text(0)));
            case "onRequestJson" -> listener.onRequestJson(text(0));
            case "onHttpResponse" -> listener.onHttpResponse(Integer.parseInt(text(0)), text(1), text(2));
            case "onResponseJson" -> listener.onResponseJson(text(0));
            case "onResponseInfo" -> listener.onResponseInfo(text(0), text(1));
            case "onThinking" -> listener.onThinking(text(0));
            case "onRedactedThinking" -> listener.onRedactedThinking(text(0));
            case "onText" -> listener.onText(text(0));
            case "onToolCall" -> listener.onToolCall(text(0), text(1), text(2));
            case "onToolResult" -> listener.onToolResult(text(0), text(1), text(2), Boolean.parseBoolean(text(3)));
            case "onToolDenied" -> listener.onToolDenied(text(0), text(1), text(2));
            case "onServerBlock" -> listener.onServerBlock(text(0), text(1));
            case "onUnknownBlock" -> listener.onUnknownBlock(text(0));
            case "onUsage" -> listener.onUsage(Long.parseLong(text(0)), Long.parseLong(text(1)),
                    Long.parseLong(text(2)), Long.parseLong(text(3)));
            case "onStopReason" -> listener.onStopReason(text(0), text(1));
            case "onTaskFinished" -> listener.onTaskFinished(text(0), text(1));
            case "onError" -> listener.onError(text(0));
            case "onConversationOpened" -> listener.onConversationOpened(text(0), text(1));
            default -> {
                // A hook this version doesn't know (saved by a newer one): nothing to call.
            }
        }
    }

    private String text(int index) {
        return index < values.size() ? values.get(index) : "";
    }
}
