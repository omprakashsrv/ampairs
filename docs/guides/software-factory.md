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

- Only you can start it, and it sees only your posts, its own and those of the agents. What other people write is left out.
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
| `agent:build` | issue | you | Start building |
| `agent:working` | issue | builder | In progress |
| `agent:question` | issue | builder | Needs your answer; then add `agent:build` again |
| `agent:ready` | issue | builder or tester | CI green, no blocking findings, tested if the tester is set up: your turn |
| `agent:review` | pull request | builder or you | Start a review. The reviewer removes it |
| `agent:test` | pull request | builder or you | Try it in the real app. The tester removes it |

To stop a run, stop its session at claude.ai/code. To pause the factory, pause both cloud tasks at
claude.ai/code/routines.

## What goes in

Bugs and small changes. The builder asks for a spec when a task needs a new screen, table, module or
endpoint. It only builds issues that **you labelled** and that you or an agent wrote, because anyone can write an issue
here. An agent cannot start a build once it has an account of its own.

## What protects `main`

Instructions guide an agent, but they do not stop it. The rulesets do: a pull request and green required
checks, with nobody on the bypass list. Set the rulesets up before you add the triggers. Agents
can do whatever the GitHub account they use can do.

## A GitHub account for the agents

Without this, everything an agent posts appears under your name. With it, you see who said what, only you can
start a build, and you can approve the agents' pull requests, which GitHub does not allow for your own.

Merge or close the open pull requests first. Then:

1. Create a second GitHub account, with its own e-mail address and two-factor login. GitHub allows one free
   account for automation next to your own.
2. Invite it as a collaborator to `ampairs` and `ampairs-app`, and accept as that account. Collaborators can
   push and merge, but not change settings or rulesets.
3. Signed in to GitHub as that account, connect it at <https://claude.ai/connect-github>. It is used by all
   your cloud sessions, so invite it to other repositories you use there.
4. Agents on your computer: `gh auth login` and `gh auth setup-git` as that account, only for the user that
   runs them.
5. Optional: require one approval in both rulesets, so that nothing is merged without you. You could then no
   longer merge pull requests that you open yourself; the agents would have to open them all.
6. File a small issue, add `agent:build` yourself, and check the name on the pull request and the review.

Keep `omprakashsrv` as the owner in the rules: it is the account whose label and comments count. To go back,
connect your own account again; nothing else has to change.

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

Needed: Claude Code signed in to your plan, `git`, `gh` signed in as the account the agents use (then run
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
