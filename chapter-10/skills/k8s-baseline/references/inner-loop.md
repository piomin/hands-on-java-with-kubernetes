
# Inner development loop

Goal: seconds, not minutes, between a code change and seeing it work, with the cluster as the target (book chapters 2 and 4).

## Pick the cluster

Everything in the book is verified on **Minikube running on Docker**. Use it unless there is a reason not to.

| Option | Pick it when |
|--------|--------------|
| Minikube (Docker driver) | Default. Add-ons (`metrics-server`, `ingress`), multi-node possible, `minikube service` / `minikube tunnel` for `NodePort` / `LoadBalancer`. |
| Kind | Multi-node simulation, CI. Only containerd. Load images with `kind load docker-image`. |
| Docker Desktop Kubernetes | One click, single node, no add-ons; sees local images directly. |
| Podman Desktop + Minikube/Kind | No Docker licence. Set `DOCKER_HOST` to the Podman socket for Buildpacks. Minikube's Podman driver is still experimental. |
| OpenShift Local (`crc`) | You target OpenShift. At least 8 GB RAM. `oc new-app` builds in the cluster. |

Give the container engine enough resources; 4 CPUs and 16 GB is comfortable when many tools are installed. Before every deploy: `kubectl config current-context`.

Install a throwaway PostgreSQL with Helm (CloudPirates chart, OCI, no repo to add):

```shell
helm install person-db oci://registry-1.docker.io/cloudpirates/postgres --version 0.24.1 \
  --set auth.username=quarkus --set auth.database=quarkus
```

The `Secret` is `person-db-postgres`, key `postgres-password`; the host is the `Service` `person-db-postgres:5432`. `helm uninstall <release>` removes it.

## Choose the tool

| Tool | Runs the app | Good for | Limits |
|------|--------------|----------|--------|
| Quarkus dev mode (`mvn quarkus:dev`) | Laptop | Fastest loop. Dev Services starts PostgreSQL etc. in a container; no cluster needed. | Not on Kubernetes. |
| Quarkus remote dev (`mvn quarkus:remote-dev`) | Pod | Push source changes into the running pod. Needs `quarkus.package.jar.type=mutable-jar`, `quarkus.live-reload.password`, env `QUARKUS_LAUNCH_DEVMODE=true`, and an address reachable from the laptop (`NodePort`). | **Dev only.** Never ship a live-reload password. |
| Eclipse JKube (`k8s:resource`, `k8s:build`, `k8s:apply`, `k8s:debug`, `k8s:watch`) | Pod | Manifests and image from the Maven build, remote debug on 5005 through port-forward, watch + Spring Boot DevTools (`excludeDevtools=false`, `spring.devtools.remote.secret`). | Spring DevTools in the image is a dev-only trick. |
| Skaffold | Pod | Framework-neutral build, push, deploy; `dev` rebuilds on change; `debug` attaches JDWP; Helm and raw manifests; profiles. Used for Spring Boot in the book. | Full image rebuild per change. |
| mirrord | Laptop | Run the app locally with the cluster's network, env and files; mirror or steal traffic. No image build. Linux and macOS only. | Needs an agent pod in the namespace. |

The book uses Skaffold for Spring Boot and the Quarkus Kubernetes extension for Quarkus.

## Skaffold

```shell
brew install skaffold
skaffold init                         # or: skaffold init --generate-manifests=true
skaffold dev                          # watch, rebuild, redeploy
skaffold run                          # one-off deploy, no watching
skaffold run --status-check=false -p=postgres   # install the DB profile once
skaffold debug --port-forward         # JDWP via JAVA_TOOL_OPTIONS, ports forwarded
```

Template: `k8s-baseline` -> `templates/skaffold.yaml` (`apiVersion: skaffold/v4beta13`).

- Local cluster: `build.local.push: false`.
- Buildpacks builder `paketobuildpacks/builder-noble-java-tiny` with `BP_JVM_VERSION=25`, or `jib` with `args: [-Pjib, -DskipTests]`.
- The image in `skaffold.yaml` must equal the image in the manifest, or Skaffold does not substitute the tag.
- Install dependencies (a database) in a `profile` with a `helm` deployer: `remoteChart: oci://registry-1.docker.io/cloudpirates/postgres`, `version`, `wait: false`, `setValues`. Run it once, then use plain `skaffold dev` for the app only.
- A shared Helm chart can replace generated manifests: `manifests.helm.releases[*].remoteChart` plus `repo`, with `setValues` such as `image.repository`, `image.tag`, `envs[0].name` and `extraEnvVarsSecret[0].*`.

## mirrord

```shell
brew install metalbear-co/mirrord/mirrord
mirrord exec --target deployment/<app> mvn quarkus:dev
mirrord exec -f config.json --target deployment/<app> mvn quarkus:dev
```

```json
{ "feature": { "network": { "incoming": { "mode": "steal",
  "http_filter": { "header_filter": "X-Forward-To-Local: true" } } } } }
```

Default mode mirrors traffic (a copy reaches your local process). `steal` makes only your process answer; the header filter limits stealing to requests carrying the header, so teammates' traffic is untouched. For Quarkus remove the `%prod.` prefix from datasource properties in dev mode, and disable Dev Services so it connects to the cluster database instead of starting its own.

## Debug a pod

`mvn k8s:debug` (JKube, port 5005), `skaffold debug --port-forward`, or mirrord with your IDE. Attach the IDE with a remote JVM debug configuration to `localhost:5005`.

## Cluster actions

`skaffold run/dev`, `helm install`, `mirrord` (creates an agent pod), `minikube start/delete` all change the environment. Propose, wait, run one, report. Never delete a Minikube profile without explicit approval.
