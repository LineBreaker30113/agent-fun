package com.agentfun.ui;

import com.agentfun.api.AgentControl;
import com.agentfun.api.AgentListener;
import com.agentfun.api.Role;

import java.util.Scanner;

/**
 * A terminal front end. It uses the same {@link AgentControl} and {@link AgentListener} as the
 * window, which shows the agents don't depend on how you reach them.
 */
public final class ConsoleUi {

    private ConsoleUi() {
    }

    public static void run(AgentControl control) {
        for (Role role : Role.values()) {
            control.addListener(role, new Printer(role));
        }
        System.out.println("Agent Fun (console). Type a task and press Enter. /new starts a new chat, /quit exits.");
        for (Role role : Role.values()) {
            System.out.printf("  %s: %s, %s%s%n", role.displayName(), control.provider(role), control.model(role),
                    control.effort(role) == null ? "" : ", effort " + control.effort(role));
        }
        Scanner in = new Scanner(System.in);
        while (true) {
            System.out.print("\n> ");
            if (!in.hasNextLine()) {
                break;
            }
            String line = in.nextLine().strip();
            if (line.isEmpty()) {
                continue;
            }
            if (line.equals("/quit")) {
                break;
            }
            if (line.equals("/new")) {
                control.newConversation();
                continue;
            }
            control.submit(line).join();
        }
        control.close();
    }

    /** Prints what a person wants to read; the raw JSON and HTTP data are left out. */
    private static final class Printer implements AgentListener {

        private final Role role;
        private final String tag;

        Printer(Role role) {
            this.role = role;
            this.tag = "[" + role.displayName() + "] ";
        }

        private void print(String text) {
            System.out.println(tag + text);
        }

        @Override
        public void onTaskStarted(String task) {
            if (role == Role.OPTIMIZER) {
                print("rewriting the answer…");
            }
        }

        @Override
        public void onStepStarted(int step) {
            if (role == Role.AGENT) {
                print("--- step " + step + " ---");
            }
        }

        @Override
        public void onRequestJson(String json) {
        }

        @Override
        public void onHttpResponse(int statusCode, String requestId, String headers) {
        }

        @Override
        public void onResponseJson(String json) {
        }

        @Override
        public void onResponseInfo(String messageId, String model) {
        }

        @Override
        public void onThinking(String summary) {
            if (!summary.isBlank()) {
                print("(thinking) " + summary);
            }
        }

        @Override
        public void onRedactedThinking(String data) {
        }

        @Override
        public void onText(String text) {
            if (role == Role.AGENT) {
                print(text);
            }
        }

        @Override
        public void onToolCall(String toolUseId, String toolName, String inputJson) {
            print("tool call: " + toolName + " " + inputJson);
        }

        @Override
        public void onToolResult(String toolUseId, String toolName, String result, boolean isError) {
            print("   └─ " + (isError ? "FAILED: " : "") + result);
        }

        @Override
        public void onToolDenied(String toolUseId, String toolName, String inputJson) {
            print("tool denied: " + toolName);
        }

        @Override
        public void onServerBlock(String type, String json) {
            print("server block: " + type);
        }

        @Override
        public void onUnknownBlock(String json) {
            print("unknown block: " + json);
        }

        @Override
        public void onUsage(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens) {
        }

        @Override
        public void onStopReason(String stopReason, String details) {
            if (!details.isBlank()) {
                print("stopped: " + stopReason + " (" + details + ")");
            }
        }

        @Override
        public void onTaskFinished(String outcome, String finalText) {
            if (role == Role.OPTIMIZER && "done".equals(outcome)) {
                print("\n" + finalText);
            } else if (!"done".equals(outcome)) {
                print("finished: " + outcome);
            }
        }

        @Override
        public void onError(String message) {
            print("ERROR: " + message);
        }

        @Override
        public void onConversationCleared() {
            print("new chat started");
        }
    }
}
