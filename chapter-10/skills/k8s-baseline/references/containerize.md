
# Containerize a Java application

Goal: from source to a running pod with one command and no hand-written Dockerfile or YAML (book chapters 1 and 2). Pick the builder by what is installed on the machine, then decide how the image reaches the cluster.

## Choose the builder

| Framework | Builder | Needs a container engine? | When |
|-----------|---------|---------------------------|------|
| Quarkus | `quarkus-container-image-jib` | No | Default. First deployment, CI, remote cluster. Pushes to a registry. |
| Quarkus | `quarkus-container-image-docker` | Yes | Native builds, or when you want the generated `src/main/docker/Dockerfile.*`. Combine with `quarkus-kind` / `quarkus-minikube` to skip the registry. |
| Spring Boot | `spring-boot:build-image` (Cloud Native Buildpacks, Paketo) | Yes | Default for Spring. Needs no plugin configuration. |
| Spring Boot | `jib-maven-plugin` | No | CI without a Docker daemon. Set the base image (see pitfalls). |
| Spring Boot | Dekorate (`kubernetes-spring-starter` + `jib-annotations`) | No with `docker-build=false` | Quarkus-style "build, generate manifests and deploy in one Maven command". |
| Any | Skaffold (see `k8s-baseline/inner-loop`) | Depends on the builder | Continuous rebuild and redeploy. |

## Quarkus

```shell
# build, push, generate manifests, apply to the current context
mvn clean package \
  -Dquarkus.kubernetes.deploy=true \
  -Dquarkus.container-image.group=<registry-account>
```

- The default registry account is the OS user name; override it with `quarkus.container-image.group`. The default registry is Docker Hub; override with `quarkus.container-image.registry`.
- Manifests land in `target/kubernetes/kubernetes.yml`. Customise them with `quarkus.kubernetes.*` properties, or add a partial manifest in `src/main/kubernetes/kubernetes.yml` for what properties cannot express (for example a CSI volume).
- The `Service` listens on port `80` by default. Set `quarkus.kubernetes.ports.http.host-port=8080` so `kubectl port-forward svc/<name> 8080` needs no port mapping.
- Local cluster and no wish to push: use the Docker builder plus `quarkus-kind` (loads the image into every Kind node). Minikube: `minikube image load <image>`.
- Generate manifests only, deploy nothing: `mvn clean package` (without `-Dquarkus.kubernetes.deploy=true`).

## Spring Boot with Buildpacks

```xml
<plugin>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-maven-plugin</artifactId>
    <configuration>
        <image>
            <name>${docker.user}/${project.artifactId}:${project.version}</name>
            <env>
                <BP_JVM_VERSION>25</BP_JVM_VERSION>
            </env>
            <!-- <publish>true</publish> pushes to the registry -->
        </image>
    </configuration>
</plugin>
```

```shell
mvn clean package spring-boot:build-image
```

- Paketo sets `-Xmx` itself with its memory calculator. With default settings the container needs more than about 606 MB, or the pod does not start. See `k8s-baseline/jvm-resources`.
- A different JVM vendor: replace the buildpack list (for example `gcr.io/paketo-buildpacks/adoptium` then `urn:cnb:builder:paketo-buildpacks/java`).
- Native image: `mvn clean spring-boot:build-image -Pnative` (needs a `native` profile with `native-maven-plugin`).

## Spring Boot with Jib or Dekorate

```xml
<plugin>
  <groupId>com.google.cloud.tools</groupId>
  <artifactId>jib-maven-plugin</artifactId>
  <configuration>
    <from><image>bellsoft/liberica-openjdk-debian:25</image></from>
  </configuration>
</plugin>
```

```shell
# Dekorate: generate target/classes/META-INF/dekorate/kubernetes.yml, build with Jib, apply
mvn clean package -Ddekorate.deploy=true \
  -Ddekorate.jib.group=<registry-account> -Ddekorate.jib.docker-build=false
```

Dekorate generates only a `Deployment` unless it finds a `@RestController` or you set `dekorate.kubernetes.ports[0].*` and `dekorate.kubernetes.service-type`. Dekorate is Chapter 1's teaching tool; for larger projects prefer a shared Helm chart (`k8s-delivery`) or Skaffold with hand-owned manifests.

## Getting the image to the cluster

| Cluster | How |
|---------|-----|
| Remote or shared | Push to a registry (`docker login` / `podman login` first). Add an image pull secret if the repository is private. |
| Minikube (docker driver) | `minikube image load <image>` or build inside Minikube's daemon (`eval $(minikube docker-env)`). Set `imagePullPolicy: IfNotPresent` or use a non-`latest` tag, otherwise Kubernetes tries to pull. |
| Kind | `kind load docker-image <image>`, or Quarkus `quarkus-kind`. |
| Docker Desktop Kubernetes | The cluster sees the local Docker images directly. |
| OpenShift Local | `oc new-app openshift/ubi9-openjdk-25~<git-url> --context-dir <dir>` builds in the cluster with S2I. |

Podman instead of Docker: Spring's `build-image` cannot find the daemon until `DOCKER_HOST` points at the Podman socket:

```shell
export DOCKER_HOST=unix://$(podman machine inspect --format '{{.ConnectionInfo.PodmanSocket.Path}}')
```

## Pitfalls

- Jib's default base image is Java 11. Always set the base image for Java 25.
- Jib sets no JVM memory flags, so the heap defaults to 25% of the container limit. Add `-XX:MaxRAMPercentage` (see `k8s-baseline/jvm-resources`).
- Tag the image with the project version or a commit SHA. `latest` makes rollbacks and `kubectl rollout undo` meaningless.
- Keep the tag identical in `pom.xml`, the manifest and `skaffold.yaml`.
- A cold registry login in CI: the pipeline needs a pull/push secret on the `ServiceAccount` (see `k8s-delivery`).
- Do not commit `target/`.

## Cluster actions

Pushing an image and applying manifests are outward-facing. Build locally first (`mvn clean package` without deploy flags), show the result, then ask before pushing or deploying. Confirm the context with `kubectl config current-context` first.
