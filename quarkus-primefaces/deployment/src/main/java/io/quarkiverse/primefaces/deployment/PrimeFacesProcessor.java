package io.quarkiverse.primefaces.deployment;

import java.util.ArrayList;
import java.util.List;

import org.primefaces.util.Constants;
import org.primefaces.util.PropertyDescriptorResolver;

import io.quarkus.arc.deployment.KnownCompatibleBeanArchiveBuildItem;
import io.quarkus.bootstrap.classloading.QuarkusClassLoader;
import io.quarkus.deployment.IsProduction;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.AdditionalApplicationArchiveMarkerBuildItem;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.IndexDependencyBuildItem;
import io.quarkus.deployment.builditem.NativeImageFeatureBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourceBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourceBundleBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourcePatternsBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;
import io.quarkus.deployment.pkg.builditem.CurateOutcomeBuildItem;
import io.quarkus.deployment.pkg.builditem.UberJarMergedResourceBuildItem;
import io.quarkus.deployment.sbom.SbomContributionBuildItem;
import io.quarkus.primefaces.runtime.PrimeFacesFeature;

class PrimeFacesProcessor extends AbstractJandexProcessor {

    private static final String FEATURE = "primefaces";

    /**
     * CycloneDX SBOM of the JavaScript and CSS libraries bundled into the PrimeFaces jar (since PrimeFaces 17.0.0-M3).
     */
    static final String FRONTEND_SBOM = "META-INF/sbom/primefaces-frontend.cdx.json";

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    @BuildStep
    NativeImageFeatureBuildItem nativeImageFeature() {
        return new NativeImageFeatureBuildItem(PrimeFacesFeature.class);
    }

    @BuildStep
    void indexTransitiveDependencies(BuildProducer<IndexDependencyBuildItem> index) {
        index.produce(new IndexDependencyBuildItem("com.googlecode.owasp-java-html-sanitizer", "owasp-java-html-sanitizer"));
        index.produce(new IndexDependencyBuildItem("org.primefaces", "primefaces"));
        index.produce(new IndexDependencyBuildItem("software.xdev", "chartjs-java-model"));
        index.produce(new IndexDependencyBuildItem("com.apptasticsoftware", "rssreader"));
        index.produce(new IndexDependencyBuildItem("com.googlecode.libphonenumber", "libphonenumber"));
    }

    /**
     * Declares the SBOM of the JavaScript and CSS libraries bundled into the PrimeFaces jar (jQuery, Chart.js,
     * FullCalendar etc.).
     */
    @BuildStep
    BundledResourcesSbomBuildItem sbomPrimeFaces() {
        return new BundledResourcesSbomBuildItem("org.primefaces", "primefaces", FRONTEND_SBOM);
    }

    /**
     * Adds the libraries bundled into the jars of PrimeFaces (and of extensions such as PrimeFaces Extensions) to the
     * SBOM of the application, see <a href="https://quarkus.io/guides/cyclonedx">CycloneDX SBOM</a>. One contribution
     * for all jars, so that a library bundled into several jars is listed once.
     */
    @BuildStep
    void sbomBundledResources(CurateOutcomeBuildItem curateOutcome, List<BundledResourcesSbomBuildItem> bundled,
            BuildProducer<SbomContributionBuildItem> sbom) {
        BundledResourcesSbom.read(curateOutcome.getApplicationModel(), bundled)
                .map(SbomContributionBuildItem::new)
                .ifPresent(sbom::produce);
    }

    @BuildStep
    void produceApplicationArchiveMarker(
            BuildProducer<AdditionalApplicationArchiveMarkerBuildItem> additionalArchiveMarkers) {
        additionalArchiveMarkers.produce(new AdditionalApplicationArchiveMarkerBuildItem("org/primefaces/component"));
    }

    @BuildStep
    void produceKnownCompatible(BuildProducer<KnownCompatibleBeanArchiveBuildItem> knownCompatibleProducer) {
        // bean discovery mode in beans.xml
        knownCompatibleProducer.produce(KnownCompatibleBeanArchiveBuildItem.builder("org.primefaces", "primefaces")
                .addReason(KnownCompatibleBeanArchiveBuildItem.Reason.BEANS_XML_ALL).build());
    }

    /**
     * Produces `UberJarMergedResourceBuildItem`s for each specified service file to be included in the Uber JAR.
     * <p>
     * This build step is only executed in "normal" mode and registers each of the listed services in
     * the `META-INF/services` directory.
     *
     * @param producer The build item producer for creating `UberJarMergedResourceBuildItem` instances.
     */
    @BuildStep(onlyIf = IsProduction.class)
    void uberJarServiceLoaders(BuildProducer<UberJarMergedResourceBuildItem> producer) {
        List<String> serviceFiles = List.of(
                "services/org.primefaces.component.fileupload.FileUploadDecoder",
                "services/org.primefaces.util.PropertyDescriptorResolver",
                "services/org.primefaces.virusscan.VirusScanner",
                "maven/org.json/json/pom.properties",
                "maven/org.json/json/pom.xml",
                "maven/org.jctools/jctools-core/pom.properties",
                "maven/org.jctools/jctools-core/pom.xml");

        for (String serviceFile : serviceFiles) {
            producer.produce(new UberJarMergedResourceBuildItem("META-INF/" + serviceFile));
        }
    }

    @BuildStep
    NativeImageResourcePatternsBuildItem libPhoneNumberResources() {
        // InputPhone validation metadata
        return NativeImageResourcePatternsBuildItem.builder().includeGlob("com/google/i18n/phonenumbers/data/**").build();
    }

    @BuildStep
    void substrateResourceBuildItems(BuildProducer<NativeImageResourceBuildItem> nativeImageResourceProducer,
            BuildProducer<NativeImageResourceBundleBuildItem> resourceBundleBuildItem) {
        nativeImageResourceProducer.produce(new NativeImageResourceBuildItem(
                "META-INF/maven/org.primefaces/primefaces/pom.properties",
                "META-INF/primefaces.taglib.xml",
                "META-INF/primefaces.urn.taglib.xml",
                "META-INF/faces-config.xml",
                "META-INF/web-fragment.xml",
                "META-INF/web.xml",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE.txt",
                "META-INF/services/org.primefaces.component.fileupload.FileUploadDecoder",
                "META-INF/services/org.primefaces.util.PropertyDescriptorResolver",
                "META-INF/services/org.primefaces.virusscan.VirusScanner"));

        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_cs"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_de"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_el"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_en"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_es"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_fa"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_fr"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_hi"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_hr"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_in"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_it"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_ja"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_ka"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_ko"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_lt"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_lv"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_nl"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_no"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_pl"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_pt"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_ro"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_ru"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_sk"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_sv"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_tr"));
        resourceBundleBuildItem.produce(new NativeImageResourceBundleBuildItem("org.primefaces.Messages_zh"));
    }

    @BuildStep
    void registerForReflection(BuildProducer<ReflectiveClassBuildItem> reflectiveClass,
            CombinedIndexBuildItem combinedIndex) {
        // All utilities
        final List<String> classNames = new ArrayList<>(List.of(
                org.primefaces.component.api.IterationStatus.class.getName(),
                org.primefaces.context.PrimeRequestContext.class.getName(),
                org.primefaces.expression.SearchExpressionUtils.class.getName(),
                org.primefaces.clientwindow.PrimeClientWindowUtils.class.getName(),
                org.primefaces.renderkit.RendererUtils.class.getName(),
                org.primefaces.seo.JsonLD.class.getName(),
                Constants.class.getName(),
                org.primefaces.util.AgentUtils.class.getName(),
                org.primefaces.util.BeanUtils.class.getName(),
                org.primefaces.util.CalendarUtils.class.getName(),
                org.primefaces.util.ComponentTraversalUtils.class.getName(),
                org.primefaces.util.ComponentUtils.class.getName(),
                org.primefaces.util.CompositeUtils.class.getName(),
                org.primefaces.util.DynamicContentSrcBuilder.class.getName(),
                org.primefaces.util.ELUtils.class.getName(),
                org.primefaces.util.EscapeUtils.class.getName(),
                org.primefaces.util.FacetUtils.class.getName(),
                org.primefaces.util.FileUploadUtils.class.getName(),
                org.primefaces.util.GridLayoutUtils.class.getName(),
                org.primefaces.util.HtmlSanitizer.class.getName(),
                org.primefaces.util.IOUtils.class.getName(),
                org.primefaces.util.LangUtils.class.getName(),
                org.primefaces.util.LocaleUtils.class.getName(),
                org.primefaces.util.MessageFactory.class.getName(),
                org.primefaces.util.ResourceUtils.class.getName(),
                org.primefaces.util.SecurityUtils.class.getName(),
                PropertyDescriptorResolver.DefaultResolver.class.getName()));

        // components that need special treatment
        classNames.add(org.primefaces.component.fileupload.NativeFileUploadDecoder.class.getName());
        classNames.add(org.primefaces.application.exceptionhandler.ExceptionInfo.class.getName());
        classNames.add(org.primefaces.component.organigram.OrganigramHelper.class.getName());
        classNames.addAll(collectImplementors(combinedIndex, PropertyDescriptorResolver.class.getName()));

        // Exporters
        classNames.addAll(collectImplementors(combinedIndex, org.primefaces.component.export.Exporter.class.getName()));
        classNames.addAll(collectImplementors(combinedIndex, org.primefaces.component.export.ExporterOptions.class.getName()));

        // method reflection
        reflectiveClass.produce(
                ReflectiveClassBuildItem.builder(classNames.toArray(new String[0])).methods().fields().build());

        // neither
        reflectiveClass.produce(
                ReflectiveClassBuildItem.builder(org.primefaces.config.PrimeEnvironment.class.getName()).build());
    }

    /**
     * JPALazyDataModel resolves {@code EntityManager#createQuery} reflectively so it works with Jakarta Persistence
     * 3.x ({@code createQuery(CriteriaQuery)}) and 4.0 ({@code createQuery(CriteriaSelect)}, declared on
     * {@code EntityHandler}). Register whichever of these types are present so the lookup works in native mode.
     *
     * @see <a href="https://github.com/quarkiverse/quarkus-primefaces/issues/546">#546</a>
     */
    @BuildStep
    void registerJpaLazyDataModelReflection(BuildProducer<ReflectiveClassBuildItem> reflectiveClass) {
        final List<String> classNames = new ArrayList<>();
        for (String className : List.of("jakarta.persistence.EntityManager", "jakarta.persistence.EntityHandler")) {
            if (QuarkusClassLoader.isClassPresentAtRuntime(className)) {
                classNames.add(className);
            }
        }
        if (!classNames.isEmpty()) {
            reflectiveClass.produce(
                    ReflectiveClassBuildItem.builder(classNames.toArray(new String[0])).methods().build());
        }
    }

    @BuildStep
    void registerForSerialization(BuildProducer<ReflectiveClassBuildItem> reflectiveClass,
            CombinedIndexBuildItem combinedIndex) {
        // All models
        final List<String> models = collectClassesInPackage(combinedIndex, "org.primefaces.model");
        if (!QuarkusClassLoader.isClassPresentAtRuntime("jakarta.persistence.EntityManager")) {
            // JPALazyDataModel cannot be linked by native-image when Jakarta Persistence is not on the classpath
            models.removeIf(name -> name.startsWith("org.primefaces.model.JPALazyDataModel"));
        }
        final List<String> classNames = new ArrayList<>(models);

        // Chart XDev models
        classNames.addAll(collectClassesInPackage(combinedIndex, "software.xdev.chartjs.model"));

        // PrimeFaces
        classNames.add(org.primefaces.component.api.SavedState.class.getName());
        classNames.add(org.primefaces.component.api.UITableState.class.getName());

        // serialization reflection
        reflectiveClass.produce(
                ReflectiveClassBuildItem.builder(classNames.toArray(new String[0])).methods().fields().serialization().build());
    }
}
