package net.microfalx.argus.report;

import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.microfalx.lang.IdGenerator;
import net.microfalx.lang.Identifiable;
import net.microfalx.lang.Nameable;
import net.microfalx.lang.Timestampable;
import net.microfalx.resource.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.Supplier;

import static java.util.Collections.unmodifiableCollection;
import static net.microfalx.argus.report.ReportHelper.METRICS_RENDER;
import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.ArgumentUtils.requireNotEmpty;
import static net.microfalx.lang.ExceptionUtils.getRootCauseDescription;
import static net.microfalx.lang.ExceptionUtils.rethrowException;
import static net.microfalx.lang.StringUtils.isNotEmpty;

/**
 * Holds the system report.
 */
@SuppressWarnings("LombokGetterMayBeUsed")
@Slf4j
public class Report implements Nameable {

    private final ReportService reportService;

    private String name = "System Report";
    private ZonedDateTime startTime = ZonedDateTime.now().minusHours(24);
    private ZonedDateTime endTime = ZonedDateTime.now();
    private boolean failOnError;
    private boolean offline = true;
    private boolean dynamic = true;
    private boolean secure;
    private boolean email;
    private String fragment;
    private Theme theme = Theme.LIGHT;
    private Navigation navigation = new Navigation(Theme.DARK);
    private volatile Metadata metadata;
    private volatile Content content;
    private final List<Fragment> fragments = new ArrayList<>();
    private final Map<String, Object> attributes = new HashMap<>();
    private final Map<String, Object> variables = new HashMap<>();

    private static final ThreadLocal<Report> CURRENT_REPORT = new ThreadLocal<>();

    public static Report current() {
        Report report = CURRENT_REPORT.get();
        if (report == null) {
            throw new IllegalStateException("A report instance is not available in thread "
                    + Thread.currentThread().getName());
        }
        return report;
    }

    Report(ReportService reportService) {
        requireNonNull(reportService);
        this.reportService = reportService;
    }

    @Override
    public String getName() {
        return name;
    }

    /**
     * Changes the name of the report
     *
     * @param name the new name
     * @return self
     */
    public Report setName(String name) {
        requireNonNull(name);
        this.name = name;
        return this;
    }

    /**
     * Returns a collection of exceptions encountered during report generation.
     *
     * @return a non-null instance
     */
    public Collection<Fragment> getFragments() {
        return unmodifiableCollection(fragments);
    }

    /**
     * Changes whether the report build should fail due to an error in one of the fragments.
     *
     * @param failOnError <code>true</code> to fail the report on
     */
    public Report setFailOnError(boolean failOnError) {
        this.failOnError = failOnError;
        return this;
    }

    /**
     * Returns the start time.
     *
     * @return a non-null instance
     */
    public ZonedDateTime getStartTime() {
        return startTime;
    }

    /**
     * Changes the start time.
     *
     * @param startTime a new start time
     * @return self
     */
    public Report setStartTime(ZonedDateTime startTime) {
        requireNotEmpty(startTime);
        this.startTime = startTime;
        return this;
    }

    /**
     * Returns the report end time.
     *
     * @return a non-null instance
     */
    public ZonedDateTime getEndTime() {
        return endTime;
    }

    /**
     * Changes the report end time.
     *
     * @param endTime the end time
     * @return self
     */
    public Report setEndTime(ZonedDateTime endTime) {
        requireNotEmpty(startTime);
        this.endTime = endTime;
        return this;
    }

    /**
     * Returns the report time interval.
     *
     * @return a non-null instance
     */
    public Duration getInterval() {
        return Duration.between(startTime, endTime);
    }

    /**
     * Returns whether the report is generated, and it should be viewed offline (outside the application).
     * <p>
     * This does not mean that the report does not need internet access, just that it should be self-contained.
     * <p>
     * By default, reports are offline.
     *
     * @return {@code true} if the report is offline, {@code false} otherwise
     */
    public boolean isOffline() {
        return offline;
    }

    /**
     * Changes the offline status of the report.
     *
     * @param offline @code true} to generate an offline report, {@code false} otherwise
     */
    public Report setOffline(boolean offline) {
        this.offline = offline;
        return this;
    }

    /**
     * Returns whether the report has dynamic content (charts, etc), which requires code execution
     * to be available (JavaScript).
     *
     * @return {@code true} if the report is dynamic, {@code false} otherwise
     */
    public boolean isDynamic() {
        return dynamic;
    }

    /**
     * Changes whether the report has dynamic content (charts, etc), which requires code execution
     * to be available (JavaScript).
     *
     * @param dynamic {@code true} to generate a dynamic report, {@code false} otherwise
     * @return self
     */
    public Report setDynamic(boolean dynamic) {
        this.dynamic = dynamic;
        return this;
    }

    /**
     * Returns whether the report should be secure (critical information hidden)
     *
     * @return {@code true} if secure, {@code false} otherwise
     */
    public boolean isSecure() {
        return secure;
    }

    /**
     * Changes the secure flag.
     *
     * @param secure the new value for the flag
     * @return self
     */
    public Report setSecure(boolean secure) {
        this.secure = secure;
        return this;
    }

    /**
     * Returns the theme of the report.
     *
     * @return a non-null instance
     */
    public Theme getTheme() {
        return theme;
    }

    /**
     * Changes the theme of the report.
     *
     * @param theme the new theme
     * @return self
     */
    public Report setTheme(Theme theme) {
        requireNonNull(theme);
        this.theme = theme;
        return this;
    }

    /**
     * Returns the navigation options.
     *
     * @return a non-null instance
     */
    public Navigation getNavigation() {
        return navigation;
    }

    /**
     * Returns the metadata of the report, available after the report was sent out (and stored).
     *
     * @return the metadata, empty if the report was not sent or it could not be stored
     */
    public Optional<Metadata> getMetadata() {
        return Optional.ofNullable(metadata);
    }

    /**
     * Returns the content of the report, available after the report was sent out (and stored).
     *
     * @return the content, empty if the report was not sent or it could not be stored
     */
    public Optional<Content> getContent() {
        return Optional.ofNullable(content);
    }

    /**
     * Changes the metadata and the content of the report, after the report was sent out (and stored).
     *
     * @param metadata the metadata
     * @param content  the content
     * @return self
     */
    Report setStored(Metadata metadata, Content content) {
        requireNonNull(metadata);
        requireNonNull(content);
        this.metadata = metadata;
        this.content = content;
        return this;
    }

    /**
     * Changes the navigation options.
     *
     * @param navigation the new options
     * @return self
     */
    public Report setNavigation(Navigation navigation) {
        requireNonNull(navigation);
        requireNonNull(navigation.getTheme());
        if (theme == Theme.DARK) {
            // if the theme is dark, the navigation theme should be dark as well
            navigation = new Navigation(Theme.DARK, navigation.isCollapsed(), navigation.getWidth());
        }
        this.navigation = navigation;
        return this;
    }

    /**
     * Changes the theme for the (left) navigation (tabs, etc).
     *
     * @param theme the new theme
     * @return self
     */
    public Report setNavigationTheme(Theme theme) {
        requireNonNull(theme);
        Navigation newNavigation = new Navigation(theme)
                .withCollapsed(navigation.isCollapsed()).withWidth(navigation.getWidth());
        return setNavigation(newNavigation);
    }

    /**
     * Returns the fragment identifier to be rendered instead of rendering all fragments.
     *
     * @return the fragment identifier, null to render all fragments
     */
    public Optional<String> getFragment() {
        return Optional.ofNullable(fragment);
    }

    /**
     * Sets the fragment identifier to be rendered instead of rendering all fragments.
     *
     * @param fragment the fragment identifier, null to render all fragments
     * @return self
     */
    public Report setFragment(String fragment) {
        this.fragment = fragment;
        return this;
    }

    /**
     * Returns whether the report has navigation (multiple fragments).
     *
     * @return {@code true} if the report has navigation, {@code false} otherwise
     */
    public boolean hasNavigation() {
        return this.fragment == null;
    }

    /**
     * Returns a cached attribute.
     *
     * @param name                 the name of the attribute
     * @param defaultValueSupplier the supplier for the default value
     * @param <A>                  the type of the attribute
     * @return the attribute value
     */
    @SuppressWarnings("unchecked")
    public <A> A getAttribute(String name, Supplier<A> defaultValueSupplier) {
        requireNotEmpty(name);
        requireNonNull(defaultValueSupplier);
        return (A) attributes.computeIfAbsent(name, s -> defaultValueSupplier.get());
    }

    /**
     * Sets an attribute.
     *
     * @param name  the name of the attribute
     * @param value the value of the attribute
     */
    public Report setAttribute(String name, Object value) {
        requireNotEmpty(name);
        attributes.put(name, value);
        return this;
    }

    /**
     * Sets a variable for the template engine.
     * <p>
     * This method can be used to tweak the reporting template by adding custom variables
     * to the template engine.
     *
     * @param name  the name of the attribute
     * @param value the value of the attribute
     */
    public Report setVariable(String name, Object value) {
        requireNotEmpty(name);
        variables.put(name, value);
        return this;
    }

    /**
     * Returns whether the email would be rendered to be sent by email.
     *
     * @return {@code true} if the report is to be sent by email, {@code false} otherwise
     */
    public boolean isEmail() {
        return email;
    }

    /**
     * Changes whether the report would be rendered to be sent by email.
     *
     * @param email {@code true} if the report is to be sent by email, {@code false} otherwise
     */
    public Report setEmail(boolean email) {
        this.email = email;
        return this;
    }

    /**
     * Renders the report.
     *
     * @param resource the resource
     * @throws IOException if an I/O error occurs
     */
    public void render(Resource resource) throws IOException {
        requireNonNull(resource);
        CURRENT_REPORT.set(this);
        METRICS_RENDER.time("Report Fragments", (t) -> {
            buildFragments();
        });
        METRICS_RENDER.time("Report", (t) -> {
            try {
                Template template = reportService.createTemplate("report", this);
                updateTemplate(template);
                template.render(resource);
            } catch (IOException e) {
                rethrowException(e);
            }
        });

    }

    /**
     * Cleanups temporary resources associated with the report
     */
    public void cleanup() {
        for (Fragment fragment : fragments) {
            if (fragment.getResource() != null) {
                fragment.cleanup();
            }
        }
    }

    void registerFragment(Fragment fragment) {
        requireNonNull(fragment);
        fragments.add(fragment);
        fragments.sort(Comparator.comparing(Fragment::getOrder));
    }

    private void buildFragments() {
        for (Fragment fragment : fragments) {
            if (!fragment.isVisible()) continue;
            if (this.fragment != null && !this.fragment.equals(fragment.getId())) continue;
            Resource temporary = Resource.temporary("support_report_" + fragment.getId() + "_", ".html");
            try {
                METRICS_RENDER.time(fragment.getName(), (t) -> fragment.render(this, temporary));
            } catch (Exception e) {
                if (failOnError) rethrowException(e);
            }
        }
    }

    private void updateTemplate(Template template) {
        variables.forEach(template::addVariable);
        template.addVariable("report", this);
        template.addVariable("reportFragment", this.fragment);
        template.addVariable("singleFragment", isNotEmpty(this.fragment));
        template.addVariable("helper", new ReportHelper(this));
        template.addVariable("dynamic", isDynamic());
        template.addVariable("theme", getTheme().name().toLowerCase());
        template.addVariable("navTheme", getNavigation().getTheme().name().toLowerCase());
        template.addVariable("navCollapsed", getNavigation().isCollapsed());
        template.addVariable("navWidth", getNavigation().getWidth() + "rem");
        template.addVariable("fragments", getVisibleFragments());
        updateTemplateResources(template);
        updateCodeFragments(template);
    }

    private void updateTemplateResources(Template template) {
        boolean useCdn = isOffline();
        template.addVariable("useCdn", useCdn);
        if (useCdn) return;
        template.addVariable("css", getResources("css/bootstrap/tabler.css"));
        template.addVariable("js", getResources("js/bootstrap/tabler.js"));
    }

    private void updateCodeFragments(Template template) {
        List<String> fragmentTemplates = getVisibleFragments().stream().map(Fragment::getTemplate).toList();
        template.addVariable("fragmentTemplates", fragmentTemplates);
    }

    private Collection<Fragment> getVisibleFragments() {
        return fragments.stream().filter(Fragment::isVisible).toList();
    }

    private String getResources(String... resources) {
        StringBuilder builder = new StringBuilder();
        builder.append("\n");
        for (String resource : resources) {
            Resource classPathResource = ClassPathResource.file(resource);
            boolean exists = ResourceUtils.exists(classPathResource);
            if (!builder.isEmpty()) builder.append("\n\n");
            builder.append("/* ").append(resource);
            if (!exists) {
                builder.append(" (not found)");
                LOGGER.warn("Resource '{}' not found", resource);
            }
            builder.append(" */\n\n");
            if (exists) {
                try {
                    builder.append(classPathResource.loadAsString());
                } catch (IOException e) {
                    LOGGER.warn("Failed to load resource '{}', root cause: {}", resource, getRootCauseDescription(e));
                }
            }
        }
        return builder.toString();
    }

    @Getter
    @RequiredArgsConstructor
    @AllArgsConstructor
    @ToString
    public static class Navigation {

        private final Theme theme;
        @With
        private boolean collapsed;
        @With
        private int width = 12;
    }

    public enum Theme {
        LIGHT,
        DARK
    }

    /**
     * Describes a report which was sent out, without its content.
     * <p>
     * The metadata is immutable; use the {@code withXXX} methods to derive a changed copy. The content (the HTML of the
     * summary and full report) and the archive (the encrypted zip, or the full report when no password is configured)
     * are stored separately and referenced by {@link #getContentId()} and {@link #getArchiveId()}. They are only
     * loaded on request, with {@link ReportService#getContent(String)} and {@link ReportService#getArchive(String)}.
     */
    @Getter
    @With
    @AllArgsConstructor
    @ToString
    public static class Metadata implements Identifiable<String>, Nameable, Timestampable<LocalDateTime> {

        /**
         * The (unique) identifier of the report.
         */
        private final String id;

        /**
         * The name of the report (the subject used when the report was sent).
         */
        private final String name;

        /**
         * The time when the report was sent.
         */
        private final LocalDateTime createdAt;

        /**
         * The size of the summary report (HTML), in bytes.
         */
        private final long summarySize;

        /**
         * The size of the full report (HTML), in bytes.
         */
        private final long contentSize;

        /**
         * The identifier of the content (the summary and the full report), null if no content is available.
         */
        private final String contentId;

        /**
         * The identifier of the archive (the encrypted zip) attached to the report, null if no archive is available.
         */
        private final String archiveId;

        /**
         * Creates the metadata of a new report, with a new identifier and the current time as creation time.
         *
         * @param name the name of the report
         * @return a non-null instance
         */
        public static Metadata create(String name) {
            requireNonNull(name);
            return new Metadata(IdGenerator.get().nextAsString(), name, LocalDateTime.now(), 0, 0, null, null);
        }

        /**
         * Used by serialization (Kryo) only; the state is restored from the serialized data.
         */
        public Metadata() {
            this(null, null, null, 0, 0, null, null);
        }

        /**
         * Returns a copy which references the given content and carries its sizes.
         *
         * @param content the content
         * @return a new instance
         */
        public Metadata withContent(Content content) {
            requireNonNull(content);
            return withContentId(content.getId()).withSummarySize(getSize(content.getSummary()))
                    .withContentSize(getSize(content.getContent()));
        }

        /**
         * Returns whether the content is available for this report.
         *
         * @return {@code true} if the content is available, {@code false} otherwise
         */
        public boolean hasContent() {
            return isNotEmpty(contentId);
        }

        /**
         * Returns whether an archive is available for this report.
         *
         * @return {@code true} if an archive is available, {@code false} otherwise
         */
        public boolean hasArchive() {
            return isNotEmpty(archiveId);
        }

        private static long getSize(String text) {
            return text != null ? text.getBytes(StandardCharsets.UTF_8).length : 0;
        }
    }

    /**
     * Holds the content (the HTML of the summary and full report) of a report which was sent out.
     * <p>
     * The content is immutable; use the {@code withXXX} methods to derive a changed copy. The content is stored
     * separately from {@link Metadata}, it is only looked up by identifier.
     */
    @Getter
    @With
    @AllArgsConstructor
    @ToString
    public static class Content implements Identifiable<String> {

        /**
         * The (unique) identifier of the report content.
         */
        private final String id;

        /**
         * The summary report (HTML), the one sent in the body of the message.
         */
        @ToString.Exclude
        private final String summary;

        /**
         * The full report (HTML).
         */
        @ToString.Exclude
        private final String content;

        /**
         * Creates a new report content, with a new identifier.
         *
         * @param summary the summary report (HTML)
         * @param content the full report (HTML)
         * @return a non-null instance
         */
        public static Content create(String summary, String content) {
            return new Content(IdGenerator.get().nextAsString(), summary, content);
        }

        /**
         * Used by serialization (Kryo) only; the state is restored from the serialized data.
         */
        public Content() {
            this(null, null, null);
        }

        /**
         * Returns the summary report as a resource.
         *
         * @return a non-null instance
         */
        public Resource getSummaryResource() {
            return Resource.text(summary != null ? summary : "").withMimeType(MimeType.TEXT_HTML);
        }

        /**
         * Returns the full report as a resource.
         *
         * @return a non-null instance
         */
        public Resource getContentResource() {
            return Resource.text(content != null ? content : "").withMimeType(MimeType.TEXT_HTML);
        }
    }

    /**
     * Holds the archive (encrypted zip) of a report which was sent out.
     * <p>
     * The archive is stored separately from {@link Metadata}, it is only looked up by identifier.
     */
    @Getter
    @ToString
    static class Archive implements Identifiable<String> {

        private final String id;
        private final String fileName;
        private final String mimeType;
        @ToString.Exclude
        private final byte[] data;

        /**
         * Used by serialization (Kryo) only; the state is restored from the serialized data.
         */
        Archive() {
            this(null, null, null, null);
        }

        Archive(String id, String fileName, String mimeType, byte[] data) {
            this.id = id;
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.data = data;
        }

        /**
         * Returns the archive as a resource.
         *
         * @return a non-null instance
         */
        Resource toResource() {
            byte[] content = data != null ? data : new byte[0];
            Resource resource = isNotEmpty(fileName) ? MemoryResource.create(content, fileName) : Resource.bytes(content);
            if (isNotEmpty(mimeType)) resource = resource.withMimeType(mimeType);
            return resource;
        }
    }

}
