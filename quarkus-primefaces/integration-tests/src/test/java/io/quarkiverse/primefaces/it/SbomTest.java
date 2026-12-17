package io.quarkiverse.primefaces.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The JavaScript and CSS libraries bundled into the PrimeFaces jar are part of the SBOM of the application.
 */
@QuarkusTest
public class SbomTest {

    @TestHTTPResource("/.well-known/sbom")
    URL sbom;

    @Test
    public void shouldContainBundledJavaScriptLibraries() throws IOException, InterruptedException {
        // PrimeFaces ships the SBOM of its bundled resources since 17.0.0-M3
        assumeTrue(Thread.currentThread().getContextClassLoader()
                .getResource("META-INF/sbom/primefaces-frontend.cdx.json") != null,
                "PrimeFaces does not ship META-INF/sbom/primefaces-frontend.cdx.json");

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(sbom.toString())).header("Accept", "application/vnd.cyclonedx+json").build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("\"pkg:npm/jquery@")
                .contains("\"pkg:npm/chart.js@")
                .contains("\"pkg:github/jeresig/jquery.hotkeys@")
                .contains("Bundled in org.primefaces:primefaces:");
    }
}
