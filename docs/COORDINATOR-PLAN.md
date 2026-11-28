# Plan: the coordinator interface

Status: **plan, not built yet.** Written 2026-11-28 for ACS, the agent to be built on this
project, running on the local model (Ollama `qwen3:8b`).

## The problem

LLMs are lazy: they do the main goal and skip the subtasks. Smaller models like qwen3:8b do it
more often.

## The idea

Every agent first lists the subtasks of its goal, each with a size. A tool, the **coordinator
interface**, uses the sizes and a threshold to decide which subtasks get an agent of their own,
which are merged into one shared sub-agent, and which the agent does itself. The agent then does
its own part, the sub-agents' results come back, and everything is merged into one place.

The coordinator also takes over what a small local model does badly: arithmetic, bookkeeping,
keeping the checklist, and checking results (see [Fixes for qwen3:8b](#fixes-for-qwen38b)).

## Sizes

- The main agent's task has a size, for example 55.6.
- Every agent lists its subtasks with their sizes in the same unit, for example 15, 10.6, 11, 6
  and 13. Each subtask is smaller than the task, so its negligibility (task size / subtask size) is
  always above 1.
- A sub-agent receives its size along with its task and doesn't estimate it again, so the unit
  stays the same down the whole tree.
- If the listed sizes add up to more than the task, the coordinator scales them all down in
  proportion, so small estimation errors disappear instead of adding up. What the list leaves
  out (sizes adding up to less) is the agent's own work, such as merging the results.
- The threshold is in the same unit as the sizes, so the main task's size has to mean the same
  thing in every run. Either fix it (say at 100, so every size reads as "% of the whole job"), or
  let the model pick it and give the threshold as a share of it.

## The decision: launch, merge, or keep

The **threshold** `T` is the smallest size worth a new sub-agent. It is one constant, the same at
every level of the tree.

```
decide(S, subtasks):                        S = this agent's size, T = the threshold
    if sum(subtasks) > S: scale them down to add up to S
    limit = S / 2                           no sub-agent gets more than half of its parent's task (negligibility ≥ 2)
    launch = every subtask with T ≤ size ≤ limit, biggest first
    take the rest, smallest first, and fill a bundle until it reaches T (never past the limit):
        launch the bundle as ONE merged sub-agent, start the next bundle
    keep = whatever is left: done by this agent itself
```

**The example** (task 55.6, threshold 12, limit 27.8):

| Subtask | Decision | Why |
|---|---|---|
| 15 | launches | 12 ≤ 15 ≤ 27.8 |
| 13 | launches | 12 ≤ 13 ≤ 27.8 |
| 6 + 10.6 | merged into one sub-agent (16.6) | smallest first: 6 alone is too small, 6 + 10.6 reaches 12 |
| 11 | the main agent does it | alone it can't reach 12 |

Here the three sub-agents launch none of their own: each is less than 2 × 12 in size, so any
sub-agent of theirs would be either under the threshold or over half of their task.

**Why the half-size limit (negligibility ≥ 2):** without it, an agent whose size is under 2T can
launch only by handing one sub-agent most of its work, and that sub-agent can do the same. In
simulations without the limit, about half of all sub-agents got more than ¾ of their parent's
task, and every tree ran into the depth cap through such chains. With the limit there were none.
The limit is a setting: 2 is a suggestion, and any minimum negligibility above 1 works.

**Properties**

- **No randomness.** The same sizes always give the same decisions.
- **Fewer agents for bigger thresholds.** Every launch and bundle is at least T, so an agent has
  at most S/T of them, and each level of the tree has at most (main size)/T sub-agents.
- **The tree stops by itself.** An agent smaller than 2T can't launch anything and does its whole
  task itself. Sizes at least halve at every level, so the depth is at most
  log₂(main size / T), plus a hard cap (6).
- **Every agent's own part is small:** less than T, except when the limit stops a bundle.
- **Listing is free.** Small subtasks are merged or kept, never dropped, so an agent loses nothing
  by listing every subtask it sees. The complete list is what fights laziness.

The earlier "sub-agent degree" and the launch chance are no longer needed for the decision. If you
want to see the degree, the coordinator can still compute it: with sizes, the degree recursion
`(d + e⁻¹)·n` works out to *(sum of all ancestors' sizes) / (e × own size)*.

## Threshold and depth

Simulated with the main task at 100, random plans (3–8 subtasks per agent, uneven sizes, up to
15% kept as the agent's own work), the half-size limit, and depth capped at 6. 3,000–5,000 runs per
threshold:

| Threshold (% of the job) | Sub-agents (median / max) | Depth (median / max) | Runs reaching depth 6 |
|---|---|---|---|
| 12 | 5 / 9 | 2 / 3 | 0% |
| 3 | 20 / 29 | 3 / 4 | 0% |
| 1 | 56 / 80 | 4 / 5 | 0% |
| 0.5 | 103 / 146 | 4 / 6 | 1% |
| 0.25 | 190 / 275 | 5 / 6 | 17% |

With real splits, sizes shrink about 3× per level, so **level-6 coordination needs a threshold of
about 0.25% of the job or less, and around 200 sub-agent runs.** That is free on the local model,
and on one machine they run one after another, so expect hours.

## The interface the agent sees

Three tools with flat arguments, each described in one line with an example:

1. **`plan_subtasks(subtasks: [{title, size, details}])`**: a sub-agent's size comes with its
   task; the main task's size is fixed or given once. The coordinator decides as above, launches the
   agreed sub-agents and bundles right away (one call less for a small model), and answers with
   each one's short result plus "Now do your own items: …".
2. **`report_item(item, result)`**: the agent reports one of its own items as done.
3. **`finish(answer)`**: refused while any item is still open. The refusal lists the open items.

After a sub-agent returns, the coordinator asks one narrow question in a fresh, separate model
call: *"Does this result complete: \<the subtask's definition\>? Answer YES or NO and one line
why."* On NO, that sub-agent runs once more with the reason; a second NO marks the result
"unverified" in the merge and in what the user sees.

**Merging into one place:** the coordinator keeps every result in full, in tree order, in one
record saved with the conversation. Parents only see short summaries, and the main agent's final
answer is built from the full record.

## Fixes for qwen3:8b

| Bottleneck | What the coordinator does |
|---|---|
| Arithmetic and keeping numbers consistent | All math in Java: scaling sizes, limits, decisions. The model only compares its subtasks with each other. |
| Skipping subtasks | The checklist lives in the coordinator, not in the model's memory; `finish` is refused while items are open. |
| Losing the goal in a long context | Each sub-agent starts fresh with only its subtask, its size and a one-line parent goal. Every tool result ends with the next step. |
| Malformed tool calls (broken JSON, numbers as strings, missing fields) | Lenient parsing (`"15"` counts as 15); otherwise one specific error with a correct example, never a crash. |
| Accepting weak results | The narrow YES/NO check above, with one redo. Small models do better on narrow questions than on open self-review. |
| Repeating the same call | An identical repeated call gets the current state and the next step instead of running again; calls per agent are capped. |
| Long outputs flooding the parent | Full results go to the record; the parent sees a capped summary. |
| Too many choices at once | Three tools only, flat arguments, one example each. |
| Context window | The model supports 40,960 tokens (`ollama show qwen3:8b`), but Ollama may run it with a smaller window. To check: `ollama ps` while it runs; raise the window in Ollama's settings if needed. |
| Thinking is on by default (`ollama show`: thinking, default true) | To measure: time spent thinking per agent. For bookkeeping turns, qwen3's `/no_think` switch may be enough. |

These structural fixes do more for a small model than rules in the prompt. A short prompt with
concrete "when X, do Y" rules (the earlier `AGENT_PROMPT` draft) is still worth adding next to them.

## Building it in this project

- **`core/Coordinator`** (new): the tree (sizes, checklist, results), `decide`, launching
  sub-agents, the YES/NO check, the merged record.
- **Sub-agents:** new `ModelAgent` instances with an empty history and a sub-agent prompt, run on
  the worker thread inside the tool call. Sequential runs suit one local Ollama anyway.
- **`Tools`:** the three tool definitions, handled by the `Coordinator`.
- **Barrier (`api/`):** events need to say which sub-agent they come from (a path like `1.2.1`),
  because `Role` only knows Agent and Optimizer today. The User page's Steps column could then
  show the tree, and the Agent page could filter by sub-agent.
- **Saving:** the tree and the record go into the conversation file, like the events.
- **Checks:** canned coordinator replies on the fake server; a check that the example gives exactly
  the table above, and one that no sub-agent ever gets more than the limit.

## Open questions

- Fix the main task's size (at 100), or let the model pick it and give the threshold as a share?
- The minimum negligibility for a launch: 2, or another value?
- Which settings belong on the Agent page: threshold, minimum negligibility, depth cap, the YES/NO
  check on or off?
