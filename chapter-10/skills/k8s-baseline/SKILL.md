---
name: k8s-baseline
description: Create or harden a Spring Boot or Quarkus application for Kubernetes. Covers generating the project, building the image (Jib, Buildpacks, Quarkus extensions), probes and graceful shutdown, ConfigMap and Secret usage, requests/limits and JVM heap sizing, native images, logs and Prometheus metrics, and the local inner loop (Skaffold, Quarkus dev mode, mirrord). Use for any "make this Java service run on Kubernetes" task, OOMKilled, slow startup, failing probes, ImagePullBackOff, or setting up a local cluster.
---

# Java application on Kubernetes

Goal: a Spring Boot or Quarkus service that builds into an image without a hand-written Dockerfile, deploys without hand-written YAML at the beginning, and then meets the production baseline from the book (chapter 3) before it goes anywhere near a shared cluster.

Baseline versions are in [versions.md](versions.md). Golden templates are in [templates/](templates/). Detailed guides are in `references/`; read only the ones the task needs.

## 1. Collect the inputs

Ask only for what you cannot infer from the repository. Defaults in brackets.

- Framework: Spring Boot or Quarkus [follow the existing code; if new, ask].
- Needs: database [PostgreSQL via JPA], messaging [none], calls to other services [none].
- Cluster: [local Minikube on Docker; check `kubectl config current-context` before anything else].
- Registry: local only, or Docker Hub / Quay [local only].
- Mesh in the cluster: [no]. This changes the resilience and tracing advice (see the decision table).

## 2. Generate the project

Use the framework CLI, as in chapter 1. Group `pl.piomin` is only an example; use the user's.

```shell
# Quarkus: REST, Jib image build, Kubernetes manifests
quarkus create app <group>:<artifact> --extension='rest,container-image-jib,kubernetes'

# Spring Boot: Maven, Web; add actuator and the rest later
spring init -d=web,actuator -g=<group> -a=<artifact> --build maven <artifact>
```

Set the Java level to 25. Do not add `RestTemplate` or OpenFeign; use `RestClient` or `@HttpExchange` interfaces.

## 3. Apply the baseline, in this order

Read the reference, apply it, build (`mvn clean verify`), then continue.

| Step | What | Reference |
|------|------|-----------|
| 1 | Image build without a Dockerfile; how the image reaches the cluster | [references/containerize.md](references/containerize.md) |
| 2 | Probes (liveness, readiness, startup), management port, graceful shutdown | [references/health-lifecycle.md](references/health-lifecycle.md) |
| 3 | `ConfigMap` / `Secret` usage, no secrets in the image or in Git | [references/config-secrets.md](references/config-secrets.md) |
| 4 | Requests, limits, heap sizing, startup CPU, native image | [references/jvm-resources.md](references/jvm-resources.md) |
| 5 | JSON logs, Prometheus metrics, `ServiceMonitor`, tracing, JFR | [references/observability.md](references/observability.md) |
| 6 | Local cluster and inner loop (Skaffold, dev mode, JKube, mirrord) | [references/inner-loop.md](references/inner-loop.md) |
| 7 | Check the result | skill `k8s-review` |

Beyond the baseline, load on demand: `k8s-runtime` (autoscaling, Istio, Kubernetes API from the app), `k8s-security` (TLS, Vault), `k8s-delivery` (Tekton, Argo CD).

Templates (replace every `<PLACEHOLDER>` / `__PLACEHOLDER__`; they are starting points, not text to paste blindly):

| File | Use |
|------|-----|
| `templates/spring-application.yml` | Spring Boot config: probes, management port, graceful shutdown, ECS logs, DB timeouts |
| `templates/quarkus-application.properties` | Quarkus config: image group, Service port, env mapping, JSON logs, shutdown timeout, resources |
| `templates/deployment-spring.yaml` | `Deployment` + `Service` with startup, liveness and readiness probes, `preStop`, resources, heap flag |
| `templates/servicemonitor.yaml` | Prometheus `ServiceMonitor` for the `mgmt` port |
| `templates/hpa.yaml` | CPU `HorizontalPodAutoscaler` with scale-up/down behaviour |
| `templates/skaffold.yaml` | Skaffold with Buildpacks and a `postgres` profile |

For Quarkus there is no hand-written `Deployment` template on purpose: the Kubernetes extension generates it from the properties file.

## 4. Decide: application or platform

The book repeats one question: should this concern live in the application (framework library) or on the platform (Kubernetes, mesh, operator)? Use this table; do not mix both for the same concern.

| Concern | Platform choice | Application choice | Prefer |
|---------|-----------------|--------------------|--------|
| Service discovery and load balancing | `Service` (kube-proxy), Istio | Spring Cloud Kubernetes LoadBalancer, Quarkus Stork | Platform. Application only when all services are Java and you need custom strategies (e.g. least-response-time). |
| Retries, timeouts, circuit breaker | Istio `VirtualService` / `DestinationRule` | Resilience4j, SmallRye Fault Tolerance | Istio if a mesh exists; never both, retries multiply. |
| Distributed tracing | Istio `Telemetry` | Micrometer Tracing | Both are needed: the proxy emits spans, the app must propagate headers. |
| Config reload | Mounted `ConfigMap` + restart or Reloader | Spring Cloud Kubernetes Configuration Watcher, Quarkus Kubernetes Config | Mounted volume; framework library only if the Kubernetes API access (RBAC) is acceptable. |
| Secrets | Sealed Secrets, Secrets Store CSI Driver, External Secrets | Spring Cloud Vault | Platform; application only for dynamic credentials. |
| Certificates and TLS | cert-manager | Hand-made keystores | cert-manager. |
| Autoscaling | HPA, KEDA, Knative | none | Platform. |
| Manifests | Helm chart owned by the platform team | Quarkus Kubernetes extension, Dekorate, JKube | Generated manifests to start; one shared Helm chart once many services look alike. |

## 5. Definition of done

- `mvn clean verify` passes (tests need Docker for Testcontainers).
- `k8s-review` has no `BLOCKER` and no unexplained `MAJOR`.
- The image tag is the project version or a commit SHA, never `latest`.
- Tool and library versions are pinned and match [versions.md](versions.md).

## Cluster actions

The skills are allowed to write files and run the build. They are not allowed to change a cluster on their own. Before `helm install`, `kubectl apply`, `skaffold run`, `istioctl install`, a push to a registry, or any delete: say what you are about to run, wait for approval, run exactly that one step, report the result, then ask before the next. Follow the order of the book. Do not clean up unless asked.
