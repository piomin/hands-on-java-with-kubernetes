# Chapter 10: AI Toolkit for Java on Kubernetes

This directory is not a sample application. It is a set of **skills** (instructions an AI coding assistant loads on demand) and **subagents** (specialised assistants with their own context) that package what chapters 1-9 teach. It works with Claude Code (the primary target, also available as a plugin) and with other assistants that read the open Agent Skills format, such as OpenCode.

The idea comes from the introduction of the book: an assistant follows the conventions of the framework, but it does not know your cluster. Somebody has to check that the generated `Deployment` has probes and resource limits, that the application shuts down gracefully, and that secrets are handled safely. These skills put that checklist in front of the assistant while it writes the code, and the reviewer agent checks it afterwards.

## What is inside

| Skill | Book chapters | Use it to |
|-------|---------------|-----------|
| `k8s-baseline` | 0-4, 7 | Start here. Create or harden a Spring Boot or Quarkus service: image build (Jib, Buildpacks), probes and graceful shutdown, `ConfigMap`/`Secret`, requests and heap sizing, native images, logs and Prometheus metrics, local cluster and the inner loop (Skaffold, dev mode, mirrord). Holds the baseline versions and golden templates. |
| `k8s-runtime` | 3, 6, 7, 8 | Platform features: autoscaling (HPA, Knative, KEDA, in-place resize), Istio (traffic shifting, tracing, retries, circuit breaking), Kubernetes API access from the app (Spring Cloud Kubernetes, Quarkus Kubernetes Config, Stork). |
| `k8s-security` | 5 | cert-manager, trust-manager, HTTPS and mTLS, Vault, Secrets Store CSI Driver, rotation, dynamic database credentials. |
| `k8s-delivery` | 9 | Tekton pipeline, Argo CD `ApplicationSet`, Helm chart, Sealed Secrets, Atlas, Testcontainers with Kubedock. |
| `k8s-review` | all | Production-readiness checklist with severities. Used by the reviewer agent, also usable directly. |

`k8s-baseline` and `k8s-runtime` are short routers. The details sit in their `references/` directories (for example `skills/k8s-baseline/references/health-lifecycle.md`), which the assistant reads only when the task needs them.

| Subagent | Why a subagent |
|----------|----------------|
| `k8s-app-builder` | Implements the application-side changes in one pass and keeps the build output out of the main conversation. Never touches a cluster. |
| `k8s-manifest-reviewer` | A fresh pair of eyes. Reviews code and manifests against `k8s-review`, offline (`helm template`, `--dry-run=client`), and does not edit files. |
| `k8s-troubleshooter` | `describe` and `logs` output is noisy. Returns evidence and a proposed fix, using read-only `kubectl` / `istioctl`. |

Skills do the work; agents exist where isolation helps. You do not need the agents to use the skills.

## Install

Pick the tool you use. The skills are the same files everywhere.

| Tool | Command | Result |
|------|---------|--------|
| Claude Code (plugin) | `claude --plugin-dir chapter-10` | Skills and agents for this session. Skills appear namespaced, for example `java-k8s:k8s-baseline`. |
| Claude Code (copy) | `python3 chapter-10/install.py claude <project>` | `<project>/.claude/skills` and `<project>/.claude/agents`. |
| OpenCode | `python3 chapter-10/install.py opencode <project>` | Skills in `<project>/.agents/skills`, agents translated into `<project>/.opencode/agents`. |
| Any tool that reads `.agents/skills/` | `python3 chapter-10/install.py generic <project>` | Skills only. |

Use your home directory as `<project>` to install for every project, where the tool reads user-level directories. Re-running the installer replaces the installed copies.

Tools without subagent support (or without skills at all): the files are plain markdown. Give the assistant `skills/k8s-baseline/SKILL.md` as context, or paste an agent file as the prompt of a fresh session.

### What was verified

- **OpenCode 1.18**: the installer output was checked with `opencode debug skill` (all five skills are discovered from `.agents/skills`) and `opencode debug agent <name>` (the agent permissions are applied on top of a global `"permission": "allow"`, so the read-only agents are denied edits and cluster-changing commands).
- **Claude Code**: the plugin manifest, frontmatter and cross-references are validated, but the plugin was not loaded in a live session while writing this chapter.
- **Other tools** that implement the Agent Skills format should pick up `.agents/skills/`; check your tool's documentation for the directories it reads.

### How the agents stay read-only

The agent files carry their rules as instructions in the text, so every tool sees them. On top of that:

- **OpenCode**: `install.py` turns the rules into `permission` entries. The reviewer and the troubleshooter get `edit: deny` and a command list: `kubectl apply`, `delete`, `helm install`, `skaffold` and similar are denied, and reading `Secret` values is denied for the troubleshooter. This is enforced by the tool.
- **Claude Code**: the reviewer and the troubleshooter have no edit tools, but their shell access is limited only by the instructions. For a hard guarantee add deny rules to your permissions, for example `Bash(kubectl apply:*)`, `Bash(kubectl delete:*)`, `Bash(helm install:*)`, `Bash(helm upgrade:*)`, and keep the default of asking before shell commands.

## How to work with it

1. Ask for the outcome, for example: *"Create a Spring Boot REST API with PostgreSQL that is ready for Kubernetes."* The `k8s-baseline` skill triggers, reads the references it needs, and `k8s-app-builder` can implement it.
2. Ask `k8s-manifest-reviewer` to review the result. Fix the `BLOCKER` and `MAJOR` findings.
3. Deploy to a local Minikube **one step at a time**. Every skill that touches a cluster tells the assistant to propose a command, wait for approval and report before the next one. This is deliberate: a single batched `helm install` or `kubectl apply` hides the order of the steps, which is exactly what the book teaches.
4. When something breaks, ask `k8s-troubleshooter`.

## Conventions shared by all skills

- Baseline: Java 25, Spring Boot 4.0, Quarkus 3.x, Kubernetes 1.37, Minikube on Docker as the verified local cluster. Exact tool versions are in `skills/k8s-baseline/versions.md`.
- Spring HTTP clients: `RestClient` or declarative `@HttpExchange` interfaces. Not `RestTemplate`, not OpenFeign.
- PostgreSQL on a cluster: the CloudPirates chart from `oci://registry-1.docker.io/cloudpirates/postgres` (the Bitnami images are no longer freely available with fixed tags).
- No `latest` tags in anything that reaches a shared cluster.
- Ask before outward-facing actions: pushing images, installing charts, applying manifests, deleting anything.

## Keeping it in sync with the book

The skills summarise the book; the book and the code in `chapter-1` ... `chapter-9` are the source of truth. When a version or a property changes there, change it here in the same pull request. `skills/k8s-baseline/versions.md` is the single place for versions. Rules for editing this directory are in `AGENTS.md`.
