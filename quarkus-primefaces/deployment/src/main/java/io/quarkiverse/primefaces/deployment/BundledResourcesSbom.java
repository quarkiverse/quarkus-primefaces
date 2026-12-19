package io.quarkiverse.primefaces.deployment;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
 * Reads the CycloneDX SBOMs that libraries ship for the third-party code bundled into their jars, e.g. the JavaScript
 * and CSS libraries PrimeFaces bundles into {@code META-INF/resources}, and converts them into one
 * {@link SbomContribution} for the SBOM of the application.
 * <p>
 * The Maven dependency graph only knows the jars themselves, so without this the bundled libraries are invisible to
 * vulnerability scanners and license reviews of the application.
 * <p>
 * The direct dependencies of a bundling library (the {@code dependsOn} of its {@code metadata.component}) become
 * top-level components of the application. They are not linked to the Maven component of the library, because a
 * contributed dependency entry for that component would replace the one of the Quarkus core contribution.
 * <p>
 * A component bundled into several jars (e.g. {@code uuid} in PrimeFaces and PrimeFaces Extensions) is listed once,
 * with a pedigree note for each jar: all SBOMs must therefore be read through {@link #merge(List)} into a single
 * contribution, see {@link BundledResourcesSbomBuildItem}.
 */
public final class BundledResourcesSbom {

    private static final Logger LOG = Logger.getLogger(BundledResourcesSbom.class);

    /** CycloneDX hash algorithms usable as SRI integrity, strongest first. */
    private static final Map<String, String> SRI_ALGORITHMS = new LinkedHashMap<>();

    static {
        SRI_ALGORITHMS.put("SHA-512", "sha512");
        SRI_ALGORITHMS.put("SHA-384", "sha384");
        SRI_ALGORITHMS.put("SHA-256", "sha256");
        SRI_ALGORITHMS.put("SHA-1", "sha1");
    }

    private BundledResourcesSbom() {
    }

    /**
     * Reads the SBOMs of all the given items and merges them into one contribution.
     *
     * @param model the application model
     * @param items the SBOMs of bundled resources declared by the extensions
     * @return the contribution, empty if none of the dependencies is part of the application or contains its SBOM
     */
    public static Optional<SbomContribution> read(ApplicationModel model, List<BundledResourcesSbomBuildItem> items) {
        List<SbomContribution> contributions = new ArrayList<>();
        for (BundledResourcesSbomBuildItem item : items) {
            read(model, item.getGroupId(), item.getArtifactId(), item.getResource()).ifPresent(contributions::add);
        }
        return contributions.isEmpty() ? Optional.empty() : Optional.of(merge(contributions));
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
    static Optional<SbomContribution> read(ApplicationModel model, String groupId, String artifactId, String resource) {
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
            integrity(component.getJsonArray("hashes")).ifPresent(descriptor::setIntegrity);
            for (JsonObject license : objects(component.getJsonArray("licenses"))) {
                license(license).ifPresent(descriptor::addLicense);
            }
            contribution.addComponent(descriptor.build());
        }
        dependencies.forEach(contribution::addDependency);
        return contribution.build();
    }

    /**
     * Merges contributions, so that a component bundled into several jars is listed once: the first one is kept, it is
     * top-level if it is in any of the jars, and its pedigree notes name each jar. The dependencies of a component are
     * the union of its dependencies in each jar.
     *
     * @param contributions the contributions of each jar
     * @return one contribution without duplicate components
     */
    static SbomContribution merge(List<SbomContribution> contributions) {
        Map<String, ComponentDescriptor> components = new LinkedHashMap<>();
        Map<String, Set<String>> dependencies = new LinkedHashMap<>();
        for (SbomContribution contribution : contributions) {
            for (ComponentDescriptor component : contribution.components()) {
                components.merge(component.getBomRef(), component, (first, other) -> {
                    ComponentDescriptor.Builder builder = new ComponentDescriptor.Builder(first)
                            .setTopLevel(first.isTopLevel() || other.isTopLevel())
                            .setPedigree(first.getPedigree() + "; " + other.getPedigree());
                    if (first.getIntegrity() == null) {
                        builder.setIntegrity(other.getIntegrity());
                    }
                    if (first.getLicenses().isEmpty()) {
                        builder.setLicenses(other.getLicenses());
                    }
                    return builder.build();
                });
            }
            for (ComponentDependencies dependency : contribution.dependencies()) {
                dependencies.computeIfAbsent(dependency.getBomRef(), ref -> new LinkedHashSet<>())
                        .addAll(dependency.getDependsOn());
            }
        }
        SbomContribution.Builder merged = SbomContribution.builder();
        components.values().forEach(merged::addComponent);
        dependencies.forEach((ref, dependsOn) -> merged.addDependency(ComponentDependencies.of(ref, dependsOn)));
        return merged.build();
    }

    /**
     * @param hashes the CycloneDX hashes of a component (hex encoded)
     * @return the strongest hash as SRI integrity, e.g. {@code sha512-<base64>}
     */
    private static Optional<String> integrity(JsonArray hashes) {
        List<JsonObject> all = objects(hashes);
        for (Map.Entry<String, String> algorithm : SRI_ALGORITHMS.entrySet()) {
            for (JsonObject hash : all) {
                if (algorithm.getKey().equals(hash.getString("alg", null))) {
                    byte[] bytes = HexFormat.of().parseHex(hash.getString("content"));
                    return Optional.of(algorithm.getValue() + "-" + Base64.getEncoder().encodeToString(bytes));
                }
            }
        }
        return Optional.empty();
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
