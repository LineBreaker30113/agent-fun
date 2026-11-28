# Agent Fun - AI agents in Java

Two agents with a Swing window, built on the official [Anthropic Java SDK](https://github.com/anthropics/anthropic-sdk-java) (JDK 21+):

- **Agent** does the task. It runs its own tool loop with three tools: `calculate`, `get_current_time` and `list_directory_files`, which can't leave the project folder.
- **Conversation Optimizer** rewrites the agent's final answer in fewer, clearer words.

You hold conversations with them: each one is saved, and you can continue any of them later.

The window has two pages, in FlatLaf's Dracula theme:

**User page:** where you use the agent. Your chats on the left, the chat in the middle with only your messages and the optimized answers, and the steps of every prompt on the right. Here the optimizer is still working: its step is golden until it finishes, and the latest step shows under the chat.

![The User page: chats with their provider and model on the left, the chat with your messages and the optimized answers in the middle with the latest step's content under it, and the steps of each message on the right](docs/screenshot.png)

**Agent page:** everything else, for the current chat: settings, what to show (events in this chat, steps on the User page), and the chat with an expandable header for every event (here two tool results are expanded).

![The Agent page: the Agent view, User view and Defaults buttons in the header, provider, model and effort for both agents, the Agent view's checkboxes, and the chat with collapsed and expanded event headers](docs/screenshot-agent.png)

Clicking a step on the User page opens it in a window of its own:

![A step's own window: the tool result for get_current_time with its full content, and Copy and Close buttons](docs/screenshot-step.png)

*The pictures show the built-in fake server, so no key was needed.*

New to the code? [docs/GUIDE.md](docs/GUIDE.md) explains every file, how a message travels through them, and what to touch for common changes.

## Providers

Each agent can use its own provider; pick it in the window. All three accept the Anthropic message format, so the same agent code runs on each.

| Provider | Models (default first) | Effort | Key file | Cost |
|---|---|---|---|---|
| Anthropic (Claude) | `claude-opus-5-5`, `claude-sonnet-5-5`, `claude-haiku-5-5`, `claude-fable-5-2` | low … max | `~/.config/agent-fun/api-key` | API credits |
| Kimi (Moonshot) | `kimi-k3.1-pro`, `kimi-k3.1-pro-highspeed`, `kimi-k3` | low, high, max | `~/.config/agent-fun/kimi-api-key` | Kimi credits |
| Local (Ollama) | `qwen3:8b` (any model you've pulled) | none | none | free |

Default effort: the Agent runs at `medium` on Anthropic and `high` on Kimi; the Optimizer runs at `max` on both.

The app starts on Kimi if its key file exists, otherwise on Local. Use `--provider=anthropic|kimi|local` to choose. Switching the Agent's provider starts a new conversation, because a conversation can't move between providers; opening a saved conversation moves the Agent back to the provider it was held on.

## API keys

Each key lives in a file that contains only the key, readable only by you; the app refuses a key file other users can read. Create one in a terminal. The key is typed hidden and stays out of your shell history:

```bash
mkdir -p -m 700 ~/.config/agent-fun
( umask 077; read -rsp 'API key: ' k; echo; printf '%s' "$k" > ~/.config/agent-fun/kimi-api-key )   # or api-key for Anthropic
```

To use other files, set `AGENT_FUN_ANTHROPIC_KEY_FILE` or `AGENT_FUN_KIMI_KEY_FILE`.

## Run

```bash
mvn compile exec:java                                    # the window
mvn compile exec:java -Dexec.args=--console              # the terminal
mvn compile exec:java -Dexec.args=--provider=local       # start on the free local model
```

### Without a key (fake API, no cost)

`src/test/java` holds a fake Anthropic server with canned replies:

```bash
# the real window, connected to the fake server
mvn -q test-compile exec:java -Dexec.classpathScope=test -Dexec.mainClass=com.agentfun.GuiPreview
# checks of the whole flow: tools, optimizer, approvals, Stop, conversations, and what each provider is sent
mvn -q test-compile exec:java -Dexec.classpathScope=test -Dexec.mainClass=com.agentfun.FakeApiCheck
```

## The window

Ctrl+1 and Ctrl+2 switch between the pages.

**User page**
- **Chats (left):** each with its provider and model. New starts one, click one to continue it, Rename and Delete do what they say. The agent remembers the whole chat, so you can ask follow-up questions.
- **Chat (middle):** your messages and the Conversation Optimizer's answers. If an answer has no optimized version (optimizer off, or the agent failed), the agent's own answer shows, marked "not optimized". Enter sends, Shift+Enter starts a new line. **Stop** cancels the request in flight immediately.
- **Steps (right):** what got done for each prompt in the chat, each group under a **Prompt** line (hover over it to read the prompt): by default ✓ each tool that ran, ✓ Answer, ✓ Optimized (✗ failed, ⊘ denied). A step in progress (a running tool, "Answering", "Optimizing") has a **golden** background; when it finishes it turns **neon green** (red if it failed, orange if you denied it). Hover over a step for its details; click it to open it in its own window. Which kinds count as steps is chosen on the Agent page.
- **Latest step:** while the agent works, the newest step and the start of its content show under the chat (can be turned off on the Agent page).

**Agent page** (the current chat only)
- Each agent's **provider, model and effort**, max steps, and **Ask before running tools** (yes/no before each tool call).
- **Show options for** (in the header): **Agent view** and **User view** switch the checkboxes below between the two pages; **Defaults** puts the view shown back to its defaults.
- **Agent view:** one checkbox per kind of data. Every event of a ticked kind is a header in the chat; click it to expand the full content, or use Expand all / Collapse all. Unticking a kind loses nothing. Hover over a checkbox to see which hook it belongs to.
- **User view:** one checkbox per kind, for which events the User page lists as steps, plus the switch for the latest-step box under the User page chat.
- The chat with all three voices: your messages, the agent's answers and the optimized ones.
- Token totals for each agent.

Each chat's events are saved with it, so a chat reopened after a restart shows its steps and event headers again. (Request bodies aren't saved, since each one repeats the whole conversation. Chats saved before events were kept show their messages only.)

Conversations are saved in `~/.local/share/agent-fun/conversations/` (one JSON file each with the chat, the model history and the events, readable only by you; set `AGENT_FUN_DATA_DIR` to use another folder). The console has the same: `/new`, `/list`, `/open N`.

## Code layout: the barrier

```
com.agentfun
├── AgentApp        starts everything (the only class that sees both sides)
├── AgentHooks      YOUR empty functions: one per kind of data, called for both agents
├── api/            the barrier: only plain Java types cross it
│   ├── AgentControl    control: send, stop, conversations, provider, model, effort, tool approval
│   ├── AgentListener   data: 19 methods, one per kind of data an agent produces
│   └── ChatEntry, ConversationInfo, RecordedEvent, Provider, Role, Effort, ToolApprover
├── core/           how the agents work (the only package that uses the SDK)
│   ├── AgentSystem     runs the Agent, then the Optimizer, on one background thread; owns conversations
│   ├── ModelAgent      one agent's loop; turns every SDK object into listener calls
│   ├── Conversation, ConversationStore   one conversation; saving and loading them
│   ├── EventRecorder   writes every listener call down, so events are saved with the chat
│   ├── ProviderSetup   each provider's address and which request fields it accepts
│   ├── Tools           tool definitions and their Java code
│   └── ApiKeyFile      reads and checks the key files
└── ui/             how you reach them
    ├── AgentWindow     the Swing window: the User page and the Agent page
    └── ConsoleUi       the terminal version, built on the same api/
```

The full map of every file is in [docs/GUIDE.md](docs/GUIDE.md).

**Hooks:** fill in the methods of `AgentHooks`. `onRequestJson` and `onResponseJson` carry the complete request and response, so every field the API sends is available even if it has no method of its own. The methods run on the agent's background thread; wrap Swing code in `SwingUtilities.invokeLater`. A hook that throws is reported on stderr and the agent carries on.

**Adding a tool:** describe it in `Tools.definitions()` and handle its name in `Tools.execute()`.

## License

MIT, see [LICENSE](LICENSE).
