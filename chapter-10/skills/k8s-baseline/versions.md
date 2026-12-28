# Baseline versions

Single place for versions used by the `java-k8s` skills. The authoritative sources are Chapter 0 of the book and the root `pom.xml` of this repository; when they change, change this file in the same pull request.

## Platform and frameworks

| Item | Version | Source |
|------|---------|--------|
| Java | 25 | book ch. 0, `pom.xml` `java.version` |
| Spring Boot | 4.0 | book ch. 0 |
| Spring Cloud (BOM) | 2025.1.3 | book ch. 6 |
| Quarkus | 3.x (book text 3.31; the repository `pom.xml` `quarkus.version` is the live value) | book ch. 0 / `pom.xml` |
| Kubernetes | 1.37 | book ch. 0 |
| Local cluster | Minikube on Docker (the verified setup) | book ch. 2 |

## Cluster tools installed in the exercises

| Tool | Version | Installed with | Chapter |
|------|---------|----------------|---------|
| PostgreSQL (CloudPirates chart) | 0.24.1 | `helm install ... oci://registry-1.docker.io/cloudpirates/postgres --version 0.24.1` | 2, 4, 5, 9 |
| Kafka (CloudPirates chart) | 0.3.1 | `helm install ... oci://registry-1.docker.io/cloudpirates/kafka --version 0.3.1` | 7 |
| kube-prometheus-stack | latest at install time (pin it for shared clusters) | `prometheus-community/kube-prometheus-stack` | 3 |
| cert-manager, trust-manager | latest at install time (pin for shared clusters) | `jetstack/cert-manager`, `jetstack/trust-manager` | 5 |
| Quarkus cert-manager extension | `io.quarkiverse.certmanager:quarkus-certmanager` 1.0.2 | Maven | 5 |
| HashiCorp Vault, Secrets Store CSI Driver | chart defaults | `hashicorp/vault`, `secrets-store-csi-driver/secrets-store-csi-driver` | 5 |
| Knative Serving, Kourier | 1.19.0 | `kubectl apply` of the release YAMLs | 7 |
| KEDA | chart default | `kedacore/keda` | 7 |
| Kyverno | chart default | `kyverno/kyverno` with `config.excludeGroups: []` | 7 |
| Cryostat operator | 4.0.1 | OLM `Subscription` | 7 |
| Istio | **1.32.0** (addons from `release-1.32`) | `istioctl install -f istio.yaml` | 8 |
| Tekton Pipelines | v1.15.0 | `kubectl apply` of the release YAML | 9 |
| Argo CD | chart default | `argo/argo-cd` | 9 |
| Sealed Secrets | chart default | `sealed-secrets/sealed-secrets` | 9 |
| Atlas operator | chart default | `oci://ghcr.io/ariga/charts/atlas-operator` | 9 |

## Developer tools

| Tool | Version / note |
|------|----------------|
| Spring Boot CLI | 4.0.x |
| Quarkus CLI | 3.x |
| Dekorate | 5.0.0 (`kubernetes-spring-starter`, `jib-annotations`) |
| Skaffold | `apiVersion: skaffold/v4beta13` |
| Spring Boot Admin | 4.1.4 |
| Helm | 4.x |
| Maven | 3.9+ |

## Rules

- Istio stays at the version above in every text and command. Both tracing providers (Jaeger and Zipkin, port 9411) stay in the `IstioOperator` and `Telemetry` objects.
- "Latest at install time" means the exercise does not pin it. For a shared or production cluster, pin the chart version.
- Do not use `:latest` image tags for anything that reaches a shared cluster. The book uses `latest` in a few demo manifests (sonar scanner, Kubedock); pin them in real pipelines.
