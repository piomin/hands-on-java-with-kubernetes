---
name: k8s-runtime
description: Platform features a Java service uses once it runs on Kubernetes - autoscaling (HorizontalPodAutoscaler, Knative, KEDA, in-place pod resize), Istio service mesh (traffic shifting, tracing, retries, timeouts, circuit breaking), and Kubernetes API access from Spring Boot or Quarkus (Spring Cloud Kubernetes, Quarkus Kubernetes Config, Stork, RBAC). Use for "autoscale", "scale to zero", "KEDA", "Istio", "canary", "no healthy upstream", "service discovery", "client-side load balancing".
---

# Runtime features: scaling, mesh, API access

All three topics answer one question from the book: should this concern live in the application or on the platform? Decide first, then read the one reference you need.

| Need | Reference |
|------|-----------|
| Scale on CPU, requests per second, queue lag; scale to zero; raise CPU only for startup | [references/scaling.md](references/scaling.md) |
| Traffic splitting, version routing, tracing across services, retries, timeouts, circuit breaker | [references/service-mesh.md](references/service-mesh.md) |
| Read `ConfigMap`/`Secret` through the API, reload config, discover services across namespaces, client-side load balancing | [references/native-integration.md](references/native-integration.md) |

## Decide: platform or application

| Concern | Platform | Application | Prefer |
|---------|----------|-------------|--------|
| Discovery and load balancing | `Service`, Istio | Spring Cloud Kubernetes LoadBalancer, Quarkus Stork | Platform. Application only for an all-Java system that needs a custom strategy. |
| Retries, timeouts, circuit breaker | Istio `VirtualService` / `DestinationRule` | Resilience4j, SmallRye Fault Tolerance | Istio when a mesh exists. Never both: retries multiply. |
| Tracing | Istio `Telemetry` | Micrometer Tracing | Both: the proxy emits spans, the app must propagate headers. |
| Config reload | Mounted volume + restart or Reloader | Configuration Watcher, Quarkus Kubernetes Config | Mounted volume, unless API access (RBAC) is acceptable. |
| Autoscaling | HPA, KEDA, Knative | none | Platform. |

## Rules

- Every scaler and mesh object changes live behaviour. Show the YAML before applying.
- Install one component at a time, in the order the reference gives, and check pods are `Running` before the next.
- Mesh sidecar CPU is added to the pod metric: use `ContainerResource` in the HPA.

## Cluster actions

One step at a time: propose the command, wait for approval, run exactly that, report, then ask before the next. Follow the order of the book. Do not clean up unless asked.
