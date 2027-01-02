# Software factory

An agent turns a labelled issue into a pull request, and a second agent reviews it. You decide what gets
built and what gets merged.

```
you: file issue + label agent:build
  -> builder: change, tests, pull request, green CI
  -> reviewer (separate session, sees only the issue and the code): one review
  -> builder: fixes, at most two rounds
  -> tester (optional, on your computer): uses the real app, posts what happened
  -> you: read, merge
```

File every task in `omprakashsrv/ampairs`, also for the app. The builder changes either repository or both.

## Discussing an idea first

Write `@claude` in an issue or in a comment on it. Claude reads the code of both repositories and answers in
the same issue, usually with a recommendation and a few questions. Go on for as long as you like; every message
to it needs `@claude`. Ask for the plan when you agree. Then add `agent:build`: the builder follows the last
plan that was there when you added the label.

### Big features

Something too big for one pull request also stays in one issue. The planner splits it into numbered parts, each
small enough to build, review and merge on its own.

1. Discuss it with `@claude` and ask for the plan.
2. Add `agent:build`. This approves the plan, and the builder makes part 1.
3. Merge part 1, all its pull requests. Then add `agent:build` again for part 2, and so on. The last part
   closes the issue.

One label builds one part, so nothing goes on without you. Add the label only after the merge; the builder
takes off a label that comes too early. To change the parts that are left, write `@claude` in the issue. Your
next label approves the new plan.

### Good to know

- Only you can start it, and it sees only your posts and its own. What other people write is left out.
- It can read and answer, nothing else. Its comments come from `github-actions`, not from your account.
- 👀 on your message means that it is working.
- It does not answer in pull requests. The builder reads your comments there.
- The discussion is public. Leave out customer data, secrets and unfixed security problems.

The workflow is `.github/workflows/discuss.yml` and its rules are in `.claude/skills/factory-discuss`. Setup, once:

1. On your computer, run `claude setup-token` and sign in. It prints a token for your Claude plan.
2. Save it at <https://github.com/omprakashsrv/ampairs/settings/secrets/actions> as `CLAUDE_CODE_OAUTH_TOKEN`.
   Never paste it into a chat, an issue or a file.

Every answer uses your Claude plan. To switch it off, disable the workflow on the repository's Actions page.

## Labels

| Label | On | Set by | Meaning |
|---|---|---|---|
| `agent:build` | issue | you | Start building; for a plan with parts, build the next part |
| `agent:working` | issue | builder | In progress |
| `agent:question` | issue | builder | Needs your answer; then add `agent:build` again |
| `agent:ready` | issue | builder or tester | CI green, no blocking findings, tested if the tester is set up: your turn |
| `agent:review` | pull request | builder or you | Start a review. The reviewer removes it |
| `agent:test` | pull request | builder or you | Try it in the real app. The tester removes it |

To stop a run, stop its session at claude.ai/code. To pause the factory, pause both cloud tasks at
claude.ai/code/routines.

## What goes in

Bugs and small changes need only an issue. A new screen, table, module or endpoint needs a plan that you
approved, or the builder asks first. It only builds issues that **you wrote and labelled**, because anyone can write an issue here.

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

## Running it on your own computer

Two Claude Code sessions can replace the two cloud tasks. GitHub cannot start a local session, so each one
looks for work every ten minutes, and only while the computer is awake and the session is open.

Use **either** the cloud tasks **or** the local sessions. Pause the cloud tasks first; otherwise both can take
the same issue.

Needed: Claude Code signed in to your plan, `git`, `gh` signed in as `omprakashsrv` (then run
`gh auth setup-git`, so that `git push` uses that login), JDK 21, the Android SDK
(platform 37, `ANDROID_HOME` set) and Docker running. iOS is compiled by CI.

1. Give each agent its own copy of both repositories. Never use the copy you work in.

   ```bash
   for role in builder reviewer; do for repo in ampairs ampairs-app; do git clone https://github.com/omprakashsrv/$repo.git ~/factory/$role/$repo; done; done
   ```

2. Builder, in one terminal:

   ```bash
   cd ~/factory/builder/ampairs && claude --add-dir ../ampairs-app --permission-mode auto
   ```

   Then type `/loop 10m /factory-build`.

3. Reviewer, in a second terminal:

   ```bash
   cd ~/factory/reviewer/ampairs && claude --add-dir ../ampairs-app --permission-mode auto
   ```

   Then type `/loop 10m /factory-review`.

The folders above are only an example. The two repositories can be anywhere, also apart from each other, as
long as each agent has its own copies. Start the session in the agent's copy of `ampairs`, because the skills
are there, and give the path of its copy of `ampairs-app`:

```bash
cd /path/to/builder-backend && claude --add-dir /another/path/builder-app --permission-mode auto
```

A third agent can test pull requests in the real Android app: [device-testing.md](device-testing.md).

A loop ends when you close its session, and after 30 days. Start it again the same way: the builder reads
from GitHub where it was.

Local agents can reach everything your user account can, including your `gh` login. Run them as a separate
user without production credentials if you can, and set up the rulesets first.
