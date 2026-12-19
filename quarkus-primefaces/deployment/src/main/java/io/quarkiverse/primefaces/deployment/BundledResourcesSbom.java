package io.quarkiverse.primefaces.deployment;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;

import org.jboss.logging.Logger;

import io.quarkus.bootstrap.model.ApplicationModel;
import io.quarkus.maven.dependency.ResolvedDependency;
import io.quarkus.sbom.ComponentDependencies;
import io.quarkus.sbom.ComponentDescriptor;
import io.quarkus.sbom.LicenseInfo;
import io.quarkus.sbom.Purl;
import io.quarkus.sbom.SbomContribution;

/**
 * Reads the CycloneDX SBOM that a library ships for the third-party code bundled into its jar, e.g. the JavaScript and
 * CSS libraries PrimeFaces bundles into {@code META-INF/resources}, and converts it into an {@link SbomContribution}
 * for the SBOM of the application.
 * <p>
 * The Maven dependency graph only knows the jar itself, so without this the bundled libraries are invisible to
 * vulnerability scanners and license reviews of the application.
 * <p>
 * The direct dependencies of the bundling library (the {@code dependsOn} of its {@code metadata.component}) become
 * top-level components of the application. They are not linked to the Maven component of the library, because a
 * contributed dependency entry for that component would replace the one of the Quarkus core contribution.
 */
public final class BundledResourcesSbom {

    private static final Logger LOG = Logger.getLogger(BundledResourcesSbom.class);

    private BundledResourcesSbom() {
    }

    /**
     * Reads the SBOM {@code resource} from the runtime dependency {@code groupId:artifactId}.
     *
     * @param model the application model
     * @param groupId group id of the library bundling the code
     * @param artifactId artifact id of the library bundling the code
     * @param resource path of the CycloneDX JSON file in the jar, e.g. {@code META-INF/sbom/primefaces-frontend.cdx.json}
     * @return the contribution, empty if the dependency is not part of the application or does not contain the file
     *         (e.g. an older version)
     */
    public static Optional<SbomContribution> read(ApplicationModel model, String groupId, String artifactId, String resource) {
        for (ResolvedDependency dependency : model.getRuntimeDependencies()) {
            if (!groupId.equals(dependency.getGroupId()) || !artifactId.equals(dependency.getArtifactId())) {
                continue;
            }
            String bundledIn = dependency.getGroupId() + ":" + dependency.getArtifactId() + ":" + dependency.getVersion();
            SbomContribution contribution = dependency.getContentTree().apply(resource, visit -> {
                if (visit == null) {
                    return null;
                }
                try (InputStream in = Files.newInputStream(visit.getPath())) {
                    return parse(in, bundledIn);
                } catch (IOException e) {
                    throw new UncheckedIOException("Failed to read " + resource + " from " + bundledIn, e);
                }
            });
            if (contribution == null) {
                LOG.debugf("%s does not contain %s, its bundled resources are not added to the SBOM", bundledIn, resource);
            }
            return Optional.ofNullable(contribution);
        }
        return Optional.empty();
    }

    /**
     * Converts a CycloneDX JSON SBOM into an {@link SbomContribution}.
     *
     * @param in the CycloneDX JSON
     * @param bundledIn coordinates of the library bundling the components, for the pedigree notes
     * @return the contribution with all components of the SBOM, except its {@code metadata.component}
     */
    static SbomContribution parse(InputStream in, String bundledIn) {
        JsonObject sbom;
        try (JsonReader reader = Json.createReader(in)) {
            sbom = reader.readObject();
        }
        String rootRef = sbom.getJsonObject("metadata").getJsonObject("component").getString("bom-ref");

        Set<String> topLevelRefs = new HashSet<>();
        List<ComponentDependencies> dependencies = new ArrayList<>();
        for (JsonObject dependency : objects(sbom.getJsonArray("dependencies"))) {
            String ref = dependency.getString("ref");
            List<String> dependsOn = strings(dependency.getJsonArray("dependsOn"));
            if (ref.equals(rootRef)) {
                topLevelRefs.addAll(dependsOn);
            } else if (!dependsOn.isEmpty()) {
                dependencies.add(ComponentDependencies.of(ref, dependsOn));
            }
        }

        SbomContribution.Builder contribution = SbomContribution.builder();
        for (JsonObject component : objects(sbom.getJsonArray("components"))) {
            String bomRef = component.getString("bom-ref");
            String bundledNote = "Bundled in " + bundledIn;
            JsonObject pedigree = component.getJsonObject("pedigree");
            String notes = pedigree != null && pedigree.containsKey("notes")
                    ? bundledNote + ". " + pedigree.getString("notes")
                    : bundledNote;
            ComponentDescriptor.Builder descriptor = ComponentDescriptor.builder()
                    .setPurl(Purl.parse(component.getString("purl")))
                    // the name may differ from the purl, e.g. jquery.keypad is pkg:github/kbwood/keypad
                    .setName(component.getString("name"))
                    .setBomRef(bomRef)
                    .setScope(ComponentDescriptor.SCOPE_RUNTIME)
                    .setTopLevel(topLevelRefs.contains(bomRef))
                    .setPedigree(notes);
            for (JsonObject license : objects(component.getJsonArray("licenses"))) {
                license(license).ifPresent(descriptor::addLicense);
            }
            contribution.addComponent(descriptor.build());
        }
        dependencies.forEach(contribution::addDependency);
        return contribution.build();
    }

    private static Optional<LicenseInfo> license(JsonObject choice) {
        if (choice.containsKey("expression")) {
            return Optional.of(new LicenseInfo(choice.getString("expression")));
        }
        JsonObject license = choice.getJsonObject("license");
        if (license == null) {
            return Optional.empty();
        }
        String name = license.getString("id", license.getString("name", null));
        return name == null ? Optional.empty() : Optional.of(new LicenseInfo(name, license.getString("url", null)));
    }

    private static List<JsonObject> objects(JsonArray array) {
        return array == null ? List.of() : array.getValuesAs(JsonObject.class);
    }

    private static List<String> strings(JsonArray array) {
        if (array == null) {
            return List.of();
        }
        List<String> strings = new ArrayList<>(array.size());
        for (JsonValue value : array) {
            strings.add(((JsonString) value).getString());
        }
        return strings;
    }
}
