package io.quarkiverse.primefaces.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.quarkus.sbom.ComponentDependencies;
import io.quarkus.sbom.ComponentDescriptor;
import io.quarkus.sbom.SbomContribution;

/**
 * The SBOMs of PrimeFaces and PrimeFaces Extensions merged into one contribution: jQuery is bundled into both.
 */
class BundledResourcesSbomMergeTest {

    private static SbomContribution primeFacesExtensions;
    private static SbomContribution merged;
    private static Map<String, ComponentDescriptor> components;

    @BeforeAll
    static void merge() throws IOException {
        SbomContribution primeFaces = parse("/sbom/primefaces-frontend.cdx.json", "org.primefaces:primefaces:17.0.0");
        primeFacesExtensions = parse("/sbom/primefaces-extensions-frontend.cdx.json",
                "org.primefaces.extensions:primefaces-extensions:17.0.0");
        merged = BundledResourcesSbom.merge(List.of(primeFaces, primeFacesExtensions));
        components = merged.components().stream()
                .collect(Collectors.toMap(ComponentDescriptor::getBomRef, Function.identity()));
    }

    private static SbomContribution parse(String resource, String bundledIn) throws IOException {
        try (InputStream in = BundledResourcesSbomMergeTest.class.getResourceAsStream(resource)) {
            return BundledResourcesSbom.parse(in, bundledIn);
        }
    }

    @Test
    void componentBundledIntoSeveralJarsIsListedOnce() {
        assertEquals(6, merged.components().size());
        assertEquals(6, components.size());
    }

    @Test
    void componentBundledIntoSeveralJarsNamesEachJar() {
        ComponentDescriptor jquery = components.get("pkg:npm/jquery@4.1.0");
        assertEquals("Bundled in org.primefaces:primefaces:17.0.0; "
                + "Bundled in org.primefaces.extensions:primefaces-extensions:17.0.0", jquery.getPedigree());
        // top-level in PrimeFaces, transitive in PrimeFaces Extensions
        assertTrue(jquery.isTopLevel());
        assertEquals("jquery", jquery.getName());
    }

    @Test
    void integrityFromAnyJar() {
        // the strongest hash (SHA-512) of PrimeFaces Extensions, PrimeFaces has none
        assertEquals("sha512-AAECAwQFBgcICQ==", components.get("pkg:npm/jquery@4.1.0").getIntegrity());
    }

    @Test
    void componentWithoutVersion() {
        ComponentDescriptor jkanban = components.get("pkg:npm/jkanban");
        assertEquals("jkanban", jkanban.getName());
        assertNull(jkanban.getVersion());
        assertTrue(jkanban.isTopLevel());
        assertEquals("Bundled in org.primefaces.extensions:primefaces-extensions:17.0.0. "
                + "Copied into the PrimeFaces Extensions sources: kanban/jkanban.js. Version unknown", jkanban.getPedigree());
    }

    @Test
    void dependenciesOfAllJars() {
        Map<String, Set<String>> dependencies = merged.dependencies().stream().collect(Collectors.toMap(
                ComponentDependencies::getBomRef, d -> Set.copyOf(d.getDependsOn())));
        assertEquals(Map.of(
                "pkg:npm/quill@2.0.3", Set.of("pkg:npm/parchment@3.0.0"),
                "pkg:npm/jkanban", Set.of("pkg:npm/jquery@4.1.0")), dependencies);
    }
}
