package io.quarkiverse.primefaces.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.quarkus.sbom.ComponentDependencies;
import io.quarkus.sbom.ComponentDescriptor;
import io.quarkus.sbom.LicenseInfo;
import io.quarkus.sbom.SbomContribution;

class BundledResourcesSbomTest {

    private static SbomContribution contribution;
    private static Map<String, ComponentDescriptor> components;

    @BeforeAll
    static void parse() throws IOException {
        try (InputStream in = BundledResourcesSbomTest.class.getResourceAsStream("/sbom/primefaces-frontend.cdx.json")) {
            contribution = BundledResourcesSbom.parse(in, "org.primefaces:primefaces:17.0.0");
        }
        components = contribution.components().stream()
                .collect(Collectors.toMap(ComponentDescriptor::getBomRef, Function.identity()));
    }

    @Test
    void componentsWithoutTheBundlingLibrary() {
        assertEquals(5, components.size());
        assertFalse(components.keySet().stream().anyMatch(ref -> ref.startsWith("pkg:maven/")));
    }

    @Test
    void npmComponent() {
        ComponentDescriptor fullcalendar = components.get("pkg:npm/%40fullcalendar/core@5.11.5");
        assertEquals("npm", fullcalendar.getType());
        assertEquals("@fullcalendar", fullcalendar.getNamespace());
        assertEquals("core", fullcalendar.getName());
        assertEquals("5.11.5", fullcalendar.getVersion());
        assertEquals(ComponentDescriptor.SCOPE_RUNTIME, fullcalendar.getScope());
        assertEquals(List.of("MIT"), fullcalendar.getLicenses().stream().map(LicenseInfo::name).toList());
        assertEquals("Bundled in org.primefaces:primefaces:17.0.0", fullcalendar.getPedigree());
    }

    @Test
    void vendoredComponent() {
        ComponentDescriptor keypad = components.get("pkg:github/kbwood/keypad@2.1.1");
        assertEquals("github", keypad.getType());
        // the name of the bundling library, not the one of the purl (keypad)
        assertEquals("jquery.keypad", keypad.getName());
        assertEquals(List.of("MIT"), keypad.getLicenses().stream().map(LicenseInfo::name).toList());
        assertEquals("Bundled in org.primefaces:primefaces:17.0.0. "
                + "Copied into the PrimeFaces sources: packages/keyboard/keyboard/src/jquery.keypad.js", keypad.getPedigree());
    }

    @Test
    void directDependenciesOfTheBundlingLibraryAreTopLevel() {
        assertTrue(components.get("pkg:npm/jquery@4.1.0").isTopLevel());
        assertTrue(components.get("pkg:npm/quill@2.0.3").isTopLevel());
        assertTrue(components.get("pkg:github/kbwood/keypad@2.1.1").isTopLevel());
        assertFalse(components.get("pkg:npm/parchment@3.0.0").isTopLevel());
    }

    @Test
    void dependenciesBetweenBundledComponents() {
        Map<String, ComponentDependencies> dependencies = contribution.dependencies().stream()
                .collect(Collectors.toMap(ComponentDependencies::getBomRef, Function.identity()));
        // the entry of the bundling library is not contributed, it would replace the one of the Quarkus core
        assertEquals(Map.of("pkg:npm/quill@2.0.3", List.of("pkg:npm/parchment@3.0.0")),
                dependencies.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                        e -> List.copyOf(e.getValue().getDependsOn()))));
    }
}
