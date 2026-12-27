# AGENTS.md: chapter 10 (AI toolkit)

This directory contains a set of skills and subagents for building Java applications on Kubernetes. It is written for Claude Code first (it is also a Claude Code plugin) but is not tied to it. There is no Maven module and no application code here; the root `pom.xml` does not list `chapter-10`.

Layout:

- `skills/<name>/SKILL.md`: Agent Skills (open format: `SKILL.md` with `name` and `description` frontmatter), plus `references/` and `templates/`. Same files for every tool.
- `agents/<name>.md`: subagents, written in the Claude Code format (the source of truth).
- `.claude-plugin/plugin.json`: makes the directory a Claude Code plugin.
- `install.py`: installs the skills and agents into a project for Claude Code, OpenCode, or any tool that reads `.agents/skills/`. It translates the agents for OpenCode.

## Rules for agents editing this directory

- The book and the code in `chapter-1` ... `chapter-9` are the source of truth. A skill summarises them; it must not contradict them. If you find a disagreement, fix the skill and mention the book or code location in your report.
- Versions live only in `skills/k8s-baseline/versions.md`. Other skills refer to it instead of repeating numbers, except where a version is part of a command the reader types.
- Keep the number of skills small (currently 5: `k8s-baseline`, `k8s-runtime`, `k8s-security`, `k8s-delivery`, `k8s-review`). New material goes into an existing skill as a file in its `references/` directory, linked from its `SKILL.md`; add a skill only for a distinct trigger. A `SKILL.md` stays short (aim for under 200 lines); long guides go to `references/`, long templates to `templates/`.
- Keep the content tool-neutral. Do not name a specific assistant, its tools, or its slash commands in skill or agent bodies ("load the skill", "read the file", "the shell"). Tool-specific instructions belong only in `README.md`, `install.py` and the frontmatter of the agent files.
- Skill names are `k8s-<topic>` so they stay unambiguous in tools that have no plugin namespace. Frontmatter: `name` equals the directory name (lowercase, hyphens, at most 64 characters); `description` starts with what the skill does and says when to use it, with the words a user would actually type (at most 1024 characters).
- Cross-reference notation: `k8s-<skill>` is a skill, `k8s-<skill>/<reference>` is `skills/k8s-<skill>/references/<reference>.md`.
- Skills that touch a cluster keep the "Cluster actions" rule: one step at a time, propose the command, wait for approval, report, then continue.
- Agents that must not change a cluster keep their rules in two places that must agree: the instructions in the agent body, and the command policy in `install.py` (`AGENT_POLICY`), which becomes enforced permissions in OpenCode. Change both together. Do not widen either without the owner's approval.
- Every YAML and JSON snippet and template must parse. Validate before finishing (for example with Ruby: `ruby -ryaml -e 'YAML.load_stream(File.read(ARGV[0]))' <file>`).
- After changing `install.py` or an agent, run it into a scratch directory and check the result: `python3 install.py opencode <dir>`, then `opencode debug skill` and `opencode debug agent <name>` in that directory.
- Do not add `target/` or generated files. Do not commit a generated copy of the skills or agents.

## Using these files with Claude Code

Claude Code reads `CLAUDE.md`, not `AGENTS.md`. To make it follow this file, add a one-line `CLAUDE.md` containing `@AGENTS.md`.
