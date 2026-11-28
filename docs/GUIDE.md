# Guide to the code

This guide is a map for planning changes: what each file is for, how a message travels through
the code, where data is stored, and which files to touch for common changes.

## The big picture

```
 How you reach the agents                 The barrier                      How the agents work
 ─────────────────────────                ───────────                      ───────────────────
 ui/AgentWindow  (Swing)   ──steer──▶  api/AgentControl   ◀──implements──  core/AgentSystem
 ui/ConsoleUi    (terminal)                                                   ├─ ModelAgent "Agent" ── Tools
 AgentHooks      (yours)   ◀──data───  api/AgentListener  ◀──calls───────     ├─ ModelAgent "Conversation Optimizer"
                                                                              ├─ ConversationStore ── ~/.local/share/agent-fun
                                                                              └─ Anthropic SDK client per provider
                                                                                     │
                                                         Anthropic API · Kimi /anthropic · Ollama on 127.0.0.1:11434
```

**The rule that keeps it simple:** only `core/` uses the Anthropic SDK. Everything that crosses
into `api/` is plain Java (`String`, `int`, `long`, `boolean`, `Instant`, small records and
enums). So the window, the console and your hooks never need the SDK, and the core could be
rewritten without touching them.

- **Control** goes in through `AgentControl`: send a message, stop, conversations, provider,
  model, effort, tool approval.
- **Data** comes out through `AgentListener`: 19 methods, one per kind of data. Every listener
  gets every call: your `AgentHooks`, the window's `GuiListener`, the console's printer.

## How one message travels

1. You press **Send**. `ChatView` calls `AgentWindow.send()`, which calls `control.submit(text)`.
2. `AgentSystem.submit` starts `runPipeline` on its single background thread (`agent-worker`).
3. `runPipeline` adds your message to the current `Conversation` and calls
   `agent.runTask(text)`.
4. `ModelAgent.runTask` loops, one step per request:
   - It builds the request from the conversation's history (`buildRequest`), leaving out the
     fields the provider doesn't accept (`ProviderSetup`).
   - It sends the request (`send`) and reports the raw request, the HTTP response and the raw
     response.
   - It walks every content block (`BlockReporter`), turning each into a listener call
     (`onThinking`, `onText`, `onToolCall`, ...).
   - If the model asked for tools, it runs them (`answerToolCalls`, after your approval if
     asked), adds the results to the history and loops again. Otherwise the task ends:
     `onTaskFinished`.
5. Back in `runPipeline`: the Agent's answer goes into the conversation. If the Optimizer is on,
   it gets the task and the answer (`optimizer.runTask`), and its rewrite goes in too.
6. The conversation is saved (`ConversationStore.save`).
7. Each listener call reaches the window through `GuiListener`, which hands it to the Swing
   thread. It becomes a row in the event log and, for messages and answers, a bubble in the chat.

## Threads: the one thing to keep in mind

| Thread | What runs there | Rule |
|---|---|---|
| `agent-worker` (one) | both agents, tools, saving, **every listener call** (your hooks too) | Long work here is fine. Don't touch Swing directly: wrap it in `SwingUtilities.invokeLater(...)`. |
| Swing (event dispatch) | everything in the window | Never block it. `AgentWindow` only calls `AgentControl` methods that return at once. |

While a task runs, conversations and providers can't change; `AgentControl` refuses with
`IllegalStateException`, and the window greys those controls out.

## Every file

### `com.agentfun` (start-up and your hooks)

| File | Lines | What it does | Touch it when |
|---|---|---|---|
| `AgentApp.java` | 95 | `main`: picks the starting provider (`--provider=`, else Kimi if its key file exists, else Local), creates `AgentSystem`, registers `AgentHooks`, opens the window or the console. The only class that knows both sides of the barrier. | adding a command-line option, or a third front end |
| `AgentHooks.java` | 134 | **Yours.** Empty methods, one per kind of data, called for both agents (`role` tells which). | you want to log, count, check or react to anything the agents do |

### `api/` (the barrier: only plain Java)

| File | Lines | What it is |
|---|---|---|
| `AgentControl.java` | 99 | Everything a front end can tell the agents: `submit`, `stop`, conversations (`newConversation`, `openConversation`, `renameConversation`, `deleteConversation`, `conversations`, `transcript`), provider, model, effort, max steps, tool approval. |
| `AgentListener.java` | 103 | Every kind of data, one method each, documented in order. `onRequestJson` and `onResponseJson` carry *everything*, so nothing is lost even without its own method. |
| `Provider.java` | 71 | Anthropic, Kimi, Local: display name, suggested models, which effort levels exist, default effort per agent. |
| `ChatEntry.java` | 16 | One chat bubble: who (`YOU`, `AGENT`, `OPTIMIZER`), text, outcome, time. |
| `ConversationInfo.java` | 14 | One sidebar entry: id, title, provider, model, created, updated, number of messages. |
| `Role.java` | 19 | `AGENT` or `OPTIMIZER`. |
| `Effort.java` | 16 | `LOW` … `MAX`. |
| `ToolApprover.java` | 12 | "May this tool run?" (the window answers with a dialog). |

### `core/` (how the agents work; the only package that uses the SDK)

| File | Lines | What it does | Touch it when |
|---|---|---|---|
| `AgentSystem.java` | 441 | Implements `AgentControl`. Owns both agents, one SDK client per provider, the conversations and the worker thread. `runPipeline` = Agent, then Optimizer, then save. Holds both **system prompts** at the top. | changing prompts, the Agent→Optimizer pipeline, or conversation rules |
| `ModelAgent.java` | 484 | One agent's loop (see "How one message travels"). Builds requests, sends them, reports every block, runs tools, keeps every tool call answered so the history stays valid. | changing the loop, request settings (max tokens, thinking, caching), or adding streaming |
| `ProviderSetup.java` | 34 | Each provider's address, how the key is sent, and which optional request fields it accepts. | adding a provider, or when a provider starts or stops supporting a field |
| `Tools.java` | 140 | The three tools: their descriptions for the model (`definitions`) and their Java code (`execute`). `list_directory_files` can't leave the project folder. | **adding a tool** (see recipes) |
| `Conversation.java` | 63 | One conversation in memory: the chat (`transcript`) and the full model history (`history`, including tool calls and thinking blocks). Auto-titles from the first message. | adding a field to conversations |
| `ConversationStore.java` | 171 | Saves and loads conversations as JSON files (private folder and files, written atomically). | changing the file format or location |
| `ApiKeyFile.java` | 101 | Finds and checks key files (mode 600, one line, never printed). | adding a provider that needs a key |
| `ListenerFanOut.java` | 135 | Passes each listener call to all listeners; a hook that throws is reported and skipped. | adding a method to `AgentListener` (one line here) |
| `Json.java` | 26 | SDK objects → JSON text for the listeners. | rarely |

### `ui/` (how you reach the agents)

| File | Lines | What it does | Touch it when |
|---|---|---|---|
| `AgentWindow.java` | 660 | Builds the window: top settings rows, Show filters, the three columns, status bar. Connects buttons to `AgentControl` and listener calls to the views. `RoleControls` = one agent's Provider/Model/Effort boxes. | changing the layout or adding a control |
| `ChatView.java` | 171 | The chat (HTML rendering, `**bold**` and `` `code` ``) and the message box (Enter sends, Shift+Enter new line). | changing how the chat looks |
| `ConversationList.java` | 134 | The sidebar: conversations newest first, New / Rename / Delete. | changing the sidebar |
| `GuiListener.java` | 151 | Turns each listener call into an event-log row, and tells the window about messages, answers and conversation switches, always on the Swing thread. | adding a listener method, or changing a row's summary text |
| `EventLog.java` | 137 | Keeps every event; the table shows the filtered ones. Hiding a kind loses nothing. | changing columns or filtering |
| `EventKind.java` | 65 | One kind per listener method: label, color, shown by default or not. | adding a listener method |
| `ConsoleUi.java` | 193 | The terminal front end (`/new`, `/list`, `/open N`, `/quit`), built on the same `api/`. | changing the console |

### `src/test/java` (no key, no cost)

| File | Lines | What it does |
|---|---|---|
| `FakeAnthropicServer.java` | 176 | A local stand-in for the API with canned replies (two tool calls, then an answer; a short rewrite for the Optimizer). Records every request with its path and headers. |
| `FakeApiCheck.java` | 408 | 95 checks of the whole flow against the fake server: tools, Optimizer, approvals, Stop, every provider's request format, conversations saved and reloaded after a restart. Run it after every change. |
| `GuiPreview.java` | 81 | The real window on the fake server (`--screenshot file.png` renders a picture; `--console` gives the terminal). |

### Other files

| File | What it is |
|---|---|
| `pom.xml` | Maven build: Java 21, Anthropic SDK 3.14.0. `exec.mainClass` picks what `exec:java` runs. |
| `mvnw`, `mvnw.cmd`, `.mvn/` | Maven wrapper, for machines without Maven. |
| `README.md` | What it is and how to run it. |
| `docs/GUIDE.md` | This guide. |
| `docs/screenshot.png` | The README picture (made by `GuiPreview --screenshot`). |
| `LICENSE` | MIT. |
| `.gitignore` | Keeps build output, IDE files and local tool settings out of git. |

## Where data lives (outside the project)

| What | Where | Notes |
|---|---|---|
| Anthropic key | `~/.config/agent-fun/api-key` | Only the key; mode 600. Override: `AGENT_FUN_ANTHROPIC_KEY_FILE`. |
| Kimi key | `~/.config/agent-fun/kimi-api-key` | Same rules. Override: `AGENT_FUN_KIMI_KEY_FILE`. |
| Conversations | `~/.local/share/agent-fun/conversations/<date>_<time>-<id>.json` | Folder 700, files 600. Holds the chat and the full model history, so a reopened conversation continues exactly. A conversation is saved once it has a message. Override: `AGENT_FUN_DATA_DIR`. |

Nothing is ever written inside the project folder (except `target/` by the build and checks).

## Recipes: what to touch for common changes

- **Add a tool:** in `Tools.java`, add a `Tool` to `definitions()` (name, description, input
  schema) and a `case` for its name in `execute()`. Nothing else changes: the loop, the log and
  the approval dialog pick it up.
- **React to agent data:** fill in a method of `AgentHooks.java`. Use `role` to tell the two
  agents apart; use `onResponseJson` when you need a field without its own method.
- **Change what an agent is told:** the two system prompts are at the top of `AgentSystem.java`.
- **Change how the Optimizer is used:** `AgentSystem.runPipeline` decides when it runs and what
  it gets.
- **Add a provider:** add a constant to `Provider` (models, efforts, defaults), a case to
  `ProviderSetup.of` (address, key style, accepted fields) and, if it needs a key, a file name in
  `ApiKeyFile.location`. The window and console list it automatically.
- **Add a new kind of data:** add a method to `AgentListener`, call it from `ModelAgent` or
  `AgentSystem`, then let the compiler list everything to update: `ListenerFanOut`, `AgentHooks`,
  `GuiListener` (+ a constant in `EventKind`), `ConsoleUi`, and the `Recorder` in `FakeApiCheck`.
- **Add a setting to the window:** add a method to `AgentControl`, implement it in
  `AgentSystem`, and add the control in `AgentWindow` (`agentRow` / `optimizerRow`).

## Known limits (ideas for planning)

- **No streaming:** an answer appears when it is complete. Streaming would show text as it is
  written and make Stop cut off a long answer immediately.
- **The calculator is basic:** only `+`, `*` and `sqrt(...)`.
- **Kimi is untested with a real key:** its request format is checked against the fake server
  and Moonshot's documentation.
- **Only `qwen3:8b` is suggested for Local:** any model you've pulled works if you type its name;
  the list could be filled from Ollama automatically.
- **Settings aren't remembered:** providers, models and filters reset when the app starts.
- **No JUnit:** the checks are plain `main` programs, so the project needs no extra libraries.
