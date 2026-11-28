package com.agentfun;

import com.agentfun.api.AgentListener;
import com.agentfun.api.Role;

/**
 * Your hooks. Every piece of data either agent produces passes through one of these methods.
 * They are empty on purpose: fill in whatever you like (logging, statistics, your own checks).
 *
 * <ul>
 *   <li>There is one instance per agent. {@link #role} says which: Role.AGENT or Role.OPTIMIZER.</li>
 *   <li>They are called on the agent's background thread. To touch Swing from here, wrap the
 *       code in {@code SwingUtilities.invokeLater(...)}.</li>
 *   <li>If a method throws, the error is printed and the agent carries on.</li>
 *   <li>The full description of each method is in {@link AgentListener}.</li>
 * </ul>
 */
public class AgentHooks implements AgentListener {

    protected final Role role;

    public AgentHooks(Role role) {
        this.role = role;
    }

    // ---- A task and its steps ------------------------------------------------------------

    @Override
    public void onTaskStarted(String task) {
        // task: the text the agent receives, e.g. "What time is it?"
    }

    @Override
    public void onStepStarted(int step) {
        // step: 1, 2, 3, ... One step = one request to the model.
    }

    // ---- Raw traffic: everything, as JSON ------------------------------------------------

    @Override
    public void onRequestJson(String json) {
        // json: the full request body (model, system prompt, tools, whole conversation). No API key.
    }

    @Override
    public void onHttpResponse(int statusCode, String requestId, String headers) {
        // statusCode: 200 on success. requestId: e.g. "req_011C...". headers: "name: value" lines.
    }

    @Override
    public void onResponseJson(String json) {
        // json: the full response body, every field the API returned.
    }

    @Override
    public void onResponseInfo(String messageId, String model) {
        // messageId: e.g. "msg_01...". model: the model that actually answered.
    }

    // ---- What the model produced, block by block -----------------------------------------

    @Override
    public void onThinking(String summary) {
        // summary: a readable summary of the model's reasoning (may be empty).
    }

    @Override
    public void onRedactedThinking(String data) {
        // data: encrypted thinking; it can't be read.
    }

    @Override
    public void onText(String text) {
        // text: what the model wrote.
    }

    @Override
    public void onToolCall(String toolUseId, String toolName, String inputJson) {
        // e.g. toolName "list_directory_files", inputJson {"relative_path":"."}
    }

    @Override
    public void onServerBlock(String type, String json) {
        // Blocks from tools that run on Anthropic's servers (web search, code execution, ...).
    }

    @Override
    public void onUnknownBlock(String json) {
        // A block type this SDK version doesn't know yet.
    }

    // ---- Tools ---------------------------------------------------------------------------

    @Override
    public void onToolResult(String toolUseId, String toolName, String result, boolean isError) {
        // result: the exact text sent back to the model. isError: true if the tool failed or didn't run.
    }

    @Override
    public void onToolDenied(String toolUseId, String toolName, String inputJson) {
        // The tool approver said no (the "Ask before running tools" box in the window).
    }

    // ---- Cost and how each response ended -------------------------------------------------

    @Override
    public void onUsage(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens) {
        // Tokens for one response.
    }

    @Override
    public void onStopReason(String stopReason, String details) {
        // stopReason: end_turn, tool_use, max_tokens, refusal, ... details: explains a refusal.
    }

    // ---- End of a task, errors, conversations ----------------------------------------------

    @Override
    public void onTaskFinished(String outcome, String finalText) {
        // outcome: done, stopped, max_steps, max_tokens, refusal, error, ...
        // finalText: the last answer. For Role.OPTIMIZER this is the optimized answer.
    }

    @Override
    public void onError(String message) {
        // message: what went wrong, e.g. "UnauthorizedException: 401 ..."
    }

    @Override
    public void onConversationOpened(String conversationId, String title) {
        // The Agent switched conversation: a new one, one you opened, or a new one after a provider change.
        // conversationId: e.g. "2026-11-28_031502-4f2a" (also the saved file's name). Only Role.AGENT gets this.
    }
}
