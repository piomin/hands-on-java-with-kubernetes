---
name: k8s-delivery
description: Build the CI/CD for a Java app inside Kubernetes - Tekton pipeline (git-clone, Maven tests, SonarQube, Jib image build, Grype scan, Testcontainers with Kubedock) and Argo CD GitOps delivery (ApplicationSet per environment, Helm chart, Sealed Secrets, Atlas database schema). Use for "pipeline", "Tekton", "Argo CD", "GitOps", "promote to prod", "encrypt secrets in Git".
---

# CI/CD on Kubernetes: Tekton and Argo CD

Goal: CI runs as pods, CD pulls from Git, and both live in the cluster with no external runners (book chapter 9). The key rule: **separate CI from CD**.

```
app repository --Tekton--> image in registry
config repository <--Argo CD pulls-- cluster (test auto-sync; stage, prod manual)
```

- CI (Tekton) works with the application repository only, ends at "image pushed". It contains no platform configuration beyond what the inner loop needs.
- CD (Argo CD) watches the configuration repository, which is the single source of truth. Promotion = a Git change (the image tag in an environment's values file), then a sync.

## Tekton

```shell
kubectl apply -f https://infra.tekton.dev/tekton-releases/pipeline/previous/v1.15.0/release.yaml
brew install tektoncd-cli
kubectl create ns pipelines
tkn hub install task git-clone -n pipelines      # also: maven, sonarqube-scanner, jib-maven, grype
```

Install one thing at a time; check `kubectl get pods -n tekton-pipelines`. A dashboard is optional (`tekton-dashboard`, port 9097). Pin its version instead of `latest`.

Pipeline order (each `Task` runs as a pod, steps as containers, a `PersistentVolumeClaim` workspace shares the sources):

| Task | Catalog task | Notes |
|------|--------------|-------|
| `git-clone` | `git-clone` | workspace `output`; `subdirectory` for a monorepo |
| `junit-tests` | `maven` | `GOALS: [test]`, `runAfter: git-clone` |
| `integration-test` | custom `mvn-integration-test` | Testcontainers through Kubedock, below |
| `sonarqube` | `sonarqube-scanner` | token and `sonar.qualitygate.wait=true` from a `Secret` mounted as workspace `sonar-settings` |
| `get-version` | custom `maven-get-version` | `mvn help:evaluate -Dexpression=project.version -q -DforceStdout`, emits result `version` |
| `build-and-push-image` | `jib-maven` | `IMAGE: <registry>/<repo>:$(tasks.get-version.results.version)`, `MAVEN_IMAGE` with JDK 25 |
| `scan-image` | `grype` | fails on critical findings; `ARGS: [<image>]` |

Run it with a `PipelineRun` (`generateName`, workspaces `source-dir` via `volumeClaimTemplate` of 1Gi, `sonar-settings` from the `Secret`). Watch: `tkn pipelinerun list -n pipelines`, `tkn pipelinerun describe <name>`.

Credentials (never in the pipeline YAML):
- Registry: a robot account with `write` on one repository; its pull-secret applied to the namespace and added to the `ServiceAccount` the run uses: `kubectl patch serviceaccount default -p '{"secrets":[{"name":"<secret>"}]}' -n pipelines`.
- SonarQube/SonarCloud: token in a `Secret` created from `sonar-project.properties`.

### Integration tests with Testcontainers

Keep integration tests out of the default build (surefire `excludes` `**/*IntegrationTests`) and run them in a Maven profile:

```shell
mvn clean verify -Pintegration-test
```

Containers in a pod have no Docker daemon. Options: Testcontainers Cloud, Docker-in-Docker (privileged, heavy), or **Kubedock**, a Docker API shim that turns each Testcontainers request into a pod. Run it as a `sidecars` entry in the test `Task`, share `/var/run` through an `emptyDir`, and set `TESTCONTAINERS_RYUK_DISABLED=true` and `TESTCONTAINERS_CHECKS_DISABLE=true`. Pin the Kubedock image tag.

## Argo CD

```shell
helm repo add argo https://argoproj.github.io/argo-helm
helm install argo-cd argo/argo-cd -n argocd --create-namespace
kubectl port-forward svc/argo-cd-argocd-server -n argocd 8443:443
kubectl -n argocd get secret argocd-initial-admin-secret -o jsonpath="{.data.password}" | base64 -d   # user: admin
```

Do not print the admin password into a report; hand it to the user.

One `ApplicationSet` (list generator) creates an `Application` per environment/namespace. Auto-sync only for `test`; stage and prod need a manual Sync (the approval step).

```yaml
spec:
  goTemplate: true
  generators:
    - list:
        elements:
          - env: test
            autoSync: true
          - env: stage
            autoSync: false
          - env: prod
            autoSync: false
  template:
    metadata:
      name: '<app>-{{ .env }}'
    spec:
      project: default
      destination:
        server: 'https://kubernetes.default.svc'
        namespace: '{{ .env }}'
      source:
        repoURL: '<config repo>'
        path: <chart dir>
        targetRevision: HEAD
        helm:
          valueFiles:
            - 'values-{{ .env }}.yaml'
  templatePatch: |
    {{- if .autoSync }}
    spec:
      syncPolicy:
        automated:
          prune: true
          selfHeal: true
    {{- end }}
```

The database is a second `ApplicationSet` that deploys the CloudPirates chart straight from the OCI registry: `repoURL: registry-1.docker.io/cloudpirates` (**without** `oci://`), `chart: postgres`, `targetRevision: 0.24.1`, `helm.valuesObject.fullnameOverride: postgresql-{{ .env }}`, `syncOptions: [CreateNamespace=true]`.

### The Helm chart for the app

Same chart for all environments; values files differ (`values-test.yaml` ...). Structure: `Chart.yaml`, `templates/{deployment,service,ingress,configmap,sealedsecret,schema}.yaml`, `values*.yaml`. Name every object `{{ .Release.Name }}` so they are consistent. Build the chart to the chapter-3 baseline: probes on the Actuator endpoints, `resources.requests`, the port named `http`. Plain configuration goes in a `ConfigMap` (`appConfig`), sensitive configuration in a sealed secret. Load both with `SPRING_CONFIG_LOCATION` from the mounted files. Make `ingress.enabled` default to false.

### Secrets in Git: Sealed Secrets

```shell
helm repo add sealed-secrets https://bitnami-labs.github.io/sealed-secrets
helm install sealed-secrets sealed-secrets/sealed-secrets -n sealed-secrets --create-namespace
brew install kubeseal
kubeseal -f app-secret.yaml -w app-sealed-secret.yaml \
  --controller-name sealed-secrets --controller-namespace sealed-secrets --scope cluster-wide
```

`kubeseal` encrypts with the controller's public key; only the controller's private key decrypts, so the result is safe in Git. Default scope `strict` binds the name **and** namespace into the ciphertext; a Helm template sets both at install time, so use `--scope cluster-wide` and the annotation `sealedsecrets.bitnami.com/cluster-wide: "true"` (on the `SealedSecret` and in `spec.template.metadata`). Put the ciphertext in each environment's values file as `secretContent`. A decryption error after a rename means the wrong scope. The plain `Secret` input file must never be committed.

### Database schema as code: Atlas operator

```shell
helm install atlas-operator oci://ghcr.io/ariga/charts/atlas-operator
```

An `AtlasSchema` (`db.atlasgo.io/v1alpha1`) in the chart declares the desired schema (`spec.schema.sql` from `databaseSchema` in values) and the credentials (`passwordFrom.secretKeyRef` to the PostgreSQL secret). Add the annotation `argocd.argoproj.io/sync-options: SkipDryRunOnMissingResource=true`, otherwise Argo's dry-run fails when the CRD is not installed yet. Check: `kubectl get atlasschema -n <env>` shows `READY True`, `Applied`. If the app already uses Flyway or Liquibase, keep that and skip Atlas.

## Pitfalls

- `OutOfSync / Missing` for stage and prod is expected until someone presses Sync.
- Never `latest` for the scanner, Kubedock or Maven images in a real pipeline.
- A pipeline should build once and promote the same image; do not rebuild per environment.
- Image tag in values files must be updated by a commit (by hand or a pipeline step), not by `kubectl edit`; `selfHeal` reverts manual changes.

## Cluster actions

Installing Tekton, Argo CD, Sealed Secrets or Atlas, applying a `PipelineRun`, or syncing an `Application` changes the cluster. Ask before each, one step at a time, and never sync stage or prod without an explicit request.
