
# Kubernetes-native integration in the framework

Goal: decide whether the application should talk to the Kubernetes API, and if so wire it with the right permissions (book chapter 6).

## Decide first

These libraries are optional. A plain Spring Boot or Quarkus app runs fine with mounted `ConfigMap`s and a `Service` name. Using the API means: an RBAC identity, extra dependencies, startup calls to the API server.

Use them when you need at least one of:
- Properties from `ConfigMap`/`Secret` without touching the `Deployment` (config import).
- Discovery across namespaces with label filters (for example Spring Boot Admin over a whole cluster).
- Custom client-side load balancing across pods (`least-response-time`) in an all-Java system.

Do not use them for: simple calls to one `Service` (use its DNS name), or when Istio already does discovery, load balancing and retries (`k8s-runtime/service-mesh`). Duplicated retries multiply load. If you only need hot-reloaded TLS material, mounted volumes plus Spring `reload-on-update` already do it.

## Quarkus

### Config from the API

```xml
<dependency><groupId>io.quarkus</groupId><artifactId>quarkus-kubernetes-config</artifactId></dependency>
<dependency><groupId>io.quarkus</groupId><artifactId>quarkus-kubernetes</artifactId></dependency>
```

```properties
quarkus.kubernetes-config.enabled = true          # off by default so local runs make no API calls
quarkus.kubernetes-config.secrets.enabled = true
quarkus.kubernetes-config.config-maps = <app>
quarkus.kubernetes-config.secrets = <app>
```

The `ConfigMap` and `Secret` contain an `application.properties` entry. Put them in `src/main/kubernetes/kubernetes.yml`; the Kubernetes extension applies them and **generates the `Role`/`RoleBinding` objects** (a `view-secrets` role and the `view` ClusterRole) for the app's `ServiceAccount`.

### Testing without a cluster

Dev Services for Kubernetes starts an API server container in dev and test mode (`quarkus.kubernetes-client.devservices.flavor = kind` for a full cluster). Mock it with `quarkus-test-kubernetes-client` (scope `test`) and `@WithKubernetesTestServer(setup = ...)`; create the `ConfigMap`/`Secret` in namespace `test`. Missing config fails startup unless `quarkus.kubernetes-config.fail-on-missing-config=false`.

### Stork: discovery and client-side load balancing

Dependencies (`io.quarkus` unless a group is given): `quarkus-rest-client`, `quarkus-smallrye-stork`, `io.smallrye.stork:stork-service-discovery-kubernetes`, and `io.smallrye.stork:stork-load-balancer-least-response-time` only for a non-default strategy.

```properties
quarkus.stork.<service>.service-discovery.type = kubernetes
quarkus.stork.<service>.service-discovery.k8s-namespace = all     # or a namespace name
quarkus.stork.<service>.load-balancer.type = least-response-time  # default is round-robin
```

```java
@RegisterRestClient(baseUri = "stork://<service>")
public interface SampleClient { @GET @Path("/hello") String hello(); }
```

Stork lists the pods behind the `Service` and balances itself instead of using the `Service` VIP. With `quarkus-micrometer-registry-prometheus` it also exports discovery and balancing metrics. Cross-namespace discovery needs a `ClusterRoleBinding` to a role that can read `services` and `endpoints`.

## Spring Boot: Spring Cloud Kubernetes

```xml
<dependencyManagement><dependencies><dependency>
  <groupId>org.springframework.cloud</groupId><artifactId>spring-cloud-dependencies</artifactId>
  <version>2025.1.3</version><type>pom</type><scope>import</scope>
</dependency></dependencies></dependencyManagement>

<dependency>
  <groupId>org.springframework.cloud</groupId>
  <artifactId>spring-cloud-starter-kubernetes-fabric8-all</artifactId>
</dependency>
```

(`-fabric8-config` only for property sources; an alternative client implementation based on the official Kubernetes Java client also exists.)

### Config

```properties
spring.application.name = <app>                    # the ConfigMap/Secret name defaults to this
spring.config.import = kubernetes:
spring.cloud.kubernetes.secrets.enableApi = true   # Secrets via the API are disabled by default
```

Both objects hold an `application.properties` entry and are merged; a `ConfigMap` value wins over a `Secret` value for the same key. Needed RBAC: `get`, `list`, `watch` on `configmaps` (the `view` ClusterRole) and on `secrets` (a dedicated `Role` such as `view-secrets`), bound to the pod's `ServiceAccount`.

### Reload

- Deprecated built-in: `spring.cloud.kubernetes.reload.enabled=true` plus `monitoring-secrets=true` (reloads `@ConfigurationProperties` and `@RefreshScope` beans, or restarts the context).
- Recommended: the **Configuration Watcher** controller (image `springcloud/spring-cloud-kubernetes-configuration-watcher`, pin the tag; no Helm chart, apply its manifest in the app namespace). It watches objects labelled `spring.cloud.kubernetes.config: "true"` (`ConfigMap`) or `spring.cloud.kubernetes.secret: "true"` (`Secret`) and calls `/actuator/refresh` on the app with the same name. Remove all `spring.cloud.kubernetes.reload.*` from the app. The app must expose the refresh actuator endpoint, so protect it.

### Discovery and load balancing

```properties
spring.cloud.kubernetes.discovery.all-namespaces = true
spring.cloud.kubernetes.discovery.service-labels.group = <label-value>   # only Services with this label
```

Needs a `ClusterRoleBinding` to `view` for the `ServiceAccount` in its namespace. For an HTTP client with load balancing, use the declarative interface on `RestClient` (not Feign):

```java
@HttpExchange
public interface SampleQuarkusK8sClient { @GetExchange("/hello") String hello(); }

@Configuration
class ClientConfiguration {
    @Bean @LoadBalanced
    RestClient.Builder loadBalancedRestClientBuilder() { return RestClient.builder(); }

    @Bean
    SampleQuarkusK8sClient client(@LoadBalanced RestClient.Builder builder) {
        RestClient rc = builder.baseUrl("http://<kubernetes-service-name>").build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(rc)).build()
                .createClient(SampleQuarkusK8sClient.class);
    }
}
```

`PodUtils<Pod>` gives the current pod name without a `fieldRef` environment variable.

### Spring Boot Admin across the cluster

`de.codecentric:spring-boot-admin-starter-server` 4.1.4, `@EnableAdminServer`, `@EnableDiscoveryClient`, `@EnableScheduling`, `spring.cloud.kubernetes.discovery.all-namespaces=true`, `service-labels.spring-boot=true`, and a `ClusterRoleBinding`. Label each monitored `Service` with `spring-boot: "true"`.

## RBAC rule of thumb

Give the app its own `ServiceAccount`, namespace-scoped `Role` for what it reads, and a cluster-wide binding only when discovery spans namespaces. Never bind `cluster-admin`.

## Cluster actions

`ClusterRoleBinding`s widen what pods can read cluster-wide. Show the exact RBAC YAML and get approval before applying it.
