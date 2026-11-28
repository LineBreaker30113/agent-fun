# Plan: the coordinator interface

Status: **plan, not built yet.** Written 2026-11-28 for ACS, the agent to be built on this
project, running on the local model (Ollama `qwen3:8b`).

## The problem

LLMs are lazy: they do the main goal and skip the subtasks. Smaller models like qwen3:8b do it
more often.

## The idea

Every agent first lists the subtasks of its goal, each with a size. A tool, the **coordinator
interface**, decides from the sizes and a budget which subtasks get an agent of their own, which
are merged into one shared sub-agent, and which the agent does itself. The agent then does its own
part, the sub-agents' results come back, and everything is merged into one place.

The coordinator also takes over what a small local model does badly: arithmetic, bookkeeping,
keeping the checklist, and checking results (see [Fixes for qwen3:8b](#fixes-for-qwen38b)).

## Sizes

- The main agent states the size of its whole task, for example 55.6. (Fixing it at 100 would make
  every size read as "% of the whole job"; either works, only ratios matter.)
- Every agent lists its subtasks with their sizes in the same unit, for example 15, 10.6, 11, 6
  and 13. Each subtask is smaller than the task, so its negligibility (task size / subtask size) is
  always above 1.
- A sub-agent receives its size along with its task and doesn't estimate it again, so the unit
  stays the same down the whole tree.
- If the listed sizes add up to more than the task, the coordinator scales them all down in
  proportion, so small estimation errors disappear instead of adding up. What the list leaves
  out (sizes adding up to less) is the agent's own work, such as merging the results.

## The decision: launch, merge, or keep

The **budget** is the number of sub-agents the whole tree may have. It flows down the tree in
proportion to size: a piece of size `s` from an agent of size `S` with budget `b` gets the budget
share `b·s/S`. A launched sub-agent pays 1 for itself and passes the rest down.

```
decide(S, b, subtasks):                     S = this agent's size, b = its budget
    if sum(subtasks) > S: scale them down to add up to S
    T = e · S / b                           threshold: a piece is worth an agent when its budget share is at least e
    launch = every subtask with size ≥ T, biggest first
    take the rest, smallest first, and fill a bundle until it reaches T:
        launch the bundle as ONE merged sub-agent, start the next bundle
    keep = the last bundle that didn't reach T (less than T in total): done by this agent itself
    each launched piece of size s gets the budget  b·s/S − 1
```

**The example** (task 55.6, budget 12): T = e · 55.6 / 12 = **12.59**

| Subtask | Decision | Why |
|---|---|---|
| 15 | launches, budget 2.24 | ≥ 12.59 |
| 13 | launches, budget 1.81 | ≥ 12.59 |
| 6 + 10.6 | merged into one sub-agent (16.6), budget 2.58 | smallest first: 6 alone is too small, 6 + 10.6 reaches 12.59 |
| 11 | the main agent does it | alone it can't reach 12.59 |

Here the three sub-agents can't launch any of their own, because a launch needs a budget share of
at least e (≈ 2.72), and their budgets are below that.

**Properties**

- **No randomness.** The same sizes always give the same decisions.
- **The budget is a hard limit.** A launched piece uses 1 and passes at most the rest of its share
  on, so a tree never has more sub-agents than the budget. This holds by construction, and in
  30,000 simulated trees none went over.
- **Branches are limited.** An agent's launches and bundles are each at least T, so it can have at
  most S/T = b/e of them, however many subtasks it lists.
- **Every agent's own part is small.** What an agent keeps is less than T, so it can do its own
  part thoroughly.
- **Depth is limited** by the budget, since each level pays 1 per agent, plus a hard cap (6).
- **Listing is free.** Small subtasks are merged or kept, never dropped, so an agent loses nothing
  by listing every subtask it sees. The complete list is what fights laziness.

The earlier "sub-agent degree" and the launch chance are no longer needed for the decision. If you
want to see the degree, the coordinator can still compute it: with sizes, the degree recursion
`(d + e⁻¹)·n` works out to *(sum of all ancestors' sizes) / (e × own size)*.

## Budget and depth

Simulated with random plans (3–8 subtasks per agent, uneven sizes), depth capped at 6, 5,000 runs
per budget:

| Budget | Sub-agents used (median / max) | Depth (median / max) |
|---|---|---|
| 12 | 4 / 6 | 2 / 4 |
| 30 | 10 / 14 | 3 / 5 |
| 100 | 33 / 41 | 4 / 6 |
| 300 | 94 / 113 | 5 / 6 |
| 1000 | 291 / 343 | 6 / 6 |

About a third of the budget gets used: the rest is the price of the guarantee. **Level-6
coordination needs a budget of about 300–1000**, so roughly 100–300 sub-agent runs. That is free
on the local model, and on one machine they run one after another, so expect hours.

Possible later change: hand a sub-agent's unused budget back for its later siblings. Still no
randomness, but decisions would then depend on how earlier branches went.

## The interface the agent sees

Three tools with flat arguments, each described in one line with an example:

1. **`plan_subtasks(subtasks: [{title, size, details}], task_size)`**: `task_size` only for the
   main agent; a sub-agent's size comes with its task. The coordinator decides as above, launches
   the agreed sub-agents and bundles right away (one call less for a small model), and answers
   with each one's short result plus "Now do your own items: …".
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
| Arithmetic and keeping numbers consistent | All math in Java: scaling sizes, thresholds, budgets. The model only compares its subtasks with each other. |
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

- **`core/Coordinator`** (new): the tree (sizes, budgets, checklist, results), `decide`, launching
  sub-agents, the YES/NO check, the merged record.
- **Sub-agents:** new `ModelAgent` instances with an empty history and a sub-agent prompt, run on
  the worker thread inside the tool call. Sequential runs suit one local Ollama anyway.
- **`Tools`:** the three tool definitions, handled by the `Coordinator`.
- **Barrier (`api/`):** events need to say which sub-agent they come from (a path like `1.2.1`),
  because `Role` only knows Agent and Optimizer today. The User page's Steps column could then
  show the tree, and the Agent page could filter by sub-agent.
- **Saving:** the tree and the record go into the conversation file, like the events.
- **Checks:** canned coordinator replies on the fake server; a check that the example gives exactly
  the table above, and one that random trees never exceed the budget.

## Open questions

- Should the main agent's size be fixed at 100, or chosen by the model?
- Hand unused budget back to later siblings, or keep the strict, simpler version?
- Which settings belong on the Agent page: budget, depth cap, the YES/NO check on or off?
