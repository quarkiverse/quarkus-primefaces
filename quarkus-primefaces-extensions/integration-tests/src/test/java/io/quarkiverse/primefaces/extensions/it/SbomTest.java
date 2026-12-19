package io.quarkiverse.primefaces.extensions.it;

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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * The JavaScript and CSS libraries bundled into the jars of PrimeFaces, PrimeFaces Extensions and the Monaco editor
 * are part of the SBOM of the application, served by quarkus-cyclonedx at its default path {@code /.well-known/sbom}.
 * <p>
 * The expected values are taken from the SBOMs the jars ship, so the test does not need updating when a library is
 * updated.
 */
@QuarkusTest
public class SbomTest {

    /** The SBOMs of the jars, the ones that are not shipped (older versions) are skipped. */
    private static final List<String> BUNDLED_SBOMS = List.of(
            "META-INF/sbom/primefaces-frontend.cdx.json",
            "META-INF/sbom/primefaces-extensions-frontend.cdx.json",
            "META-INF/sbom/resources-monacoeditor-frontend.cdx.json");

    @TestHTTPResource("/.well-known/sbom")
    URL sbomUrl;

    /** The SBOMs the jars ship. */
    private List<JsonObject> bundledSboms;

    /** The SBOM of the application, served by quarkus-cyclonedx. */
    private JsonObject applicationSbom;

    @BeforeEach
    void loadSboms() throws IOException, InterruptedException {
        bundledSboms = new ArrayList<>();
        for (String resource : BUNDLED_SBOMS) {
            try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
                if (in != null) {
                    try (JsonReader reader = Json.createReader(in)) {
                        bundledSboms.add(reader.readObject());
                    }
                }
            }
        }
        // PrimeFaces Extensions ships the SBOM of its bundled resources since 17.0.0-M3
        assumeTrue(Thread.currentThread().getContextClassLoader().getResource(BUNDLED_SBOMS.get(1)) != null,
                "PrimeFaces Extensions does not ship " + BUNDLED_SBOMS.get(1));

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(sbomUrl.toString())).header("Accept", "application/vnd.cyclonedx+json")
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        try (JsonReader reader = Json.createReader(new StringReader(response.body()))) {
            applicationSbom = reader.readObject();
        }
        assertThat(applicationSbom.getString("bomFormat")).isEqualTo("CycloneDX");
    }

    @Test
    public void shouldContainEveryBundledComponent() {
        Map<String, JsonObject> components = componentsByRef(applicationSbom);
        for (JsonObject bundledSbom : bundledSboms) {
            String bundledIn = "Bundled in " + coordinates(bundledSbom);
            for (JsonObject bundled : bundledSbom.getJsonArray("components").getValuesAs(JsonObject.class)) {
                String ref = bundled.getString("bom-ref");
                assertThat(components).as("component %s", ref).containsKey(ref);
                JsonObject component = components.get(ref);
                assertThat(component.getString("purl")).as("purl of %s", ref).isEqualTo(bundled.getString("purl"));
                assertThat(component.getString("name")).as("name of %s", ref).isEqualTo(bundled.getString("name"));
                assertThat(component.getString("version", null)).as("version of %s", ref)
                        .isEqualTo(bundled.getString("version", null));
                assertThat(component.getJsonObject("pedigree").getString("notes")).as("pedigree of %s", ref)
                        .contains(bundledIn);
                if (bundled.containsKey("licenses")) {
                    assertThat(component.getJsonArray("licenses")).as("licenses of %s", ref).isNotEmpty();
                }
                if (bundled.containsKey("hashes")) {
                    assertThat(component.getJsonArray("hashes")).as("hashes of %s", ref).isNotEmpty();
                }
            }
        }
    }

    @Test
    public void shouldListComponentsBundledIntoSeveralJarsOnce() {
        List<String> refs = applicationSbom.getJsonArray("components").getValuesAs(JsonObject.class).stream()
                .map(c -> c.getString("bom-ref")).toList();
        assertThat(refs).doesNotHaveDuplicates();
        List<String> dependencyRefs = applicationSbom.getJsonArray("dependencies").getValuesAs(JsonObject.class).stream()
                .map(d -> d.getString("ref")).toList();
        assertThat(dependencyRefs).doesNotHaveDuplicates();
    }

    @Test
    public void shouldLinkDirectDependenciesOfTheJarsToTheApplication() {
        String appRef = applicationSbom.getJsonObject("metadata").getJsonObject("component").getString("bom-ref");
        List<String> appDependsOn = dependsOn(applicationSbom, appRef);

        Set<String> direct = new HashSet<>();
        Set<String> all = new HashSet<>();
        for (JsonObject bundledSbom : bundledSboms) {
            direct.addAll(dependsOn(bundledSbom, rootRef(bundledSbom)));
            all.addAll(componentsByRef(bundledSbom).keySet());
        }
        assertThat(appDependsOn).containsAll(direct);
        // components that are transitive in every jar are not linked to the application
        all.removeAll(direct);
        assertThat(appDependsOn).doesNotContainAnyElementsOf(all);
    }

    @Test
    public void shouldKeepDependenciesBetweenBundledComponents() {
        for (JsonObject bundledSbom : bundledSboms) {
            for (JsonObject dependency : bundledSbom.getJsonArray("dependencies").getValuesAs(JsonObject.class)) {
                String ref = dependency.getString("ref");
                if (ref.equals(rootRef(bundledSbom))) {
                    continue;
                }
                assertThat(dependsOn(applicationSbom, ref)).as("dependencies of %s", ref)
                        .containsAll(dependsOn(bundledSbom, ref));
            }
        }
    }

    private static String rootRef(JsonObject sbom) {
        return sbom.getJsonObject("metadata").getJsonObject("component").getString("bom-ref");
    }

    private static String coordinates(JsonObject sbom) {
        JsonObject root = sbom.getJsonObject("metadata").getJsonObject("component");
        return root.getString("group") + ":" + root.getString("name") + ":" + root.getString("version");
    }

    private static Map<String, JsonObject> componentsByRef(JsonObject sbom) {
        return sbom.getJsonArray("components").getValuesAs(JsonObject.class).stream()
                .collect(Collectors.toMap(c -> c.getString("bom-ref"), Function.identity(), (a, b) -> a));
    }

    private static List<String> dependsOn(JsonObject sbom, String ref) {
        return sbom.getJsonArray("dependencies").getValuesAs(JsonObject.class).stream()
                .filter(d -> d.getString("ref").equals(ref))
                .findFirst()
                .map(d -> d.getJsonArray("dependsOn"))
                .map(SbomTest::strings)
                .orElse(List.of());
    }

    private static List<String> strings(JsonArray array) {
        return array.getValuesAs(JsonString.class).stream().map(JsonString::getString).toList();
    }
}
