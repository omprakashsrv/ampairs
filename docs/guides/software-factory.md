# Software factory

An agent turns a labelled issue into a pull request, and a second agent reviews it. You decide what gets
built and what gets merged.

```
you: file issue + label agent:build
  -> builder: change, tests, pull request, green CI
  -> reviewer (separate session, sees only the issue and the code): one review
  -> builder: fixes, at most two rounds
  -> you: read, merge
```

File every task in `omprakashsrv/ampairs`, also for the app. The builder changes either repository or both.

## Labels

| Label | On | Set by | Meaning |
|---|---|---|---|
| `agent:build` | issue | you | Start building |
| `agent:working` | issue | builder | In progress |
| `agent:question` | issue | builder | Needs your answer; then add `agent:build` again |
| `agent:ready` | issue | builder | CI green, no blocking findings: your turn |
| `agent:review` | pull request | builder or you | Start a review. The reviewer removes it |

To stop a run, stop its session at claude.ai/code. To pause the factory, pause both cloud tasks at
claude.ai/code/routines.

## What goes in

Bugs and small changes. The builder asks for a spec when a task needs a new screen, table, module or
endpoint. It only builds issues that **you wrote and labelled**, because anyone can write an issue here.

## What protects `main`

Instructions guide an agent, but they do not stop it. The rulesets do: a pull request and green required
checks, with nobody on the bypass list. Agents post under your GitHub account, so they can do what your
account can do. Set the rulesets up before you add the triggers.

Cloud tasks run on your Claude plan. Each issue costs one long session and one to three short ones.

## Setup

The two cloud tasks, **Factory builder** and **Factory reviewer**, use the *Ampairs* environment with both
repositories. Their rules are in `.claude/skills/factory-build` and `.claude/skills/factory-review` on
`main`. Triggers, set at claude.ai/code/routines:

| Task | Repository | GitHub event | Filter |
|---|---|---|---|
| Factory builder | `ampairs` | Issue labeled | none available; the builder checks the label itself |
| Factory reviewer | `ampairs` and `ampairs-app` | Pull request labeled | Labels contains `agent:review` |
