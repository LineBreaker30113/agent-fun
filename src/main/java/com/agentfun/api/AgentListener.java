package com.agentfun.api;

/**
 * The data side of the barrier. Everything an agent sends, receives or decides comes out
 * through exactly one of these methods.
 *
 * <p>Only plain Java types cross this line (String, int, long, boolean), never Anthropic SDK
 * classes, so code on this side doesn't need to know the SDK. {@link #onRequestJson} and
 * {@link #onResponseJson} carry the complete request and response, so nothing is lost even
 * when a field has no method of its own.
 *
 * <p>All methods are called on the agent's worker thread. For one step the order is:
 * onStepStarted, onRequestJson, onHttpResponse, onResponseJson, onResponseInfo, one block
 * method per content block (onThinking, onText, onToolCall, ...), onUsage, onStopReason,
 * and then, if tools were requested, onToolDenied / onToolResult for each tool call.
 */
public interface AgentListener {

    /** A task starts. {@code task} is the text the agent receives as the user's message. */
    void onTaskStarted(String task);

    /** A request to the model is about to be sent. Steps count from 1 within each task. */
    void onStepStarted(int step);

    /**
     * The full request body as JSON: model, system prompt, tools, settings and the whole
     * conversation so far. It never contains the API key (that travels in a header).
     */
    void onRequestJson(String json);

    /**
     * The HTTP response: status code, the request id (quote it to Anthropic support) and all
     * response headers, one "name: value" per line (rate limits are in there).
     */
    void onHttpResponse(int statusCode, String requestId, String headers);

    /** The full response body as JSON. Every field the API returned is in here. */
    void onResponseJson(String json);

    /**
     * The response id and the model that actually answered. The model differs from the
     * requested one when a refusal fallback answered instead.
     */
    void onResponseInfo(String messageId, String model);

    /**
     * Thinking: a summary of the model's reasoning before it answered. Empty when the API
     * returned no summary. The full reasoning itself is never available.
     */
    void onThinking(String summary);

    /** Thinking that the API returns encrypted. {@code data} can't be read; it's only passed back. */
    void onRedactedThinking(String data);

    /** Text the model wrote. */
    void onText(String text);

    /** The model asks to run one of the agent's tools. {@code inputJson} holds the arguments. */
    void onToolCall(String toolUseId, String toolName, String inputJson);

    /** A tool finished or was not run. This exact text goes back to the model. */
    void onToolResult(String toolUseId, String toolName, String result, boolean isError);

    /** The tool approver said no. {@link #onToolResult} follows with what the model is told. */
    void onToolDenied(String toolUseId, String toolName, String inputJson);

    /**
     * A block from a tool that runs on Anthropic's servers (web search, code execution, ...).
     * {@code type} is the API's block type, for example "web_search_tool_result".
     */
    void onServerBlock(String type, String json);

    /** A block type this SDK version doesn't know yet. */
    void onUnknownBlock(String json);

    /**
     * Tokens for one response. {@code inputTokens} counts only uncached input; cache reads
     * are billed at a fraction of the input price, cache writes at a little more.
     */
    void onUsage(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens);

    /**
     * Why the model ended this response: end_turn, tool_use, max_tokens, refusal, pause_turn,
     * stop_sequence, model_context_window_exceeded. {@code details} explains a refusal and is
     * empty otherwise.
     */
    void onStopReason(String stopReason, String details);

    /**
     * The task ended. {@code outcome} is one of: done, stopped, max_steps, max_tokens, refusal,
     * error, or another stop reason. {@code finalText} is the model's last text (may be empty).
     */
    void onTaskFinished(String outcome, String finalText);

    /** Something failed: network, an HTTP error, a bad key, ... The task then ends with "error". */
    void onError(String message);

    /**
     * The Agent now continues another conversation: a new one, one you opened, or a new one
     * because its provider changed.
     */
    void onConversationOpened(String conversationId, String title);
}
