---
name: k8s-security
description: Secure a Spring Boot or Quarkus app on Kubernetes - HTTPS and mTLS with cert-manager, CA distribution with trust-manager, certificate hot reload, secrets from HashiCorp Vault via Secrets Store CSI Driver, secret rotation, and dynamic database credentials with Spring Cloud Vault. Use for "TLS", "certificate", "cert-manager", "Vault", "rotate secrets", "mTLS between services".
---

# Security: certificates and secrets

Goal: certificates and credentials are issued, mounted, rotated and reloaded automatically, and the app never owns long-lived secrets (book chapter 5). This skill covers application-facing security, not cluster hardening.

## 1. HTTPS with cert-manager

Order matters. One step at a time, ask before each cluster change.

```shell
helm repo add jetstack https://charts.jetstack.io --force-update
helm install cert-manager --namespace cert-manager --set crds.enabled=true --create-namespace jetstack/cert-manager
kubectl get pod -n cert-manager        # cert-manager, cainjector, webhook all Running
```

Self-signed issuer (local only; use ACME / a real CA in production):

```yaml
apiVersion: cert-manager.io/v1
kind: ClusterIssuer
metadata: { name: ss-cluster-issuer }
spec: { selfSigned: {} }
```

`Certificate` with a JKS keystore for Java (the keystore password comes from a `Secret` in the same namespace):

```yaml
apiVersion: cert-manager.io/v1
kind: Certificate
metadata: { name: <app> }
spec:
  secretName: <app>-cert
  commonName: <service-name>          # the Kubernetes Service name
  dnsNames: [ <service-name>, localhost ]
  issuerRef: { name: ss-cluster-issuer, kind: ClusterIssuer, group: cert-manager.io }
  privateKey: { algorithm: ECDSA, size: 256 }
  keystores:
    jks:
      create: true
      passwordSecretRef: { name: jks-password-secret, key: password }
  duration: 1h          # 1h is the minimum; use days in production
  renewBefore: 5m
```

The resulting `Secret` holds `tls.crt`, `tls.key`, `ca.crt`, `keystore.jks`, `truststore.jks`. Mount it read-only into the pod.

**Spring Boot** (SSL bundles, 3.1+):

```properties
server.port = 8443
server.ssl.bundle = server
server.ssl.client-auth = NEED        # mTLS; remove when clients present no certificate
spring.ssl.bundle.jks.server.keystore.location = ${CERT_PATH}/keystore.jks
spring.ssl.bundle.jks.server.keystore.password = ${PASSWORD}
spring.ssl.bundle.jks.server.truststore.location = ${CERT_PATH}/truststore.jks
spring.ssl.bundle.jks.server.truststore.password = ${PASSWORD}
spring.ssl.bundle.jks.server.reload-on-update = true     # certificate rotation without restart (3.2+)
```

**Quarkus**: `io.quarkiverse.certmanager:quarkus-certmanager` generates the `Certificate` and the volume mount from properties:

```properties
quarkus.certificate.common-name = <service>
quarkus.certificate.secret-name = <service>-cert
quarkus.certificate.keystores.jks.create = true
quarkus.certificate.keystores.jks.password-secret-ref.name = jks-password-secret
quarkus.certificate.keystores.jks.password-secret-ref.key = password
quarkus.certificate.issuer-ref.name = ss-cluster-issuer
quarkus.certificate.issuer-ref.kind = ClusterIssuer
quarkus.certificate.issuer-ref.group = cert-manager.io
quarkus.certificate.autoconfigure = HTTPS_ONLY
```

Test with `kubectl port-forward` and `curl --cacert ca.crt` (and `--cert tls.crt --key tls.key` for mTLS). Extract the PEM files from the `Secret` with `jsonpath` and `base64 -d`. Never print them in a report.

## 2. Client trust: trust-manager

A client must trust the server's CA, but must **not** mount the server's `Secret`, because it contains the private key. Distribute only the CA:

1. Install `jetstack/trust-manager` in the `cert-manager` namespace with `secretTargets.enabled=true` and an authorised secrets list.
2. Bootstrap a CA: a `Certificate` with `isCA: true` issued by the self-signed issuer, then a `ClusterIssuer` of type `ca` that references its `Secret`.
3. Create a `Bundle` (`trust.cert-manager.io/v1alpha1`) with `sources: [secret root-secret / ca.crt]` and `target` of `configMap`, `secret`, and `additionalFormats.jks`. It appears in every namespace.
4. Mount the bundle `Secret` into the client (`/opt/ca/ca-certs.jks`) and reference it: Spring `spring.ssl.bundle.jks.client.truststore.*` plus `RestClientSsl.fromBundle("client")`; Quarkus `quarkus.rest-client.trust-store`.

Issue the server certificate from the CA issuer (`my-ca-issuer`), not the self-signed one.

## 3. Secrets from Vault with the Secrets Store CSI Driver

Mounts external secrets as a volume with no intermediate `Secret`.

```shell
helm repo add hashicorp https://helm.releases.hashicorp.com
helm install vault hashicorp/vault --set server.dev.enabled=true --set csi.enabled=true -n vault --create-namespace
helm repo add secrets-store-csi-driver https://kubernetes-sigs.github.io/secrets-store-csi-driver/charts
helm install csi-secrets-store secrets-store-csi-driver/secrets-store-csi-driver -n k8s-secrets-store-csi --create-namespace \
  --set linux.providersDir=/var/run/secrets-store-csi-providers --set enableSecretRotation=true
```

`server.dev.enabled=true` is for a lab: in-memory, auto-unsealed, root token. Never in production.

Vault side: `vault auth enable kubernetes`, `vault write auth/kubernetes/config kubernetes_host=$K8S_API`, a policy that reads only the app's path, and a role binding a `ServiceAccount` name and namespace to that policy. Application side: a `SecretProviderClass` (`provider: vault`, `vaultAddress: http://vault.vault.svc:8200`, `roleName`, `objects`), a CSI volume in the `Deployment` (`driver: secrets-store.csi.k8s.io`, `secretProviderClass`), and for Spring `SPRING_CONFIG_ADDITIONAL_LOCATION=/mnt/secrets-store/application.properties`.

## 4. Rotation

- CSI Secrets Store re-reads the store on its poll interval (2 minutes by default) when `enableSecretRotation=true`, and updates the mounted file. The app must pick the new value up (Quarkus watches the file in dev mode; Spring needs a refresh mechanism, see `k8s-baseline/config-secrets`).
- Certificates: cert-manager renews before `renewBefore`; the mounted `Secret` volume updates in the running pod; Spring `reload-on-update=true` reloads the SSL bundle. No restart.
- Alternative for apps that cannot reload: Stakater Reloader restarts the pods.

## 5. Dynamic database credentials

Vault's database secrets engine creates a short-lived PostgreSQL user per lease. With Spring Cloud Vault:

```xml
<dependency>
  <groupId>org.springframework.cloud</groupId>
  <artifactId>spring-cloud-vault-config-databases</artifactId>
</dependency>
```

```yaml
spring:
  config.import: vault://                 # required: there is no bootstrap context any more
  datasource.url: jdbc:postgresql://postgres:5432/postgres   # NO credentials here
  cloud.vault:
    uri: http://vault.vault:8200
    authentication: KUBERNETES
    kubernetes.role: spring-app           # a Vault role bound to a dedicated ServiceAccount
    kv.enabled: false
    database: { enabled: true, role: default, backend: database,
                username-property: spring.datasource.username, password-property: spring.datasource.password }
    config.lifecycle: { enabled: true, min-renewal: 10s, expiry-threshold: 30s }
```

Needs a dedicated `ServiceAccount` in the app's namespace (`serviceAccountName` in the `Deployment`), a Vault policy for `database/creds/<role>`, `vault secrets enable database`, a `database/config/postgres` connection and a `database/roles/<role>` with creation statements and TTLs.

Known failures:
- `The server requested SCRAM-based authentication, but no password was provided` = `spring.config.import: vault://` is missing.
- `permission denied for schema public` when the app runs Liquibase/Flyway = PostgreSQL 15+ no longer lets ordinary users `CREATE` in `public`. Add `GRANT CREATE, USAGE ON SCHEMA public TO "{{name}}"` to the role's `creation_statements`.

## Rules

- Self-signed CA, dev-mode Vault, and `sslmode=disable` are lab shortcuts. Say so in the output.
- Give each application its own `ServiceAccount`, Vault role and policy scoped to its own path.
- Do not weaken TLS to get a demo working (`--insecure`, trust-all) in anything but a throwaway test.

## Cluster actions

Every `helm install`, `kubectl apply` and `vault write` here changes shared state. Do one, report, ask. Never print tokens, passwords or keys.
