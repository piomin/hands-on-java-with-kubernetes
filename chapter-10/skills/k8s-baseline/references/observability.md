
# Observability

Goal: the platform can collect logs, metrics and traces from the app with no app-specific agent (book chapters 3, 7 and 8). The developer's job is to emit them in standard formats and expose the right endpoints.

## Logs: stdout, structured

Write only to `stdout`/`stderr`. The container runtime captures it and a cluster agent (Fluent Bit, Fluentd, Logstash) ships it. No log files in the container. Use JSON so fields can be searched.

| Framework | How |
|-----------|-----|
| Quarkus | Add `io.quarkus:quarkus-logging-json`; JSON output is automatic. To keep readable dev logs: `%prod.quarkus.log.console.json.enabled=true`, `quarkus.log.console.json.enabled=false`. |
| Spring Boot 3.4+ | `logging.structured.format.console=ecs` (also `logstash`, or a custom format). |
| Older Spring | `logstash-logback-encoder` with `LogstashEncoder` in `logback-spring.xml`. |

Log the trace id (see tracing below) so a log line can be tied to a trace.

## Metrics: Prometheus format

Kubernetes metrics (CPU, memory, network per pod) come from the platform. Application metrics (JVM memory, request counts, pool usage) come from an endpoint the app exposes.

| | Spring Boot | Quarkus |
|-|-------------|---------|
| Dependency | `io.micrometer:micrometer-registry-prometheus` plus Actuator | `io.quarkus:quarkus-micrometer-registry-prometheus` |
| Endpoint | `/actuator/prometheus` (not `/actuator/metrics`, which is Micrometer JSON) | `/q/metrics` |
| Exposure | `management.endpoints.web.exposure.include=health,prometheus` | on by default |
| HTTP metric | `http_server_requests_seconds_count` | `http_server_requests_seconds_count` |

### Install the stack once, before any `ServiceMonitor`

The `ServiceMonitor` CRD comes with it. Ask first, then:

```shell
helm repo add prometheus-community https://prometheus-community.github.io/helm-charts
helm install kube-prometheus-stack prometheus-community/kube-prometheus-stack -n monitoring --create-namespace
kubectl get pod -n monitoring
```

### ServiceMonitor

A `ServiceMonitor` selects a `Service` by labels and refers to a port **by name**. The kube-prometheus-stack release only picks up monitors labelled `release: kube-prometheus-stack`. Template: `k8s-baseline` -> `templates/servicemonitor.yaml`.

- Spring: the `Service` needs the `app` label and a named port for the management port (`mgmt` -> 8081). With Dekorate the object can be generated.
- Quarkus with the Kubernetes extension generates the `ServiceMonitor` for you. Add the label with `quarkus.kubernetes.labels.release=kube-prometheus-stack`.

Verify: `kubectl port-forward svc/kube-prometheus-stack-prometheus 9090 -n monitoring`, open Status -> Target health, query `http_server_requests_seconds_count`.

If the target is missing, check in this order: the label `release`, the `Service` labels match `selector.matchLabels`, the port name, the namespace, and that the `ServiceMonitor` CRD existed when you applied it.

## Tracing

With Istio the proxies emit spans, but the application must **propagate** the trace headers on every outgoing call, or each hop becomes a separate trace. Add Micrometer Tracing with a bridge (`micrometer-tracing-bridge-brave` or `-otel`) and use the auto-configured `RestClient.Builder` (build clients from the injected builder, not `RestClient.create()`). Details and the Istio `Telemetry` object: `k8s-runtime/service-mesh`.

Headers to propagate: W3C `traceparent` and `tracestate`, or B3 (`x-b3-*`), plus `x-request-id`. Custom baggage such as `X-Version` goes through the baggage configuration.

## Java Flight Recorder with Cryostat

JFR records JVM events with low overhead and survives a crash, so it fits clusters with many Java pods. Cryostat discovers pods and manages recordings. Prerequisites: cert-manager (or disable the cert-manager integration) and OLM (`operator-sdk olm install`).

For a Paketo-built image:

```yaml
env:
  - name: BPL_JFR_ENABLED
    value: "true"
  - name: JAVA_TOOL_OPTIONS
    value: "-Dcom.sun.management.jmxremote.port=9091 -Dcom.sun.management.jmxremote.ssl=false -Dcom.sun.management.jmxremote.authenticate=false"
ports:
  - containerPort: 9091
```

The `Service` must name the JMX port `jfr-jmx` (use 9091; other ports caused discovery problems in the book's exercise). Deploy the app in the namespace of the `Cryostat` instance, open the dashboard (`kubectl port-forward svc/cryostat-demo -n cryostat 4180:4180`), pick the target under "Select a Target". Disabled authentication and SSL on JMX is for a lab only.

## Verify

```shell
kubectl logs <pod> | head -3          # one JSON object per line
kubectl port-forward svc/<app> 8081 && curl -s localhost:8081/actuator/prometheus | head
```

## Cluster actions

Installing Prometheus, OLM, Cryostat or any operator is a cluster change. Ask first and install one component at a time.
