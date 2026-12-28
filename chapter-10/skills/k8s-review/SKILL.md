---
name: k8s-review
description: Production-readiness checklist for a Spring Boot or Quarkus application and its Kubernetes manifests - probes, shutdown, resources, JVM memory, config and secrets, logs, metrics, security, scaling, delivery. Use to review a Deployment, Helm chart, or app configuration, before a release, or after an AI assistant generated Kubernetes code.
---

# Production-readiness review

Goal: verify what an assistant cannot know about your cluster. A framework produces idiomatic code; somebody has to confirm the pod behaves in production (book introduction, chapter 3). Review read-only. Report, do not fix silently.

## How to review

1. Find the evidence: `pom.xml`, `application.yml|properties`, `src/main/kubernetes/`, `k8s/`, Helm `templates/`, `skaffold.yaml`, pipeline files. For Quarkus also `target/kubernetes/kubernetes.yml` after `mvn clean package` (builds, no deploy).
2. Render Helm: `helm template <chart> -f values-<env>.yaml`. Validate offline: `kubectl apply --dry-run=client -f <file>`. Do not contact the cluster.
3. Go through the checklist. For each item give: `PASS`, a finding with severity, or `N/A` with a reason.
4. Report with file and line, the effect, and the fix with the skill that explains it.

## Severities

- **BLOCKER**: causes outages or exposes secrets. Do not release.
- **MAJOR**: likely incident under load, deployment, or failure. Fix before production.
- **MINOR**: operational cost or hygiene.
- **INFO**: a choice worth confirming.

## Checklist

### Health and lifecycle (`k8s-baseline/health-lifecycle`)

| # | Check | Severity |
|---|-------|----------|
| H1 | Liveness probe exists and checks **no** external dependency (DB, broker, other service). | BLOCKER |
| H2 | Readiness probe exists, checks only critical dependencies. | MAJOR |
| H3 | Startup probe exists, or startup time is known to fit `initialDelaySeconds`. JVM apps should have one. | MAJOR |
| H4 | Management/actuator endpoints are on a separate port and only `health` + `prometheus` exposed (no `*`). | MAJOR |
| H5 | Graceful shutdown: Spring `timeout-per-shutdown-phase` or Quarkus `quarkus.shutdown.timeout` is set, and `preStop` + timeout < `terminationGracePeriodSeconds`. | MAJOR |
| H6 | Dependency connection timeouts are short (pool and broker). | MINOR |

### Resources and JVM (`k8s-baseline/jvm-resources`)

| # | Check | Severity |
|---|-------|----------|
| R1 | Memory request **and** limit set. | BLOCKER |
| R2 | CPU request set (HPA and scheduling depend on it). | MAJOR |
| R3 | Heap is sized against the limit (`MaxRAMPercentage` <= 75, or Paketo calculator with enough memory). With Jib and no flag the heap is 25%. | MAJOR |
| R4 | Memory request equals limit, or the difference is a conscious choice. | MINOR |
| R5 | A CPU limit, if set, is not so low that startup is throttled; consider none. | MINOR |

### Configuration and secrets (`k8s-baseline/config-secrets`, `k8s-security`)

| # | Check | Severity |
|---|-------|----------|
| C1 | No password, token or key in the image, `application.*`, or a committed manifest. Plain `Secret` YAML with a real value in Git. | BLOCKER |
| C2 | Credentials arrive through `secretKeyRef`, a mounted `Secret`, CSI or Vault. | MAJOR |
| C3 | Environment-specific values are not baked into the image. | MAJOR |
| C4 | TLS is not disabled or trust-all outside a lab; certificates come from cert-manager with rotation. | MAJOR |
| C5 | Each app has its own `ServiceAccount`, and RBAC is namespace-scoped and minimal. No `cluster-admin`. | MAJOR |
| C6 | No dev-only switches in production manifests: `QUARKUS_LAUNCH_DEVMODE`, `quarkus.live-reload.password`, `spring.devtools.remote.secret`, Vault `server.dev.enabled`, JMX without auth. | BLOCKER |

### Image and delivery (`k8s-baseline/containerize`, `k8s-delivery`)

| # | Check | Severity |
|---|-------|----------|
| D1 | Image tag is a version or SHA, not `latest`. | MAJOR |
| D2 | Base image sets the right Java version (Jib default is 11). | MAJOR |
| D3 | Image is built once and promoted; the tag equals the one in the manifest and in `skaffold.yaml`. | MINOR |
| D4 | Two or more replicas for anything user-facing, and a `PodDisruptionBudget` for those. | MAJOR |
| D5 | The image is scanned in the pipeline (Grype or equivalent). | MINOR |
| D6 | Helm/CD: `latest` chart or image versions, auto-sync on prod. | MAJOR |

### Observability (`k8s-baseline/observability`)

| # | Check | Severity |
|---|-------|----------|
| O1 | Logs go to stdout, JSON in the container. | MAJOR |
| O2 | A Prometheus endpoint exists and a `ServiceMonitor` selects it (label `release`, named port). | MAJOR |
| O3 | Trace headers are propagated on outgoing calls. | MAJOR |

### Scaling and mesh (`k8s-runtime/scaling`, `k8s-runtime/service-mesh`, `k8s-runtime/native-integration`)

| # | Check | Severity |
|---|-------|----------|
| S1 | The scaling signal fits the workload (CPU for REST, lag for consumers); memory is not used for a JVM. | MAJOR |
| S2 | HPA target is computed against a realistic CPU request; `ContainerResource` if there is a sidecar. | MAJOR |
| S3 | KEDA `maxReplicaCount` <= partitions and `consumerGroup` equals the app's `group.id`. | MAJOR |
| S4 | With Istio: retries/timeouts are configured once (mesh **or** app), `retryOn` covers the codes meant, `maxEjectionPercent` leaves a pod in the pool, retries only on idempotent calls. | MAJOR |
| S5 | Service ports named `http`; pods carry `app` and `version` labels. | MINOR |
| S6 | Kubernetes API access from the app uses minimal RBAC, and the library is really needed. | MINOR |

### Code conventions (`k8s-baseline`)

| # | Check | Severity |
|---|-------|----------|
| K1 | HTTP client is `RestClient` or an `@HttpExchange` interface, not `RestTemplate` or OpenFeign. Clients built from the injected builder. | MINOR |
| K2 | Tool and library versions are pinned and match `k8s-baseline` -> `versions.md`. | MINOR |

## Report format

```
Verdict: NOT READY | READY WITH CONDITIONS | READY
Counts: BLOCKER n, MAJOR n, MINOR n

| # | Sev | Where (file:line) | Finding | Fix (skill) |
...
Checked and fine: <short list>
Not checked (needs a cluster or access): <list>
```

State what you did **not** check. A review that never saw the running cluster cannot confirm that probes pass or that metrics are scraped.
