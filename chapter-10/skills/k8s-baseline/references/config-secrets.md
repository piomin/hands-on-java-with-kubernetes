
# Configuration and secrets

Goal: the same image runs in every environment; everything environment-specific arrives from the cluster, and nothing sensitive is in the image or in Git as plain text (book chapters 3 and 5).

## ConfigMap and Secret in one paragraph

A `ConfigMap` holds non-confidential key-value data. A `Secret` holds small sensitive values but is only Base64-encoded and stored unencrypted in etcd by default. Both can be consumed as environment variables, command-line arguments, or files in a volume. The framework does not care: Spring Boot and Quarkus read the same property sources either way.

## Environment variables or files?

| | Environment variables | Mounted volume |
|-|-----------------------|----------------|
| Syntax | `envFrom` or `env.valueFrom` | `volumes` + `volumeMounts` |
| Property mapping | `MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED` -> `management.endpoint.health.probes.enabled` | File content is the `application.properties` |
| Change without restart | **No.** Env vars are fixed at container start. | **Yes**, the file is updated in the running pod (with a delay of about a minute). The app must re-read it. |
| Good for | Few simple values, secrets from a `secretKeyRef` | Whole config files, values that change |

Spring Boot loads `application.properties` from the classpath, the working directory, and a `config/` subdirectory of the working directory. Mount the `ConfigMap` at `<workingDir>/config` (for a Jib image the working directory is `/`, so `/config`; a Quarkus Jib image uses `/home/jboss/config`; check with `kubectl exec <pod> -- pwd`). Quarkus reads `$PWD/config/application.properties`. To point Spring at another file use `SPRING_CONFIG_ADDITIONAL_LOCATION` or `SPRING_CONFIG_LOCATION`.

```yaml
# Spring: the ConfigMap becomes /config/application.properties
volumeMounts:
  - { mountPath: /config, name: config-volume }
volumes:
  - { name: config-volume, configMap: { name: <app> } }
```

## Quarkus: generate the wiring from properties

```properties
# plain value
quarkus.kubernetes.env.vars.postgres-db = quarkus
# value from a Secret (property name: variable in lowercase with dashes or underscores)
quarkus.kubernetes.env.mapping.postgres_password.from-secret = person-db-postgres
quarkus.kubernetes.env.mapping.postgres_password.with-key = postgres-password
# ConfigMap as a mounted volume
quarkus.kubernetes.config-map-volumes.config-volume.config-map-name = <app>
quarkus.kubernetes.config-map-volumes.config-volume.default-mode = 420
quarkus.kubernetes.mounts.config-volume.path = /home/jboss/config
```

Resources that are not part of the `Deployment` (a `ConfigMap`, `Secret`, CSI volume) go in `src/main/kubernetes/kubernetes.yml`; Quarkus merges and applies them.

## Reloading changed configuration

1. **Restart on change.** Simplest and safest. A tool such as Stakater Reloader restarts pods when a watched `ConfigMap` or `Secret` changes.
2. **Mounted file + the app re-reads it.** Spring needs `@ConfigurationProperties` or `@RefreshScope` beans and a refresh trigger; Quarkus needs its own watcher. Option 3 supplies the trigger for Spring.
3. **Spring Cloud Kubernetes Configuration Watcher** (see `k8s-runtime/native-integration`): a controller calls `/actuator/refresh`. The built-in `spring.cloud.kubernetes.reload.*` is deprecated.

Quarkus dev mode on a cluster (`QUARKUS_LAUNCH_DEVMODE=true` with `quarkus.live-reload.password`) is a demonstration of live reload. It is for the inner loop only, never for a shared or production cluster.

## Secrets

- Never put a password in `application.properties`, an image layer, or a Git-tracked manifest. Passwords such as `postgres123` in the book's sample YAML exist only so the demo runs.
- A database installed by the CloudPirates chart creates `Secret <release>-postgres` with the key `postgres-password`. Reference it with `secretKeyRef` instead of copying the value.
- Choose the storage for secrets by need:
  - Encrypted in Git, GitOps: Sealed Secrets (`k8s-delivery`).
  - External store, no intermediate `Secret`: Secrets Store CSI Driver with Vault (`k8s-security`).
  - Short-lived database credentials: Vault database engine with Spring Cloud Vault (`k8s-security`).
  - External store synchronised into `Secret` objects: External Secrets Operator.
- Restrict who can read `Secret` objects (RBAC), and turn on encryption at rest on clusters you operate.

## Verify

```shell
kubectl get cm,secret
kubectl exec <pod> -- env | grep -v PASS     # variables arrived; never print secrets into a report
curl localhost:8080/hello/custom             # an endpoint that returns a @Value / @ConfigProperty value
```

## Cluster actions

Applying a `ConfigMap` or `Secret` is a cluster change. Ask first. Never print secret values in your report.
