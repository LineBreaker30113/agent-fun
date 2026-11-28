# Agent Fun - AI agents in Java

Two agents with a Swing window, built on the official [Anthropic Java SDK](https://github.com/anthropics/anthropic-sdk-java) (JDK 21+):

- **Agent** does the task. It runs its own tool loop with three tools: `calculate`, `get_current_time` and `list_directory_files`, which can't leave the project folder.
- **Conversation Optimizer** rewrites the agent's final answer in fewer, clearer words.

![The Agent Fun window: provider and effort settings for both agents, a filterable event log with the selected event below it, and the agent's answer next to the optimized one](docs/screenshot.png)

*One task as the window shows it (here against the built-in fake server): thinking, two tool calls and their results, the agent's long answer on the right, and the Conversation Optimizer's short version below it.*

## Providers

Each agent can use its own provider; pick it in the window. All three accept the Anthropic message format, so the same agent code runs on each.

| Provider | Models (default first) | Effort | Key file | Cost |
|---|---|---|---|---|
| Anthropic (Claude) | `claude-opus-5-5`, `claude-sonnet-5-5`, `claude-haiku-5-5`, `claude-fable-5-2` | low … max | `~/.config/agent-fun/api-key` | API credits |
| Kimi (Moonshot) | `kimi-k3.1-pro`, `kimi-k3.1-pro-highspeed`, `kimi-k3` | low, high, max | `~/.config/agent-fun/kimi-api-key` | Kimi credits |
| Local (Ollama) | `qwen3:8b` (any model you've pulled) | none | none | free |

Default effort: the Agent runs at `medium` on Anthropic and `high` on Kimi; the Optimizer runs at `max` on both.

The app starts on Kimi if its key file exists, otherwise on Local. Use `--provider=anthropic|kimi|local` to choose. Switching the Agent's provider starts a new chat, because a conversation can't move between providers.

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
# checks of the whole flow: tools, optimizer, approvals, Stop, New chat, and what each provider is sent
mvn -q test-compile exec:java -Dexec.classpathScope=test -Dexec.mainClass=com.agentfun.FakeApiCheck
```

## The window

- **Show** has one checkbox per kind of data, so you pick what the event table lists. Hiding a kind loses nothing: tick it again and its earlier events come back. Hover over a checkbox to see which hook it belongs to.
- Click an event to see it in full below the table.
- On the right are the agent's answer and the optimized answer.
- **Ask before running tools** shows each tool call and asks yes/no before it runs.
- **Stop** cancels the request in flight immediately. **New chat** forgets the conversation.
- The status bar adds up the tokens for each agent.

## Code layout: the barrier

```
com.agentfun
├── AgentApp        starts everything (the only class that sees both sides)
├── AgentHooks      YOUR empty functions: one per kind of data, called for both agents
├── api/            the barrier: only plain Java types cross it
│   ├── AgentControl    control: submit, stop, new chat, model, effort, tool approval
│   ├── AgentListener   data: 19 methods, one per kind of data an agent produces
│   └── Role, Effort, Provider, ToolApprover
├── core/           how the agents work (the only package that uses the SDK)
│   ├── AgentSystem     runs the Agent, then the Optimizer, on one background thread
│   ├── ModelAgent      one agent's loop; turns every SDK object into listener calls
│   ├── ProviderSetup   each provider's address and which request fields it accepts
│   ├── Tools           tool definitions and their Java code
│   └── ApiKeyFile      reads and checks the key files
└── ui/             how you reach them
    ├── AgentWindow     the Swing window
    └── ConsoleUi       the terminal version, built on the same api/
```

**Hooks:** fill in the methods of `AgentHooks`. `onRequestJson` and `onResponseJson` carry the complete request and response, so every field the API sends is available even if it has no method of its own. The methods run on the agent's background thread; wrap Swing code in `SwingUtilities.invokeLater`. A hook that throws is reported on stderr and the agent carries on.

**Adding a tool:** describe it in `Tools.definitions()` and handle its name in `Tools.execute()`.

## License

MIT, see [LICENSE](LICENSE).
