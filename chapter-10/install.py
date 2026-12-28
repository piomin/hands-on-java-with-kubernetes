#!/usr/bin/env python3
"""Install the k8s skills and agents from this directory into a project.

Usage:
    python3 install.py claude   [TARGET]   skills -> TARGET/.claude/skills, agents -> TARGET/.claude/agents
    python3 install.py opencode [TARGET]   skills -> TARGET/.agents/skills, agents -> TARGET/.opencode/agents (translated)
    python3 install.py generic  [TARGET]   skills -> TARGET/.agents/skills only (Agent Skills layout)

TARGET is the project directory (default: current directory). Use your home directory to install for all projects
where the tool reads user-level skill directories.

The Claude Code plugin layout (.claude-plugin/, skills/, agents/) in this directory needs no installation:
    claude --plugin-dir chapter-10

Skills are plain Agent Skills (SKILL.md with name and description), copied unchanged. Agents are written in the
Claude Code format (the source of truth). For OpenCode they are translated: the tool list becomes a permission
block that denies editing and cluster-changing shell commands where the agent must not do that.
"""
import argparse
import re
import shutil
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent

# Shell commands that change a cluster or publish an image. Denied for every agent.
CLUSTER_WRITES = [
    "kubectl apply*", "kubectl create*", "kubectl delete*", "kubectl patch*", "kubectl edit*",
    "kubectl replace*", "kubectl scale*", "kubectl label*", "kubectl annotate*", "kubectl rollout restart*",
    "kubectl rollout undo*", "kubectl exec*", "kubectl cp*", "kubectl port-forward*", "kubectl run*",
    "kubectl drain*", "kubectl cordon*",
    "helm install*", "helm upgrade*", "helm uninstall*", "helm rollback*",
    "skaffold *", "istioctl install*", "istioctl uninstall*", "minikube start*", "minikube delete*",
    "kind create*", "kind delete*", "docker push*", "podman push*", "argocd app sync*", "vault write*",
    "mvn*kubernetes.deploy=true*", "mvn*dekorate.deploy=true*",
]

READ_ONLY_ALLOW = [
    "ls*", "cat*", "grep*", "rg*", "find*", "head*", "tail*", "git status*", "git diff*", "git log*",
]

REVIEWER_ALLOW = READ_ONLY_ALLOW + ["helm template*", "helm lint*", "kubectl apply --dry-run=client*"]

TROUBLESHOOTER_ALLOW = READ_ONLY_ALLOW + [
    "kubectl config current-context*", "kubectl get*", "kubectl describe*", "kubectl logs*", "kubectl events*",
    "kubectl top*", "kubectl rollout status*", "kubectl rollout history*", "kubectl auth can-i*",
    "istioctl analyze*", "istioctl proxy-status*", "istioctl version*", "helm list*", "helm get*", "helm status*",
]
# Secret values must never be read.
SECRET_READS = ["kubectl get secret*", "kubectl get secrets*", "kubectl get * secret*"]

# agent name -> (edit permission, ordered bash rules; the last matching rule wins)
AGENT_POLICY = {
    "k8s-app-builder": ("allow", [("*", "allow")] + [(c, "deny") for c in CLUSTER_WRITES + SECRET_READS]),
    # deny first, allow after: "kubectl apply --dry-run=client*" must win over "kubectl apply*"
    "k8s-manifest-reviewer": ("deny", [("*", "ask")] + [(c, "deny") for c in CLUSTER_WRITES]
                              + [(c, "allow") for c in REVIEWER_ALLOW]),
    "k8s-troubleshooter": ("deny", [("*", "ask")] + [(c, "allow") for c in TROUBLESHOOTER_ALLOW]
                           + [(c, "deny") for c in CLUSTER_WRITES + SECRET_READS]),
}


def copy_tree(src: Path, dst: Path) -> None:
    if dst.exists():
        shutil.rmtree(dst)
    shutil.copytree(src, dst)


def install_skills(dest_root: Path) -> list[str]:
    names = []
    for skill in sorted((HERE / "skills").iterdir()):
        if (skill / "SKILL.md").exists():
            copy_tree(skill, dest_root / skill.name)
            names.append(skill.name)
    return names


def split_frontmatter(text: str) -> tuple[dict, str]:
    m = re.match(r"---\n(.*?)\n---\n(.*)", text, re.S)
    if not m:
        raise ValueError("agent file without frontmatter")
    fm = {}
    for line in m.group(1).splitlines():
        k, _, v = line.partition(":")
        fm[k.strip()] = v.strip()
    return fm, m.group(2)


def yaml_str(s: str) -> str:
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def to_opencode(agent_file: Path) -> str:
    fm, body = split_frontmatter(agent_file.read_text())
    name = fm["name"]
    edit, bash = AGENT_POLICY[name]
    lines = ["---", f"description: {yaml_str(fm['description'])}", "mode: subagent", "permission:",
             f"  edit: {edit}", "  bash:"]
    lines += [f"    {yaml_str(pattern)}: {action}" for pattern, action in bash]
    lines += ["---", ""]
    return "\n".join(lines) + body


def install_claude(target: Path) -> None:
    skills = install_skills(target / ".claude" / "skills")
    agents_dir = target / ".claude" / "agents"
    agents_dir.mkdir(parents=True, exist_ok=True)
    for f in sorted((HERE / "agents").glob("*.md")):
        shutil.copy2(f, agents_dir / f.name)
    print(f"Claude Code: {len(skills)} skills and agents installed under {target / '.claude'}")


def install_opencode(target: Path) -> None:
    skills = install_skills(target / ".agents" / "skills")
    agents_dir = target / ".opencode" / "agents"
    agents_dir.mkdir(parents=True, exist_ok=True)
    for f in sorted((HERE / "agents").glob("*.md")):
        (agents_dir / f.name).write_text(to_opencode(f))
    print(f"OpenCode: {len(skills)} skills in {target / '.agents' / 'skills'}, agents in {agents_dir}")


def install_generic(target: Path) -> None:
    skills = install_skills(target / ".agents" / "skills")
    print(f"Generic: {len(skills)} skills in {target / '.agents' / 'skills'}")
    print("Agents are plain markdown prompts in agents/; for tools without subagents, "
          "paste one as the task prompt of a fresh session.")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("tool", choices=["claude", "opencode", "generic"])
    ap.add_argument("target", nargs="?", default=".", help="project directory (default: .)")
    args = ap.parse_args()
    target = Path(args.target).expanduser().resolve()
    if not target.is_dir():
        print(f"target is not a directory: {target}", file=sys.stderr)
        return 1
    {"claude": install_claude, "opencode": install_opencode, "generic": install_generic}[args.tool](target)
    return 0


if __name__ == "__main__":
    sys.exit(main())
