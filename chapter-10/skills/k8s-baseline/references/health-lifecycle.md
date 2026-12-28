
# Health probes and graceful shutdown

Goal: Kubernetes restarts only what is broken, sends traffic only to pods that can serve it, and removes pods without dropping requests (book chapter 3).

## The three probes and what each may check

| Probe | Question | If it fails | Must check | Must not check |
|-------|----------|-------------|------------|----------------|
| `startupProbe` | Has the app finished starting? | Container restarted after `periodSeconds x failureThreshold` | Process answers | Anything external |
| `livenessProbe` | Is the process alive? | Container restarted | Process answers | **Database, broker, other services.** A DB outage would restart every pod and make it worse. A busy thread pool must not trigger a restart either. |
| `readinessProbe` | Can it serve traffic now? | Pod removed from `Service` endpoints, not restarted | Critical integrations (database), on the **main port** | Non-critical integrations |

Startup and liveness may point at the management port. Readiness should answer on the application port, because it asserts that the port clients use is serving.

## Spring Boot

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```

```yaml
management:
  endpoints.web.exposure.include: health,prometheus
  endpoint.health:
    probes.enabled: true
    group:
      readiness:
        include: readinessState,db        # only critical dependencies
        additional-path: server:/readiness  # also served on the main port
  server.port: 8081                       # management on its own port
```

Endpoints: `/actuator/health/liveness` and `/actuator/health/readiness` on 8081, `/readiness` on 8080. Shorten dependency timeouts so a down database turns readiness red quickly: `spring.datasource.hikari.connection-timeout: 2000`, `initialization-fail-timeout: 0`, `spring.rabbitmq.connection-timeout: 2000`.

## Quarkus

```xml
<dependency>
    <groupId>io.quarkus</groupId>
    <artifactId>quarkus-smallrye-health</artifactId>
</dependency>
```

Endpoints on the application port: `/q/health/live`, `/q/health/ready`, `/q/health/started`, `/q/health`. The Kubernetes extension generates the three probes for them. For a separate port set `quarkus.management.enabled=true`, then check the probe ports in `target/kubernetes/kubernetes.yml` before you trust them.

## Startup probe for a slow JVM

A JVM needs more time and CPU to start than other runtimes, and a CPU limit makes it worse. `initialDelaySeconds` is a guess that also delays failure detection after the start. Use a startup probe: liveness and readiness are disabled until it succeeds once.

```yaml
startupProbe:
  httpGet: { port: 8081, path: /actuator/health/liveness }   # Quarkus: /q/health/started
  periodSeconds: 5
  failureThreshold: 30        # 150 s to start, then liveness stays strict
livenessProbe:
  httpGet: { port: 8081, path: /actuator/health/liveness }
  periodSeconds: 10
  failureThreshold: 3
```

## Graceful shutdown

On pod deletion (rolling update, node drain, scale down) Kubernetes sends `SIGTERM`, waits `terminationGracePeriodSeconds` (default 30 s), then `SIGKILL`. At the same time the pod is removed from the `Service` endpoints. The two are not synchronised, so requests still arrive for a moment after `SIGTERM`.

Order of events to design for: `preStop` sleep (counts toward the grace period) -> `SIGTERM` -> framework drains in-flight requests -> exit, all before `SIGKILL`.

```yaml
spec:
  terminationGracePeriodSeconds: 30
  containers:
    - name: app
      lifecycle:
        preStop:
          sleep:
            seconds: 5
```

| Framework | Setting | Note |
|-----------|---------|------|
| Spring Boot | `server.shutdown: graceful` (default) and `spring.lifecycle.timeout-per-shutdown-phase: 20s` | Default phase timeout is 30 s, which is not shorter than the pod grace period. Set it lower. |
| Quarkus | `quarkus.shutdown.timeout = 20s` | Without it Quarkus stops immediately and drops active requests. |

Rule: `preStop` seconds + shutdown timeout < `terminationGracePeriodSeconds`.

## Verify

```shell
mvn clean verify
kubectl get pod                       # READY 1/1, RESTARTS 0 after start
kubectl describe pod <pod>            # probe config, Events without "Unhealthy" bursts
kubectl port-forward svc/<app> 8080 8081
curl -s localhost:8081/actuator/health/liveness   # {"status":"UP"}
curl -s localhost:8080/readiness
```

Graceful shutdown test: run a steady load (`k6` or `siege`) and `kubectl rollout restart deploy/<app>`. There must be no failed requests. Stop the database and confirm readiness goes red while liveness stays green and the pod is not restarted.

## Cluster actions

`kubectl apply`, `rollout restart` and scaling change the cluster. Propose the command, wait for approval, run one, report.
