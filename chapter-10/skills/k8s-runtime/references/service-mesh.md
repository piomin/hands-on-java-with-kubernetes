
# Service mesh with Istio

Goal: move traffic management, resilience and tracing out of the application and into the platform, and know what the application must still do (book chapter 8).

Version: **Istio 1.32.0** everywhere (`istioctl`, add-ons from `release-1.32`). Keep both tracing providers, Jaeger and Zipkin, both on port 9411.

## What the app must provide

- Kubernetes labels `app` and `version` on the pods (Istio uses them for subsets and telemetry).
- A `Service` port **named** `http` (or `http-*`), so Istio recognises the protocol.
- Propagation of trace headers on outgoing calls: W3C `traceparent`/`tracestate` (or B3 `x-b3-*`) and `x-request-id`. Without it, one request appears as separate traces per hop.
- No duplicate resilience: if Istio retries, do not also configure Resilience4j or SmallRye Fault Tolerance retries for the same call.

## Install, one step at a time

```shell
brew install istioctl
istioctl install -f istio.yaml           # IstioOperator below
kubectl apply -f https://raw.githubusercontent.com/istio/istio/release-1.32/samples/addons/kiali.yaml
kubectl apply -f https://raw.githubusercontent.com/istio/istio/release-1.32/samples/addons/extras/zipkin.yaml
kubectl apply -f https://raw.githubusercontent.com/istio/istio/release-1.32/samples/addons/jaeger.yaml
kubectl apply -f https://raw.githubusercontent.com/istio/istio/release-1.32/samples/addons/prometheus.yaml
kubectl apply -f https://raw.githubusercontent.com/istio/istio/release-1.32/samples/addons/grafana.yaml
```

```yaml
apiVersion: install.istio.io/v1alpha1
kind: IstioOperator
spec:
  meshConfig:
    enableTracing: true
    accessLogFile: /dev/stdout
    defaultConfig:
      tracing: {}
    extensionProviders:
      - name: jaeger
        zipkin: { service: jaeger-collector.istio-system.svc.cluster.local, port: 9411 }
      - name: zipkin
        zipkin: { service: zipkin.istio-system.svc.cluster.local, port: 9411 }
```

Ask before **each** command and run them in this order. The default profile gives `istiod` and the ingress gateway; the `demo` profile adds an egress gateway. UIs: `istioctl dashboard kiali|jaeger`.

Enable injection per namespace: `kubectl label ns <ns> istio-injection=enabled` (or per pod with the label `sidecar.istio.io/inject`). Pods show `2/2`. Since Istio 1.27 the sidecar is a **native sidecar**: an init container with `restartPolicy: Always`, so `istio-proxy` is under `spec.initContainers`, not `spec.containers`.

## Traffic shifting

```yaml
apiVersion: networking.istio.io/v1
kind: DestinationRule
metadata: { name: callme-service }
spec:
  host: callme-service
  subsets:
    - { name: v1, labels: { version: v1 } }
    - { name: v2, labels: { version: v2 } }
---
apiVersion: networking.istio.io/v1
kind: VirtualService
metadata: { name: callme-service }
spec:
  hosts: [ callme-service ]
  http:
    - match: [ { headers: { X-Version: { exact: v1 } } } ]
      route: [ { destination: { host: callme-service, subset: v1 } } ]
    - match: [ { headers: { X-Version: { exact: v2 } } } ]
      route: [ { destination: { host: callme-service, subset: v2 } } ]
    - match: [ { withoutHeaders: { X-Version: {} } } ]
      route:
        - { destination: { host: callme-service, subset: v2 }, weight: 80 }
        - { destination: { host: callme-service, subset: v1 }, weight: 20 }
```

Both versions are separate `Deployment`s with the same `app` label and different `version` labels; one `Service` selects `app`. External access: a `Gateway` (`selector: istio: ingressgateway`, `hosts`) plus a `VirtualService` with `gateways`. On Minikube run `minikube tunnel` and call with `-H "Host: caller-service.ext"`.

Check config health in Kiali ("Istio Config": green tick).

## Tracing

`Telemetry` in `istio-system`:

```yaml
apiVersion: telemetry.istio.io/v1alpha1
kind: Telemetry
metadata: { name: mesh-default, namespace: istio-system }
spec:
  tracing:
    - providers: [ { name: jaeger }, { name: zipkin } ]
      randomSamplingPercentage: 100        # lower in production
      customTags: { version: { header: { name: X-Version } } }
```

Application side (Spring Boot): Micrometer Tracing BOM, a bridge (`micrometer-tracing-bridge-brave` or `-otel`), and a `RestClient` built from the injected `RestClient.Builder` so headers propagate automatically. To carry a custom header such as `X-Version` use baggage configuration (Brave `BaggagePropagationConfig`). Setting the header by hand with `@RequestHeader` fixes routing but not trace joining. Verify: one trace in Jaeger with spans for gateway, caller and callee.

## Resilience

Retries and timeout on the route:

```yaml
timeout: 10s
retries:
  attempts: 3
  perTryTimeout: 2s
  retryOn: connect-failure,refused-stream,unavailable,cancelled,5xx
```

- The default `retryOn` does **not** include `504`. Add the codes you need.
- Total `timeout` must cover all tries: with `attempts: 3` there are up to 4 tries (initial + 3 retries). 4 x 2 s plus the interval between retries (min 25 ms) is a bit over 8 s, so `timeout: 10s`.
- Only retry idempotent calls (`GET`, or safe `PUT`/`DELETE`). A retried `POST` can create duplicates.
- With a 50% failure rate and 3 retries, the chance of final failure is 0.5^4 = 6.25%.

Circuit breaker (outlier detection) on the `DestinationRule`:

```yaml
trafficPolicy:
  outlierDetection:
    consecutive5xxErrors: 3        # consecutiveGatewayErrors: only 502, 503, 504
    interval: 30s
    baseEjectionTime: 1m
    maxEjectionPercent: 100        # demo only; use about 70 so one pod always stays
```

When every pod is ejected callers see `no healthy upstream`. Lower `maxEjectionPercent`, and combine with retries so a failed request goes to another pod.

Istio can also inject faults (delay, abort) in a `VirtualService`; the book's sample app produces its own errors and delays instead.

## Mesh and HPA

The proxy's CPU is added to the pod metric. Use `ContainerResource` in the HPA (`k8s-runtime/scaling`).

## Cluster actions

`istioctl install`, namespace labels, `VirtualService` and `DestinationRule` change live traffic. Install in the order above, ask before each command, and show the YAML before applying routing rules.
