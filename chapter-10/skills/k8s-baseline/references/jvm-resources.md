
# Resources and JVM sizing

Goal: predictable scheduling, no surprise OOM kills, and a fast start (book chapters 3 and 7).

## Requests and limits: the rules

- **Requests** tell the scheduler what the pod needs. Set them from measurement (Prometheus `container_memory_working_set_bytes`, `container_cpu_usage_seconds_total`), not from a guess. HPA utilization is a percentage of the **CPU request**, so a wrong request breaks autoscaling (`k8s-runtime/scaling`).
- **Memory limit**: always set it. Exceeding it means the OOM killer ends the container. Setting memory request equal to the limit avoids node over-commitment and OOM kills under pressure. The JVM only sees the limit, never the request.
- **CPU limit**: a deliberate decision, not a default. CPU is compressible; a limit makes the kernel throttle the container at the ceiling. A JVM needs much more CPU to start than to run. In the book a Spring Boot app starts in about 3 s without a limit and about 10 s with a 500m limit. If you set a CPU limit, keep it generous, or lift it only while starting (in-place resize, below).

Starting points (measure, then adjust): requests `memory: 512Mi`, `cpu: 200m`; limits `memory: 512Mi`, no CPU limit or `2`.

## Heap sizing by how the image was built

| Image builder | Who sets the heap | What to do |
|---------------|-------------------|------------|
| Jib (Quarkus or Spring) | Nobody. JVM default is **25%** of the container limit: 128 MB heap in a 512Mi container. | Set `-XX:MaxRAMPercentage`. |
| Paketo Buildpacks (`spring-boot:build-image`) | Memory calculator: `Heap = Total - Non-Heap - Headroom`, `Non-Heap = Direct + Metaspace + ReservedCodeCache + Stack x ThreadCount` | Give it enough memory, or tune `BPL_JVM_THREAD_COUNT` and `JAVA_TOOL_OPTIONS`. |
| OpenShift S2I | Sets `-Xmx`/`-Xms` from the limit | Same as above. |

### MaxRAMPercentage (works with every builder)

```yaml
env:
  - name: JAVA_TOOL_OPTIONS
    value: -XX:MaxRAMPercentage=75.0
```

It follows the limit if the limit changes, unlike a fixed `-Xmx`. Never 100%: metaspace, code cache, thread stacks and direct buffers live outside the heap. With a 512Mi limit and 75%, heap is up to 384 MB and 128 MB remains. Many threads or large direct buffers: use 50-60%.

### Paketo specifics

- With defaults (200 threads, 240 MB code cache) a 512 MB limit makes the calculator fail and the pod does not start. About 640 MB works, and `-Xmx` is then only about 48 MB, so tune.
- Tuned example from the book: `JAVA_TOOL_OPTIONS=-Xmx384m -Xms384m -XX:ReservedCodeCacheSize=150M`, `BPL_JVM_THREAD_COUNT=50`, memory limit `740Mi`.
- A cluster-wide `LimitRange` may set a memory limit you did not choose. Check the effective values with `kubectl get pod <pod> -o jsonpath='{.spec.containers[*].resources}'`.

### Quarkus manifest properties

```properties
quarkus.kubernetes.resources.requests.memory = 512Mi
quarkus.kubernetes.resources.requests.cpu = 200m
quarkus.kubernetes.resources.limits.memory = 512Mi
quarkus.kubernetes.env.vars.java-tool-options = -XX:MaxRAMPercentage=75.0
```

## Check the result

```shell
kubectl top pod                                        # needs metrics-server (minikube addons enable metrics-server)
kubectl get pod <pod> -o jsonpath='{.status.containerStatuses[0].lastState}'   # OOMKilled?
# In Prometheus: jvm_memory_max_bytes{area="heap"}, jvm_memory_used_bytes
```

Compare `jvm_memory_max_bytes` for the heap with the limit to confirm the percentage you intended.

## Faster startup

1. **Remove the CPU limit, or raise it.** The cheapest fix.
2. **In-place pod resize** (alpha 1.27, beta and on by default 1.33, GA 1.35): change CPU/memory of a running pod through the `pods/resize` subresource without restarting the container. Start with a high CPU limit and lower it after the pod is ready. The book automates this with a Kyverno `ClusterPolicy` that mutates `Pod.resize` on the ready transition (`k8s-runtime/scaling`).
3. **Startup probe** so a slow start is not mistaken for a hang (`k8s-baseline/health-lifecycle`).
4. **GraalVM native image**: start in tens of milliseconds, much less memory; builds take minutes, reflection must be registered, peak throughput can be lower than a warmed-up JVM.

## Native image

Keep the code native-ready even if you ship a JVM: avoid reflection and dynamic proxies where a framework alternative exists. Quarkus is designed for it; Spring Boot uses AOT processing.

```shell
# Quarkus: build inside a Mandrel builder container, nothing to install
mvn clean package -Dquarkus.kubernetes.deploy=true -Pnative -Dquarkus.native.container-build=true

# Spring Boot: Paketo Buildpack for Native Image, nothing to install
mvn clean spring-boot:build-image -Pnative
```

- Quarkus: the `native` profile sets `quarkus.native.enabled=true`; put `quarkus-container-image-docker` in that profile and keep Jib for the JVM build.
- Spring: a `native` profile that includes `org.graalvm.buildtools:native-maven-plugin`.
- Native pays off for scale-to-zero (Knative) and many small replicas; a long-running service on a warm JVM often does not need it.

## Cluster actions

Applying resource changes restarts pods (except in-place resize). Propose the change with the measured numbers and wait for approval.
