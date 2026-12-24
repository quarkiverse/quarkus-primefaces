package io.quarkiverse.primefaces.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The JavaScript and CSS libraries bundled into the PrimeFaces jar are part of the SBOM of the application, served by
 * quarkus-cyclonedx at its default path {@code /.well-known/sbom}.
 * <p>
 * The expected values are taken from the SBOM PrimeFaces ships in its jar, so the test does not need updating when
 * PrimeFaces updates a library.
 */
@QuarkusTest
public class SbomTest {

    private static final String PRIMEFACES_SBOM = "META-INF/sbom/primefaces-frontend.cdx.json";

    @TestHTTPResource("/.well-known/sbom")
    URL sbomUrl;

    /** The SBOM PrimeFaces ships in its jar. */
    private JsonObject primeFacesSbom;

    /** The SBOM of the application, served by quarkus-cyclonedx. */
    private JsonObject applicationSbom;

    @BeforeEach
    void loadSboms() throws IOException, InterruptedException {
        // PrimeFaces ships the SBOM of its bundled resources since 17.0.0-M3
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(PRIMEFACES_SBOM)) {
            assumeTrue(in != null, "PrimeFaces does not ship " + PRIMEFACES_SBOM);
            try (JsonReader reader = Json.createReader(in)) {
                primeFacesSbom = reader.readObject();
            }
        }

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(sbomUrl.toString())).header("Accept", "application/vnd.cyclonedx+json")
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                contentType -> assertThat(contentType).startsWith("application/vnd.cyclonedx+json"));
        try (JsonReader reader = Json.createReader(new StringReader(response.body()))) {
            applicationSbom = reader.readObject();
        }
        assertThat(applicationSbom.getString("bomFormat")).isEqualTo("CycloneDX");
    }

    @Test
    public void shouldContainEveryBundledComponent() {
        Map<String, JsonObject> components = componentsByRef(applicationSbom);
        String bundledIn = "Bundled in org.primefaces:primefaces:" + primeFacesVersion();

        List<JsonObject> expected = primeFacesSbom.getJsonArray("components").getValuesAs(JsonObject.class);
        assertThat(expected).isNotEmpty();
        for (JsonObject bundled : expected) {
            String ref = bundled.getString("bom-ref");
            assertThat(components).as("component %s", ref).containsKey(ref);
            JsonObject component = components.get(ref);
            assertThat(component.getString("purl")).as("purl of %s", ref).isEqualTo(bundled.getString("purl"));
            assertThat(component.getString("name")).as("name of %s", ref).isEqualTo(bundled.getString("name"));
            assertThat(component.getString("version")).as("version of %s", ref).isEqualTo(bundled.getString("version"));
            assertThat(component.getJsonObject("pedigree").getString("notes")).as("pedigree of %s", ref)
                    .startsWith(bundledIn);
            if (bundled.containsKey("licenses")) {
                assertThat(component.getJsonArray("licenses")).as("licenses of %s", ref).isNotEmpty();
            }
        }
    }

    @Test
    public void shouldContainJQuery() {
        JsonObject jquery = componentsByRef(applicationSbom).values().stream()
                .filter(c -> c.getString("purl").startsWith("pkg:npm/jquery@"))
                .findFirst().orElseThrow(() -> new AssertionError("jQuery not in the SBOM"));
        assertThat(jquery.getString("name")).isEqualTo("jquery");
        assertThat(jquery.getString("version")).isNotBlank();
        assertThat(jquery.getJsonArray("licenses").getJsonObject(0).getJsonObject("license").getString("id"))
                .isEqualTo("MIT");
    }

    @Test
    public void shouldLinkDirectDependenciesOfPrimeFacesToTheApplication() {
        String appRef = applicationSbom.getJsonObject("metadata").getJsonObject("component").getString("bom-ref");
        List<String> appDependsOn = dependsOn(applicationSbom, appRef);

        String primeFacesRef = primeFacesSbom.getJsonObject("metadata").getJsonObject("component").getString("bom-ref");
        List<String> direct = dependsOn(primeFacesSbom, primeFacesRef);
        assertThat(direct).isNotEmpty();
        assertThat(appDependsOn).containsAll(direct);

        // transitive dependencies of the bundled libraries are not linked to the application
        List<String> transitive = componentsByRef(primeFacesSbom).keySet().stream()
                .filter(ref -> !direct.contains(ref)).toList();
        assertThat(appDependsOn).doesNotContainAnyElementsOf(transitive);
    }

    @Test
    public void shouldKeepDependenciesBetweenBundledComponents() {
        for (JsonObject dependency : primeFacesSbom.getJsonArray("dependencies").getValuesAs(JsonObject.class)) {
            String ref = dependency.getString("ref");
            if (ref.startsWith("pkg:maven/")) {
                continue;
            }
            assertThat(dependsOn(applicationSbom, ref)).as("dependencies of %s", ref)
                    .containsExactlyInAnyOrderElementsOf(dependsOn(primeFacesSbom, ref));
        }
    }

    @Test
    public void shouldKeepJavaDependenciesOfPrimeFaces() {
        String primeFacesRef = dependencies(applicationSbom).keySet().stream()
                .filter(ref -> ref.startsWith("pkg:maven/org.primefaces/primefaces@"))
                .findFirst().orElseThrow(() -> new AssertionError("PrimeFaces not in the SBOM"));
        // the Quarkus core lists the Maven dependencies of PrimeFaces, the bundled libraries must not replace them
        assertThat(dependsOn(applicationSbom, primeFacesRef)).isNotEmpty().allMatch(ref -> ref.startsWith("pkg:maven/"));
    }

    private String primeFacesVersion() {
        return primeFacesSbom.getJsonObject("metadata").getJsonObject("component").getString("version");
    }

    private static Map<String, JsonObject> componentsByRef(JsonObject sbom) {
        return sbom.getJsonArray("components").getValuesAs(JsonObject.class).stream()
                .collect(Collectors.toMap(c -> c.getString("bom-ref"), Function.identity(), (a, b) -> a));
    }

    private static Map<String, JsonObject> dependencies(JsonObject sbom) {
        return sbom.getJsonArray("dependencies").getValuesAs(JsonObject.class).stream()
                .collect(Collectors.toMap(d -> d.getString("ref"), Function.identity(), (a, b) -> a));
    }

    private static List<String> dependsOn(JsonObject sbom, String ref) {
        JsonObject dependency = dependencies(sbom).get(ref);
        if (dependency == null) {
            return List.of();
        }
        JsonArray dependsOn = dependency.getJsonArray("dependsOn");
        return dependsOn == null ? List.of()
                : dependsOn.getValuesAs(JsonString.class).stream().map(JsonString::getString).toList();
    }
}
