# GitHub Issues

Use `gh` from this checkout to work with `bassam-alaraby/geeb`.
Publish specs and tickets as GitHub issues.

- Create an issue with `gh issue create --title "..." --body-file -`.
- Fetch a ticket with `gh issue view <number> --json number,title,body,labels,comments`.
- List open issues with `gh issue list --state open`. Filter with `--label`.
- Comment with `gh issue comment <number> --body "..."`.
- Change labels with `gh issue edit <number> --add-label "..."` or `--remove-label "..."`.
- For completed work, apply `done` and close with `gh issue close <number> --comment "..."`.

**PRs as a request surface: no.**

## Wayfinder

Use one `wayfinder:map` issue for notes, decisions and open questions.
Create child issues with `--parent <map>` and label each `wayfinder:research`,
`wayfinder:prototype`, `wayfinder:grilling` or `wayfinder:task`.
If sub-issues are unavailable, use a task list on the map and start each
child with `Part of #<map>`.

Use GitHub issue dependencies for blockers. If unavailable, list blockers
in a `Blocked by: #<number>` line. Take the first open, unassigned child
in map order whose blockers are all closed. Claim it with
`gh issue edit <number> --add-assignee @me` before making other changes.
Comment with the outcome, mark the ticket done, close it and link the
decision from the map.
