@AGENTS.md

## Antigravity CLI (`agy`) Delegation
You have access to Google Antigravity CLI (`agy`) in the terminal via the Bash tool. Use it as a subagent for heavy multi-file refactors, architectural analysis, or complex debugging.

### How to invoke
Run `agy` in non-interactive headless mode, inside a `git wt` worktree:
```bash
command agy -p "<detailed prompt>" --mode accept-edits
```

- Call `command agy`: the shell aliases `agy` to `--dangerously-skip-permissions`.
- Headless mode denies shell commands and aborts the run. Tell it in the prompt to use only file read, search and edit tools.
- Review its diff and run the checks yourself before accepting the work.
- On a 429 "quota reached" error, do the work yourself and say so. The user can switch accounts with `agy login`.
