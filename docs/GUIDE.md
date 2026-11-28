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

1. You press **Send** on the User page. `ChatView` calls `AgentWindow.send()`, which calls
   `control.submit(text)`.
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
   thread. There it becomes three things:
   - an event in `EventLog`, filed under the current chat; the Agent page's `Timeline` shows it
     as an expandable header if its kind is ticked;
   - for your message and the answers, a bubble: on the User page (`ChatView`, optimized answers
     only) and on the Agent page (`Timeline`, all three voices);
   - if its kind counts as a step (chosen on the Agent page), a line in the User page's
     `StepList`, and while the agent works, the latest-step box under the User page chat.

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
| `AgentControl.java` | 106 | Everything a front end can tell the agents: `submit`, `stop`, conversations (`newConversation`, `openConversation`, `renameConversation`, `deleteConversation`, `conversations`, `transcript`, `recordedEvents`), provider, model, effort, max steps, tool approval. |
| `AgentListener.java` | 103 | Every kind of data, one method each, documented in order. `onRequestJson` and `onResponseJson` carry *everything*, so nothing is lost even without its own method. |
| `Provider.java` | 71 | Anthropic, Kimi, Local: display name, suggested models, which effort levels exist, default effort per agent. |
| `ChatEntry.java` | 16 | One chat bubble: who (`YOU`, `AGENT`, `OPTIMIZER`), text, outcome, time. |
| `RecordedEvent.java` | 57 | One saved listener call (role, time, method name, arguments as text); `replayTo` makes the same call again. How a reopened chat gets its events back. |
| `ConversationInfo.java` | 14 | One sidebar entry: id, title, provider, model, created, updated, number of messages. |
| `Role.java` | 19 | `AGENT` or `OPTIMIZER`. |
| `Effort.java` | 16 | `LOW` … `MAX`. |
| `ToolApprover.java` | 12 | "May this tool run?" (the window answers with a dialog). |

### `core/` (how the agents work; the only package that uses the SDK)

| File | Lines | What it does | Touch it when |
|---|---|---|---|
| `AgentSystem.java` | 464 | Implements `AgentControl`. Owns both agents, one SDK client per provider, the conversations and the worker thread. `runPipeline` = Agent, then Optimizer, then save. Holds both **system prompts** at the top. Files each recorded event under the chat a task runs in. | changing prompts, the Agent→Optimizer pipeline, or conversation rules |
| `ModelAgent.java` | 484 | One agent's loop (see "How one message travels"). Builds requests, sends them, reports every block, runs tools, keeps every tool call answered so the history stays valid. | changing the loop, request settings (max tokens, thinking, caching), or adding streaming |
| `ProviderSetup.java` | 34 | Each provider's address, how the key is sent, and which optional request fields it accepts. | adding a provider, or when a provider starts or stops supporting a field |
| `Tools.java` | 140 | The three tools: their descriptions for the model (`definitions`) and their Java code (`execute`). `list_directory_files` can't leave the project folder. | **adding a tool** (see recipes) |
| `Conversation.java` | 66 | One conversation in memory: the chat (`transcript`), the full model history (`history`, including tool calls and thinking blocks), and the recorded listener calls (`events`). Auto-titles from the first message. | adding a field to conversations |
| `ConversationStore.java` | 192 | Saves and loads conversations as JSON files: chat, model history and events (private folder and files, written atomically). | changing the file format or location |
| `ApiKeyFile.java` | 101 | Finds and checks key files (mode 600, one line, never printed). | adding a provider that needs a key |
| `EventRecorder.java` | 124 | A listener that writes every call down as a `RecordedEvent` (request bodies replaced by a note, since each repeats the whole conversation). | changing what is saved |
| `ListenerFanOut.java` | 135 | Passes each listener call to all listeners; a hook that throws is reported and skipped. | adding a method to `AgentListener` (one line here) |
| `Json.java` | 26 | SDK objects → JSON text for the listeners. | rarely |

### `ui/` (how you reach the agents)

| File | Lines | What it does | Touch it when |
|---|---|---|---|
| `AgentWindow.java` | 375 | The window: the two pages as tabs (Ctrl+1 / Ctrl+2), the theme, and the wiring. Buttons go to `AgentControl`; listener calls (through `GuiListener`) go to the pages. The first time a chat is shown it replays the chat's saved events. Also asks before tools run, shows errors, adds up tokens, opens a step's window. | connecting a new control or data to the pages |
| `UserPage.java` | 49 | Lays out the User page: `ConversationList` left, `ChatView` in the middle, `StepList` right. | moving things around on the User page |
| `ChatView.java` | 213 | The User page chat: your messages and optimized answers only (the agent's answer if there's no optimized one), the latest-step box while the agent works, and the message box (Enter sends, Shift+Enter new line). | changing how the chat looks or what it shows |
| `ConversationList.java` | 149 | The chat list: newest first, three lines each (title; provider · model; messages · date), New / Rename / Delete. Its width is `WIDTH`. | changing the chat list |
| `StepList.java` | 318 | The thin Steps column: the steps of every prompt in the chat, each group under a "Prompt" line (its tooltip shows the prompt). A step in progress is a golden line until the event that finishes it (`EventKind.finishedBy`, matched by `Row.pairKey`) takes its place in neon green. Step tooltips show details; a click opens an `EventWindow`. Its width is `WIDTH`; the colors are in `Theme` (`GOLD`, `NEON_GREEN`). | changing how steps look (which kinds count is chosen on the Agent page) |
| `AgentPage.java` | 321 | Lays out the Agent page: header with the Agent view / User view / Defaults buttons and Stop, each agent's provider row, the checkboxes of the view picked (which events show as headers in this chat, or which count as steps on the User page; two rows each), the `Timeline`, token totals. | adding a setting or a filter |
| `Timeline.java` | 234 | The Agent page chat: bubbles for all three voices plus an expandable header for every event of a ticked kind (click toggles; Expand all / Collapse all). Turns from an earlier session show as bubbles only. | changing how events look in the chat |
| `ProviderControls.java` | 113 | One agent's Provider / Model / Effort boxes; switching provider refills the model and effort lists. | adding a per-agent setting |
| `GuiListener.java` | 267 | Turns each listener call into an event (header text, full content, and its step symbol and label) and into chat updates. Live it hands everything to the Swing thread; `replayAll` turns saved events into the same rows. | adding a listener method, or changing an event's summary or step label |
| `EventLog.java` | 137 | Every event this session, filed by chat, plus what the Agent page chose: kinds shown as headers, kinds counted as steps, and the latest-step switch. Hiding a kind loses nothing. | changing filtering |
| `EventKind.java` | 83 | One kind per listener method: label, color, whether it shows as a header and counts as a step by default, and which kind finishes it (`finishedBy`: a tool call is finished by its result). | adding a listener method, or changing the defaults |
| `EventWindow.java` | 78 | A window of its own for one step: its full content, with Copy. You can keep several open. | changing that window |
| `Theme.java` | 77 | FlatLaf's Dracula theme, the Dracula colors, and the helper that makes the dark HTML views. | changing colors or the theme |
| `ConsoleUi.java` | 193 | The terminal front end (`/new`, `/list`, `/open N`, `/quit`), built on the same `api/`. | changing the console |

### `src/test/java` (no key, no cost)

| File | Lines | What it does |
|---|---|---|
| `FakeAnthropicServer.java` | 176 | A local stand-in for the API with canned replies (two tool calls, then an answer; a short rewrite for the Optimizer). Records every request with its path and headers. |
| `FakeApiCheck.java` | 424 | 100 checks of the whole flow against the fake server: tools, Optimizer, approvals, Stop, every provider's request format, conversations saved and reloaded after a restart. Run it after every change. |
| `GuiPreview.java` | 249 | The real window on the fake server. `--screenshot prefix` holds two chats, saves pictures of both pages (also while the agent works, and the Agent page's User view), checks a step's tooltip, opens its window, then restarts and checks that the old chat's steps come back; `--console` gives the terminal. |

### Other files

| File | What it is |
|---|---|
| `pom.xml` | Maven build: Java 21, Anthropic SDK 3.14.0, FlatLaf 3.8 with its IntelliJ themes (for Dracula). `exec.mainClass` picks what `exec:java` runs. |
| `mvnw`, `mvnw.cmd`, `.mvn/` | Maven wrapper, for machines without Maven. |
| `README.md` | What it is and how to run it. |
| `docs/GUIDE.md` | This guide. |
| `docs/COORDINATOR-PLAN.md` | Plan, not built yet: the coordinator interface for sub-agents (sizes, the launch / merge / keep decision with a size threshold, fixes for the local qwen3:8b). |
| `docs/screenshot*.png` | The README pictures: both pages and a step's window (made by `GuiPreview --screenshot`). |
| `LICENSE` | MIT. |
| `.gitignore` | Keeps build output, IDE files and local tool settings out of git. |

## Where data lives (outside the project)

| What | Where | Notes |
|---|---|---|
| Anthropic key | `~/.config/agent-fun/api-key` | Only the key; mode 600. Override: `AGENT_FUN_ANTHROPIC_KEY_FILE`. |
| Kimi key | `~/.config/agent-fun/kimi-api-key` | Same rules. Override: `AGENT_FUN_KIMI_KEY_FILE`. |
| Conversations | `~/.local/share/agent-fun/conversations/<date>_<time>-<id>.json` | Folder 700, files 600. Holds the chat, the full model history (so a reopened conversation continues exactly) and the events (so its steps and event headers show again; request bodies aren't kept). A conversation is saved once it has a message. Override: `AGENT_FUN_DATA_DIR`. |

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
  `AgentSystem`, then let the compiler list everything to update: `ListenerFanOut`, `EventRecorder`,
  `AgentHooks`, `GuiListener` (+ a constant in `EventKind`), `ConsoleUi`, and the `Recorder` in
  `FakeApiCheck`. Also add a `case` to `RecordedEvent.replayTo`, so saved events of the new kind
  replay (the compiler can't remind you of that one).
- **Add a setting to the window:** add a method to `AgentControl`, implement it in
  `AgentSystem`, and add the control in `AgentPage` (`agentRow` / `optimizerRow`).
- **Change what the User page shows:** `ChatView.render` decides which messages appear. Which
  kinds count as steps is a setting on the Agent page (defaults in `EventKind`); a step's symbol
  and label come from `GuiListener`.
- **Change colors:** `Theme` holds the Dracula palette and the Steps backgrounds (`GOLD` in progress, `NEON_GREEN` finished); `EventKind` picks a color per kind.

## Known limits (ideas for planning)

- **No streaming:** an answer appears when it is complete. Streaming would show text as it is
  written and make Stop cut off a long answer immediately.
- **The calculator is basic:** only `+`, `*` and `sqrt(...)`.
- **Kimi is untested with a real key:** its request format is checked against the fake server
  and Moonshot's documentation.
- **Only `qwen3:8b` is suggested for Local:** any model you've pulled works if you type its name;
  the list could be filled from Ollama automatically.
- **Settings aren't remembered:** providers, models and filters reset when the app starts.
- **Request bodies aren't saved:** a reopened chat shows every event again except the request
  JSON, which repeats the whole conversation at each step. Chats saved before events were kept
  show their messages only.
- **No JUnit:** the checks are plain `main` programs, so the project needs no extra libraries.
