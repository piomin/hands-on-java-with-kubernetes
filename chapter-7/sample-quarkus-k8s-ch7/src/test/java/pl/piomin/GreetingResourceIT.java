package pl.piomin;

import io.fabric8.knative.client.KnativeClient;
import io.fabric8.knative.serving.v1.Revision;
import io.fabric8.knative.serving.v1.Service;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.LocalPortForward;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.hamcrest.CoreMatchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Verifies the app deployed on Knative. Requires a cluster with Knative Serving and Kourier.
 * Run it with: mvn clean verify -Pknative
 */
class GreetingResourceIT {

    private static final String NAMESPACE = "default";
    private static final String SERVICE_NAME = "sample-quarkus-k8s-ch7";
    private static final String KOURIER_NAMESPACE = "kourier-system";
    private static final int KOURIER_HTTP_PORT = 8080;

    private static KubernetesClient client;
    private static KnativeClient knativeClient;
    private static Service service;

    @BeforeAll
    static void waitForService() {
        client = new KubernetesClientBuilder().build();
        knativeClient = client.adapt(KnativeClient.class);
        service = knativeClient.services()
                .inNamespace(NAMESPACE)
                .withName(SERVICE_NAME)
                .waitUntilCondition(GreetingResourceIT::isReady, 3, TimeUnit.MINUTES);
    }

    @AfterAll
    static void closeClient() {
        client.close();
    }

    @Test
    void shouldApplyAutoscalingSettings() {
        Revision revision = knativeClient.revisions()
                .inNamespace(NAMESPACE)
                .withName(service.getStatus().getLatestReadyRevisionName())
                .get();
        Map<String, String> annotations = revision.getMetadata().getAnnotations();
        assertEquals("rps", annotations.get("autoscaling.knative.dev/metric"));
        assertEquals("50", annotations.get("autoscaling.knative.dev/target"));
    }

    @Test
    void shouldServeRequestThroughKnative() throws IOException {
        // Kourier routes by the Host header, so no DNS entry for the service URL is needed
        String host = URI.create(service.getStatus().getUrl()).getHost();
        try (LocalPortForward gateway = client.pods()
                .inNamespace(KOURIER_NAMESPACE)
                .resource(gatewayPod())
                .portForward(KOURIER_HTTP_PORT)) {
            given()
                    .baseUri("http://localhost")
                    .port(gateway.getLocalPort())
                    .header("Host", host)
              .when().get("/hello")
              .then()
                    .statusCode(200)
                    .body(is("Hello from Quarkus REST"));
        }
        // Even if the service was scaled to zero, the request must have started a pod of the ready revision
        List<Pod> pods = client.pods()
                .inNamespace(NAMESPACE)
                .withLabel("serving.knative.dev/revision", service.getStatus().getLatestReadyRevisionName())
                .list()
                .getItems();
        assertFalse(pods.isEmpty());
    }

    private static Pod gatewayPod() {
        return client.pods()
                .inNamespace(KOURIER_NAMESPACE)
                .withLabel("app", "3scale-kourier-gateway")
                .list()
                .getItems()
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Kourier gateway is not running"));
    }

    // The status can describe the previous revision until Knative observes the new generation
    private static boolean isReady(Service service) {
        return service != null
                && service.getStatus() != null
                && service.getMetadata().getGeneration().equals(service.getStatus().getObservedGeneration())
                && service.getStatus().getConditions().stream()
                    .anyMatch(c -> "Ready".equals(c.getType()) && "True".equals(c.getStatus()));
    }
}
