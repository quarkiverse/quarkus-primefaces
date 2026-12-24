package io.quarkiverse.primefaces.deployment;

import io.quarkus.builder.item.MultiBuildItem;

/**
 * Declares a CycloneDX SBOM that a dependency ships for the third-party code bundled into its jar, e.g.
 * {@code META-INF/sbom/primefaces-frontend.cdx.json} of PrimeFaces. The components of all declared SBOMs are added to
 * the SBOM of the application as one contribution, without duplicates, see {@link BundledResourcesSbom}.
 * <p>
 * Nothing is added if the dependency is not part of the application or does not contain the file (e.g. an older
 * version).
 */
public final class BundledResourcesSbomBuildItem extends MultiBuildItem {

    private final String groupId;
    private final String artifactId;
    private final String resource;

    /**
     * @param groupId group id of the library bundling the code
     * @param artifactId artifact id of the library bundling the code
     * @param resource path of the CycloneDX JSON file in the jar
     */
    public BundledResourcesSbomBuildItem(String groupId, String artifactId, String resource) {
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.resource = resource;
    }

    public String getGroupId() {
        return groupId;
    }

    public String getArtifactId() {
        return artifactId;
    }

    public String getResource() {
        return resource;
    }
}
