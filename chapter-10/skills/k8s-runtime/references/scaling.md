
# Autoscaling

Goal: choose the right scaling signal for the workload and configure it so the JVM's startup and shutdown behaviour does not fight it (book chapter 7).

## Pick the scaler

| Workload | Scaler | Signal |
|----------|--------|--------|
| REST API, CPU grows with load | HPA | CPU utilization |
| HTTP, bursty, can go to zero replicas | Knative Serving | concurrency or requests per second |
| Message consumer (Kafka, queues), database-driven | KEDA | consumer lag, queue length, query result, 70+ scalers |
| JVM needs CPU only to start | In-place pod resize (+ Kyverno) or native image | n/a |

Memory is a poor signal for a JVM: the heap grows to its limit and is rarely returned, so utilization stays high after the load drops and the app never scales down.

## HorizontalPodAutoscaler

Needs Metrics Server (`minikube addons enable metrics-server`). Template: `k8s-baseline` -> `templates/hpa.yaml`.

Facts that explain most problems:

- `Utilization` = usage / **request**. Request 200m and target 70% -> scale up above about 140m per pod. A request that is too high means it never scales; too low means it scales too early. Without a CPU request the HPA shows `<unknown>`.
- The HPA ignores pods that are not ready and, for an initial period (5 minutes by default), the CPU of starting pods. Correct startup and readiness probes matter for autoscaling.
- A sidecar (Istio proxy) adds its CPU to the pod metric. Use `type: ContainerResource` with `container: <app>`.
- `behavior` controls speed. Add 2 pods per 30 s, remove 1 pod per 60 s after a 120 s stabilization window: scale-down is the risky direction, each removed pod runs graceful shutdown.

Test: port-forward the service, `k6 run --vus 50 --duration 3m k8s/load-tests.js`, `kubectl get hpa <name> --watch`.

## Knative Serving

```shell
kubectl apply -f https://github.com/knative/serving/releases/download/knative-v1.19.0/serving-crds.yaml
kubectl apply -f https://github.com/knative/serving/releases/download/knative-v1.19.0/serving-core.yaml
kubectl apply -f https://github.com/knative/net-kourier/releases/download/knative-v1.19.0/kourier.yaml
kubectl patch configmap/config-network -n knative-serving --type merge \
  --patch '{"data":{"ingress-class":"kourier.ingress.networking.knative.dev"}}'
kubectl apply -f https://github.com/knative/serving/releases/download/knative-v1.19.0/serving-default-domain.yaml
```

Run each command separately, after approval, and check `kubectl get po -n knative-serving` between them. On Minikube also `minikube tunnel` for external access.

Quarkus generates the Knative `Service`:

```properties
quarkus.kubernetes.deployment-target = knative
quarkus.knative.revision-auto-scaling.metric = rps
quarkus.knative.revision-auto-scaling.target = 50
quarkus.knative.min-scale = 2        # 0 allows scale to zero
quarkus.knative.max-scale = 8        # unbounded by default: a load test can create dozens of pods
```

First request after scale-to-zero pays the cold start: a good case for a native image (`k8s-baseline/jvm-resources`).

## KEDA with Kafka

```shell
helm repo add kedacore https://kedacore.github.io/charts
helm install keda kedacore/keda --namespace keda --create-namespace
```

```yaml
apiVersion: keda.sh/v1alpha1
kind: ScaledObject
metadata: { name: <consumer>, namespace: <ns> }
spec:
  scaleTargetRef: { name: <consumer-deployment> }    # same namespace
  cooldownPeriod: 30
  maxReplicaCount: 10                                # never above the partition count
  advanced:
    horizontalPodAutoscalerConfig:
      behavior:
        scaleDown:
          stabilizationWindowSeconds: 30
          policies: [ { type: Percent, value: 50, periodSeconds: 30 } ]
  triggers:
    - type: kafka
      metadata:
        bootstrapServers: my-kafka.kafka:9092
        consumerGroup: <group.id of the app>         # must match exactly, or lag is 0
        topic: <topic>
        lagThreshold: '1000'                         # average lag per partition that triggers scale-up
```

- Instances in one consumer group share partitions; more replicas than partitions sit idle.
- KEDA creates and manages an HPA. Do not add your own HPA for the same `Deployment`.
- When the lag is gone KEDA scales to zero.
- Test lab Kafka: the CloudPirates chart `--version 0.3.1 --set auth.client.enabled=false` (plaintext client listener; never for production). Generate load with a k6 `Job` using the `xk6-kafka` image; pin the image tag.

## Raise CPU for startup only: Kyverno + in-place resize

Kubernetes 1.35+ (beta from 1.33; before that enable the `InPlacePodVerticalScaling` feature gate). Idea: start the pod with a high CPU limit (for example `2`), then lower it (for example `0.5`) once the container is ready.

1. Install Kyverno with `config.excludeGroups: []` (otherwise kubelet's ready-transition updates are filtered out).
2. `ClusterPolicy` that matches `Pod/status`, preconditions `status.containerStatuses[0].ready == true`, and mutates the target `Pod.resize` with a strategic merge setting the container's `resources.limits.cpu`.
3. A `ClusterRole` labelled `rbac.kyverno.io/aggregate-to-background-controller: "true"` allowing `patch`/`update` on `pods` and `get`/`patch`/`update` on `pods/resize`.

This is a power-user pattern with several moving parts. Try removing the CPU limit first.

## Cluster actions

Installing Knative, KEDA or Kyverno, or applying a scaler, changes behaviour of live workloads. Install one component at a time, ask before each, and check pods are `Running` before moving on.
