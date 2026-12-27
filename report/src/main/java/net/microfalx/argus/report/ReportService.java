package net.microfalx.argus.report;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import net.lingala.zip4j.io.outputstream.ZipOutputStream;
import net.lingala.zip4j.model.ZipParameters;
import net.microfalx.argus.api.Health;
import net.microfalx.argus.api.HealthService;
import net.microfalx.argus.api.Issue;
import net.microfalx.argus.api.IssueListener;
import net.microfalx.argus.api.LoggerEvent;
import net.microfalx.argus.api.LoggerListener;
import net.microfalx.argus.core.AbstractService;
import net.microfalx.argus.diagnostics.Diagnostics;
import net.microfalx.argus.diagnostics.DiagnosticsService;
import net.microfalx.lang.*;
import net.microfalx.lang.annotation.Provider;
import net.microfalx.lang.annotation.SizeOf;
import net.microfalx.resource.Resource;
import net.microfalx.service.api.Service;
import net.microfalx.store.api.Query;
import net.microfalx.store.api.Store;
import net.microfalx.store.api.StoreService;
import net.microfalx.threadpool.CronTrigger;
import net.microfalx.threadpool.IdentifiableTask;
import net.microfalx.threadpool.ThreadPool;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.cache.StandardCacheManager;
import org.thymeleaf.linkbuilder.StandardLinkBuilder;
import org.thymeleaf.standard.StandardDialect;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static java.lang.System.currentTimeMillis;
import static java.time.Duration.ofHours;
import static java.util.Collections.unmodifiableCollection;
import static java.util.concurrent.TimeUnit.MINUTES;
import static net.lingala.zip4j.model.enums.CompressionLevel.MAXIMUM;
import static net.lingala.zip4j.model.enums.CompressionMethod.DEFLATE;
import static net.lingala.zip4j.model.enums.EncryptionMethod.ZIP_STANDARD;
import static net.microfalx.argus.api.Resource.Type.SERVICE;
import static net.microfalx.argus.report.ReportHelper.METRICS;
import static net.microfalx.argus.report.Template.APPLICATION_VARIABLE;
import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.EnumUtils.toLabel;
import static net.microfalx.lang.FormatterUtils.formatDuration;
import static net.microfalx.lang.IOUtils.getBufferedOutputStream;
import static net.microfalx.lang.StringUtils.*;
import static net.microfalx.lang.TimeUtils.*;

@Slf4j
@Provider
public class ReportService extends AbstractService implements Initializable {

    private volatile ReportSettings settings = new ReportSettings();

    private final Collection<Fragment.Provider> providers = new CopyOnWriteArrayList<>();
    private final Collection<ReportingListener> listeners = new CopyOnWriteArrayList<>();
    private final Collection<Future<?>> scheduledTasks = new CopyOnWriteArrayList<>();
    private final Object lock = new Object();
    private final AtomicBoolean startReportSent = new AtomicBoolean(false);
    private final AtomicBoolean issuesReportSent = new AtomicBoolean(false);
    @SizeOf(shallow = false, deepSize = 5000)
    private volatile TemplateEngine templateEngine;
    private volatile long lastRenderingTime = TimeUtils.oneHourAgo();
    private volatile long lastIssuesUpdate = TimeUtils.oneHourAgo();
    private volatile Collection<Issue> cachedIssues = Collections.emptyList();
    private volatile Collection<Issue> cachedDailyIssues;
    private volatile Map<String, Issue> reportedIssues = new ConcurrentHashMap<>();
    private volatile Map<String, Issue> dailyReportedIssues = new ConcurrentHashMap<>();
    private volatile Store<Report.Metadata, String> metadataStore;
    private volatile Store<Report.Content, String> contentStore;
    private volatile Store<Report.Archive, String> archiveStore;

    private static final Duration STORE_RETENTION = Duration.ofDays(30);

    private static final ThreadLocal<Boolean> DAILY_REPORT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static final String DIAGNOSTICS_DIRECTORY = "diagnostics/";
    private static final String LOGS_DIRECTORY = "logs/";

    public static ReportService getInstance() {
        return Service.lookup(ReportService.class);
    }

    /**
     * Returns the settings used by this services.
     *
     * @return a non-null instance
     */
    public ReportSettings getSettings() {
        return settings;
    }

    /**
     * Changes the settings used by this service.
     *
     * @param settings the new settings
     */
    public void setSettings(ReportSettings settings) {
        requireNonNull(settings);
        this.settings = settings;
        LOGGER.info("Settings changed '{}', reload", settings);
        reload(false);
    }

    /**
     * Returns registered providers.
     *
     * @return a non-null instance
     */
    public Collection<Fragment.Provider> getProviders() {
        return unmodifiableCollection(providers);
    }

    /**
     * Returns registered listeners.
     *
     * @return a non-null instance
     */
    public Collection<ReportingListener> getListeners() {
        return unmodifiableCollection(listeners);
    }

    /**
     * Returns registered issues.
     *
     * @return a non-null instance
     */
    public Collection<Issue> getIssues() {
        updateIssuesCache();
        if (isDailyReport()) {
            synchronized (lock) {
                if (cachedDailyIssues == null) {
                    Map<String, Issue> allIssues = new HashMap<>(dailyReportedIssues);
                    cachedIssues.forEach(issue -> mergeIssue(allIssues, issue));
                    cachedDailyIssues = new ArrayList<>(allIssues.values());
                }
            }
            return unmodifiableCollection(cachedDailyIssues);
        } else {
            return unmodifiableCollection(cachedIssues);
        }
    }

    /**
     * Returns the number of issues with the given severity or higher.
     *
     * @param severity the severity
     * @return the number of issues
     */
    public int getIssueCount(Issue.Severity severity) {
        return (int) getIssues().stream().filter(issue -> issue.getSeverity().ordinal() == severity.ordinal()).mapToLong(Issue::getTotalOccurrences).sum();
    }

    /**
     * Reports an issue.
     * <p>
     * Services can call this method to report issues they detect directly. However, services can also report
     * issues using {@link ReportingListener#getIssues()}.
     *
     * @param issue the issue
     */
    public void register(Issue issue) {
        requireNonNull(issue);
        synchronized (lock) {
            mergeIssue(reportedIssues, issue);
        }
    }

    /**
     * Returns a provider by its class.
     *
     * @param providerClass the provider class
     * @return a non-null instance
     */
    @SuppressWarnings("unchecked")
    public <P extends Fragment.Provider> P getProviderByClass(Class<P> providerClass) {
        requireNonNull(providerClass);
        for (Fragment.Provider provider : providers) {
            if (provider.getClass().equals(providerClass)) {
                return (P) provider;
            }
        }
        throw new IllegalArgumentException("No provider found for class " + providerClass.getName());
    }

    /**
     * Returns the metadata of all reports sent by the service (still available in the store).
     * <p>
     * The content of the reports is not loaded, use {@link #getContent(String)}.
     *
     * @return a non-null instance
     */
    public Collection<Report.Metadata> getReports() {
        return getMetadataStore().list(Query.<Report.Metadata>builder().build());
    }

    /**
     * Returns the metadata of all reports sent by the service between the specified start and end date.
     * <p>
     * The content of the reports is not loaded, use {@link #getContent(String)}.
     *
     * @param start the start date
     * @param end   the end date
     * @return a non-null instance
     */
    public Collection<Report.Metadata> getReports(LocalDateTime start, LocalDateTime end) {
        requireNonNull(start);
        requireNonNull(end);
        return getMetadataStore().list(Query.<Report.Metadata>builder().start(start).end(end).build());
    }

    /**
     * Returns the metadata of a report sent by the service.
     *
     * @param id the identifier of the report
     * @return the metadata, empty if the report does not exist (anymore)
     */
    public Optional<Report.Metadata> getReport(String id) {
        requireNonNull(id);
        return Optional.ofNullable(getMetadataStore().find(id));
    }

    /**
     * Returns the content (the summary and the full report) of a report sent by the service.
     *
     * @param id the identifier of the report
     * @return the content, empty if the report or its content does not exist (anymore)
     */
    public Optional<Report.Content> getContent(String id) {
        return getReport(id).filter(Report.Metadata::hasContent)
                .map(metadata -> getContentStore().find(metadata.getContentId()));
    }

    /**
     * Returns the archive (the encrypted zip, or the full report if no password is configured) attached
     * to a report sent by the service.
     *
     * @param id the identifier of the report
     * @return the archive, empty if the report or its archive does not exist (anymore)
     */
    public Optional<Resource> getArchive(String id) {
        return getReport(id).filter(Report.Metadata::hasArchive)
                .map(metadata -> getArchiveStore().find(metadata.getArchiveId()))
                .map(Report.Archive::toResource);
    }

    /**
     * Sends a report about the system, using the given duration as the report time interval.
     *
     * @param interval the reporting interval
     */
    public Report send(Duration interval) {
        return send(interval, null);
    }

    /**
     * Sends a report about the system, using the given duration as the report time interval.
     *
     * @param interval the reporting interval
     * @param suffix   a suffix added to the title, to signal a special case
     */
    public Report send(Duration interval, String suffix) {
        requireNonNull(interval);
        Report report = createReport(interval, suffix);
        report.setTheme(settings.getReportTheme());
        AtomicReference<Resource> fullReportRef = new AtomicReference<>(null);
        AtomicReference<Resource> encryptedFullReportRef = new AtomicReference<>(null);
        AtomicReference<Resource> summaryReportRef = new AtomicReference<>(null);
        METRICS.time("Generate Report", (t) -> {
            try {
                Resource fullReport = Resource.temporary("report_", ".html");
                report.render(fullReport);
                fullReportRef.set(fullReport);
                encryptedFullReportRef.set(encryptReport(fullReport, report));
            } catch (Exception e) {
                throw new ReportException("Failed to render the report for interval " + interval, e);
            }
        });
        METRICS.time("Generate Summary Report", (t) -> {
            try {
                Report internalReport = createReport(interval, suffix).setFragment("summary");
                internalReport.setTheme(settings.getSummaryTheme());
                internalReport.setDynamic(false).setOffline(false).setSecure(true)
                        .setEmail(true);
                Resource summaryReport = Resource.temporary("report_summary_", ".html");
                internalReport.render(summaryReport);
                summaryReportRef.set(summaryReport);
            } catch (Exception e) {
                throw new ReportException("Failed to render the report for interval " + interval, e);
            }
        });
        METRICS.time("Send", (t) -> {
            try {
                send(report, summaryReportRef.get(), fullReportRef.get(), encryptedFullReportRef.get());
            } catch (Exception e) {
                throw new ReportException("Failed to send the report for interval " + interval, e);
            }
        });
        METRICS.time("Store", (t) -> {
            store(report, summaryReportRef.get(), fullReportRef.get(), encryptedFullReportRef.get());
        });
        return report;
    }

    @Override
    public void initialize(Object... context) {
        loadProviders();
        loadListeners();
        reload(true);
        initListeners();
    }

    @Override
    public void start() {
        // nothing to do
    }

    @Override
    public void ready() {
        super.ready();
        getThreadPool().schedule(new SendStartupReportTask(), 2, MINUTES);
    }

    /**
     * Sends the startup report.
     * <p>
     * If the report was already sent, it will not be sent again.
     */
    public void sendStartup() {
        if (settings.isEnabled() && settings.isOnBoot()
                && startReportSent.compareAndSet(false, true)) {
            getThreadPool().execute(new SendReportTask(ofHours(1), "Startup"));
            getThreadPool().schedule(new SendReportTask(ofHours(1), "Warmed Up"), 5, MINUTES);
        }
        startReportSent.set(true);
    }

    /**
     * Creates a template used by the report service.
     *
     * @param name the name of the template
     * @return a non-null instance
     */
    public Template createTemplate(String name) {
        return createTemplate(name, null);
    }

    /**
     * Creates a template used by the report service.
     *
     * @param name the name of the template
     * @return a non-null instance
     */
    public Template createTemplate(String name, Report report) {
        requireNonNull(name);
        initEngine();
        Template template = new Template(templateEngine, name);
        updateTemplate(template, report);
        return template;
    }

    /**
     * Creates a report by aggregating all fragments from the providers.
     *
     * @return a non-null instance
     */
    public Report createReport() {
        initEngine();
        LOGGER.debug("Create report, providers loaded: {}", providers.size());
        Report report = new Report(this);
        for (Fragment.Provider provider : providers) {
            Fragment fragment = provider.create();
            fragment.reportService = this;
            report.registerFragment(fragment);
        }
        return report;
    }

    private void loadProviders() {
        LOGGER.debug("Loading report providers");
        Collection<Fragment.Provider> loadedProviders = ClassUtils.resolveProviderInstances(Fragment.Provider.class);
        for (Fragment.Provider loadedProvider : loadedProviders) {
            LOGGER.debug(" - {}", ClassUtils.getName(loadedProvider));
            providers.add(loadedProvider);
        }
        LOGGER.info("Loaded {} report providers", providers.size());
    }

    private void loadListeners() {
        LOGGER.debug("Loading reporting listeners");
        Collection<ReportingListener> loadedListeners = ClassUtils.resolveProviderInstances(ReportingListener.class);
        for (ReportingListener loadedProvider : loadedListeners) {
            LOGGER.debug(" - {}", ClassUtils.getName(loadedProvider));
            listeners.add(loadedProvider);
        }
        LOGGER.info("Loaded {} reporting listeners", listeners.size());
    }

    private void send(Report report, Resource summary, Resource fullReport, Resource encryptedFullReport) {
        Set<String> destinations = new HashSet<>(Arrays.asList(split(settings.getRecipients(), ",")));
        if (destinations.isEmpty()) {
            LOGGER.info("No report destinations configured, ask services");
            for (ReportingListener listener : listeners) {
                destinations.addAll(listener.getDestinations());
            }
        }
        for (ReportingListener listener : listeners) {
            listener.send(destinations, report.getName(), summary, fullReport, Optional.of(encryptedFullReport));
        }
        LOGGER.info("Report '{}' sent to: {}", report.getName(), destinations);
    }

    /**
     * Stores a report which was sent out: the content (summary &amp; full report), the archive and the metadata.
     * <p>
     * The metadata is stored last, a listed report always references a content and an archive already stored.
     * <p>
     * A failure to store the report is logged, it does not fail the report (it was already sent).
     *
     * @param report              the report
     * @param summary             the summary report
     * @param fullReport          the full report
     * @param encryptedFullReport the archive (encrypted zip or full report)
     */
    private void store(Report report, Resource summary, Resource fullReport, Resource encryptedFullReport) {
        try {
            Report.Content content = Report.Content.create(summary.loadAsString(), fullReport.loadAsString());
            getContentStore().add(content);
            Report.Metadata metadata = Report.Metadata.create(report.getName()).withContent(content);
            if (encryptedFullReport != null && encryptedFullReport.exists()) {
                Report.Archive archive = new Report.Archive(IdGenerator.get().nextAsString(),
                        encryptedFullReport.getFileName(), encryptedFullReport.getMimeType(),
                        encryptedFullReport.loadAsBytes());
                getArchiveStore().add(archive);
                metadata = metadata.withArchiveId(archive.getId());
            }
            getMetadataStore().add(metadata);
            report.setStored(metadata, content);
            LOGGER.info("Report '{}' stored with identifier '{}'", report.getName(), metadata.getId());
        } catch (Exception e) {
            LOGGER.atError().setCause(e).log("Failed to store report '{}'", report.getName());
        }
    }

    private Store<Report.Metadata, String> getMetadataStore() {
        if (metadataStore != null) return metadataStore;
        synchronized (this) {
            if (metadataStore == null) {
                LOGGER.info("Initializing report metadata store");
                metadataStore = getOrRegisterStore(Store.Options.create("Report Metadata").withRetention(STORE_RETENTION));
            }
            return metadataStore;
        }
    }

    private Store<Report.Content, String> getContentStore() {
        if (contentStore != null) return contentStore;
        synchronized (this) {
            if (contentStore == null) {
                LOGGER.info("Initializing report content store");
                contentStore = getOrRegisterStore(Store.Options.create("Report Contents").withRetention(STORE_RETENTION));
            }
            return contentStore;
        }
    }

    private Store<Report.Archive, String> getArchiveStore() {
        if (archiveStore != null) return archiveStore;
        synchronized (this) {
            if (archiveStore == null) {
                LOGGER.info("Initializing report archive store");
                archiveStore = getOrRegisterStore(Store.Options.create("Report Archives").withRetention(STORE_RETENTION));
            }
            return archiveStore;
        }
    }

    /**
     * Returns a store already registered with the store service (the store service is shared, the database
     * cannot be opened twice), or registers a new one.
     *
     * @param options the store options
     * @return a non-null instance
     */
    @SuppressWarnings("unchecked")
    private static <T extends Identifiable<String>> Store<T, String> getOrRegisterStore(Store.Options options) {
        StoreService storeService = StoreService.getInstance();
        for (Store<?, ?> store : storeService.getStores()) {
            if (store.getId().equals(options.getId())) return (Store<T, String>) store;
        }
        return storeService.register(options);
    }

    private void reload(boolean onStartup) {
        initVariables(onStartup);
        initTasks();
    }

    private void initVariables(boolean onStartup) {
        if (onStartup) {
            LOGGER.info("Startup time: {} ", ReportHelper.currentTime);
        }
        LOGGER.info("Report password: {} ", SecretUtils.maskSecret(settings.getPassword()));
    }

    private void initListeners() {
        /*configuration.addListener(event -> {

        });*/
    }

    private void initTasks() {
        if (!settings.isEnabled()) return;
        cancelTasks();
        LOGGER.info("Support report scheduled at '{}/{}/{}', recipients: '{}'", settings.getDailySchedule(),
                settings.getWithIssuesSchedule(), settings.getWithCriticalIssuesSchedule(), settings.getRecipients());
        ThreadPool threadPool = getThreadPool();
        scheduledTasks.add(threadPool.schedule(new SendReportTask(ofHours(24)), new CronTrigger(settings.getDailySchedule())));
        scheduledTasks.add(threadPool.schedule(new IssuesReportTask(Issue.Severity.NOTICE), new CronTrigger(settings.getWithIssuesSchedule())));
        scheduledTasks.add(threadPool.schedule(new IssuesReportTask(Issue.Severity.MEDIUM), new CronTrigger(settings.getWithIssuesSchedule())));
        scheduledTasks.add(threadPool.schedule(new IssuesReportTask(Issue.Severity.CRITICAL), new CronTrigger(settings.getWithCriticalIssuesSchedule())));
    }

    private synchronized void initEngine() {
        if (templateEngine != null) return;
        LOGGER.info("Initializing template engine");
        // init resolver
        ClassLoaderTemplateResolver templateResolver = new ClassLoaderTemplateResolver(Template.class.getClassLoader());
        templateResolver.setTemplateMode(TemplateMode.HTML);
        templateResolver.setPrefix("/templates/argus/report/");
        templateResolver.setSuffix(".html");
        templateResolver.setCacheTTLMs(3600000L);
        templateResolver.setCacheable(false);
        // create engine
        templateEngine = new TemplateEngine();
        templateEngine.setDialect(new StandardDialect());
        templateEngine.setLinkBuilder(new StandardLinkBuilder());
        templateEngine.setCacheManager(new StandardCacheManager());
        templateEngine.setTemplateResolver(templateResolver);
        lastRenderingTime = currentTimeMillis();
        getThreadPool().schedule(new ReleaseEngineTask(), 5, MINUTES);
    }

    private Report createReport(Duration interval, String suffix) {
        Report report = createReport();
        updateReportName(report, suffix);
        report.setEndTime(ZonedDateTime.now());
        report.setStartTime(report.getEndTime().minus(interval));
        return report;
    }

    private void updateTemplate(Template template, Report report) {
        template.addVariable("helper", new ReportHelper(report));
        template.addVariable("issues", getIssues());
        for (ReportingListener listener : listeners) {
            listener.update(template);
        }
        for (Fragment.Provider provider : providers) {
            provider.update(template);
        }
        if (!template.hasVariable(APPLICATION_VARIABLE)) {
            template.addVariable(APPLICATION_VARIABLE, new Application());
        }
    }

    private void updateReportName(Report report, String suffix) {
        String name = "System Report - " + getSystemName();
        if (isNotEmpty(suffix)) name += " - " + suffix;
        int issueCriticalCount = getIssueCount(Issue.Severity.CRITICAL);
        int issueHighCount = getIssueCount(Issue.Severity.HIGH);
        int issueMediumHighCount = getIssueCount(Issue.Severity.MEDIUM);
        int issueLowCount = getIssueCount(Issue.Severity.LOW);
        boolean hasIssues = issueCriticalCount + issueHighCount + issueMediumHighCount + issueLowCount > 0;
        int issueNoticeCount = getIssueCount(Issue.Severity.NOTICE);
        name += " (Critical: " + issueCriticalCount + ", High: " + issueHighCount + ", Medium: " + issueMediumHighCount
                + ", Low: " + issueLowCount;
        if (issueNoticeCount > 0) {
            if (hasIssues) name += ", ";
            name += "Notice: " + issueNoticeCount;
        }
        String glyph = Glyph.GREEN_CIRCLE;
        name += ")";
        if (issueCriticalCount > 0) {
            glyph = Glyph.RED_CIRCLE;
        } else if (issueHighCount > 0) {
            glyph = Glyph.ORANGE_CIRCLE;
        } else if (issueMediumHighCount > 0) {
            glyph = Glyph.YELLOW_CIRCLE;
        } else if (issueLowCount > 0) {
            glyph = Glyph.BLUE_CIRCLE;
        }
        report.setName(glyph + " " + name);
    }

    private String getSystemName() {
        String systemName = settings.getSystemName();
        if (isEmpty(systemName)) {
            try {
                systemName = InetAddress.getLocalHost().getHostName();
            } catch (UnknownHostException e) {
                systemName = "Local";
            }
        }
        return systemName;
    }

    private Resource encryptReport(Resource fullReport, Report report) throws IOException {
        if (StringUtils.isEmpty(settings.getPassword())) return fullReport;
        String systemName = StringUtils.toIdentifier(settings.getSystemName());
        String reportPrefix = "support_report_" + systemName;
        File reportZip = new File(JvmUtils.getTemporaryDirectory(), getFileName(reportPrefix, "zip"));
        try (ZipOutputStream outputZipStream = new ZipOutputStream(getBufferedOutputStream(reportZip),
                settings.getPassword().toCharArray())) {
            appendZipEntry(outputZipStream, getFileName(reportPrefix, "html"), fullReport);
            appendDiagnostics(outputZipStream, report);
            appendLogs(outputZipStream, report);
        }
        return Resource.file(reportZip);
    }

    /**
     * Appends (to the report archive) all diagnostics collected during the report interval.
     * <p>
     * Diagnostics which are still running, failed or have no data available anymore are skipped. A failure
     * to add a diagnostics does not prevent the archive from being created.
     *
     * @param outputZipStream the archive
     * @param report          the report, which provides the time interval
     */
    private void appendDiagnostics(ZipOutputStream outputZipStream, Report report) {
        Collection<Diagnostics> diagnosticsList;
        try {
            diagnosticsList = DiagnosticsService.getInstance().getDiagnostics(report.getStartTime().toLocalDateTime(),
                    report.getEndTime().toLocalDateTime());
        } catch (Exception e) {
            LOGGER.atWarn().setCause(e).log("Failed to extract diagnostics for report '{}'", report.getName());
            return;
        }
        Set<String> fileNames = new HashSet<>();
        for (Diagnostics diagnostics : diagnosticsList) {
            if (!diagnostics.exists() || diagnostics.isRunning()) continue;
            String fileName = getDiagnosticsFileName(diagnostics);
            if (!fileNames.add(fileName)) fileName = diagnostics.getId() + "_" + fileName;
            try {
                Resource resource = diagnostics.getResource();
                if (!resource.exists()) {
                    LOGGER.debug("Diagnostics '{}' is not available anymore, skip it", diagnostics.getName());
                    continue;
                }
                appendZipEntry(outputZipStream, DIAGNOSTICS_DIRECTORY + fileName, resource);
            } catch (Exception e) {
                LOGGER.atWarn().setCause(e).log("Failed to add diagnostics '{}' to report archive", diagnostics.getName());
            }
        }
    }

    /**
     * Appends (to the report archive) the application logs, if a logs directory is available.
     * <p>
     * Log archives (zip files) are skipped. A failure to add a log file does not prevent the archive from being created.
     *
     * @param outputZipStream the archive
     * @param report          the report
     */
    private void appendLogs(ZipOutputStream outputZipStream, Report report) {
        File[] files;
        try {
            if (!JvmUtils.hasLogsDirectory()) {
                LOGGER.debug("No logs directory available, skip logs for report '{}'", report.getName());
                return;
            }
            files = JvmUtils.getLogsDirectory().listFiles(file -> file.isFile() && !file.getName().endsWith(".zip"));
        } catch (Exception e) {
            LOGGER.atWarn().setCause(e).log("Failed to extract logs for report '{}'", report.getName());
            return;
        }
        if (files == null) return;
        for (File file : files) {
            try {
                appendZipEntry(outputZipStream, LOGS_DIRECTORY + file.getName(), Resource.file(file));
            } catch (Exception e) {
                LOGGER.atWarn().setCause(e).log("Failed to add log '{}' to report archive", file.getName());
            }
        }
    }

    private static String getDiagnosticsFileName(Diagnostics diagnostics) {
        if (diagnostics.getUri() != null && diagnostics.getUri().getPath() != null) {
            String path = diagnostics.getUri().getPath();
            String fileName = path.substring(path.lastIndexOf('/') + 1);
            if (isNotEmpty(fileName)) return fileName;
        }
        return diagnostics.getId() + ".dat";
    }

    private static void appendZipEntry(ZipOutputStream outputZipStream, String fileName, Resource resource) throws IOException {
        ZipParameters zipParams = new ZipParameters();
        zipParams.setCompressionMethod(DEFLATE);
        zipParams.setCompressionLevel(MAXIMUM);
        zipParams.setEncryptFiles(true);
        zipParams.setEncryptionMethod(ZIP_STANDARD);
        zipParams.setFileNameInZip(fileName);
        outputZipStream.putNextEntry(zipParams);
        try (InputStream inputStream = resource.getInputStream()) {
            IOUtils.appendStream(outputZipStream, inputStream, false);
        }
        outputZipStream.closeEntry();
    }

    void extractAndSendIssues(Issue.Severity severity) {
        METRICS.count("Check Issues: " + severity.name());
        updateIssuesCache();
        String suffix = null;
        if (cachedIssues.isEmpty()) {
            LOGGER.info("No issues found with severity {}", severity);
        } else {
            long criticalIssuesCount = getIssueCount(Issue.Severity.CRITICAL);
            long highIssuesCount = getIssueCount(Issue.Severity.HIGH);
            long noticeIssuesCount = getIssueCount(Issue.Severity.NOTICE);
            if (severity == Issue.Severity.NOTICE) {
                if (noticeIssuesCount > 0 && settings.isOnNotice()) suffix = "Notices";
            } else {
                // if it was requested to send only critical issues, but there are none, skip sending
                if (criticalIssuesCount > 0 && severity != Issue.Severity.CRITICAL) return;
                // if there are issues, sent the report, looking at the last hour
                boolean hasCritical = criticalIssuesCount >= settings.getCriticalIssuesThreshold();
                boolean hasHigh = highIssuesCount >= settings.getHighIssuesThreshold();
                if (hasCritical || hasHigh) suffix = hasCritical ? "Critical Issues" : "Important Issues";
            }
        }
        // no issues to report, but the health of the service is critical
        if (suffix == null && severity == Issue.Severity.CRITICAL && isUnhealthy()) suffix = "Unhealthy";
        if (suffix != null) {
            METRICS.count("Sent: " + severity.name());
            send(Duration.ofHours(1), suffix);
            if (severity != Issue.Severity.NOTICE) issuesReportSent.set(true);
        } else if (severity != Issue.Severity.NOTICE && !isUnhealthy() && issuesReportSent.compareAndSet(true, false)) {
            // an issues report was sent previously, and now there is nothing to report, let administrators know
            METRICS.count("Sent: Resolved");
            LOGGER.info("Issues reported previously are resolved, send report");
            try {
                send(Duration.ofHours(1), "Resolved");
            } catch (Exception e) {
                // retry on the next run
                issuesReportSent.set(true);
                throw e;
            }
        }
    }

    /**
     * Returns whether the current health of the service has a high severity.
     *
     * @return {@code true} if high, {@code false} otherwise
     */
    private boolean isUnhealthy() {
        return HealthService.getInstance().getHealth(SERVICE).getSeverity() == Health.Severity.HIGH;
    }

    private synchronized void updateIssuesCache() {
        if (millisSince(lastIssuesUpdate) < FIVE_MINUTE) return;
        METRICS.count("Update Issues");
        Map<String, Issue> issues = new HashMap<>();
        for (ReportingListener listener : listeners) {
            Collection<Issue> listenerIssues = listener.getIssues();
            if (listenerIssues != null) listenerIssues.forEach(issue -> issues.put(issue.getId(), issue));
        }
        // take all reported issues, accumulate them for the 24h report, and start fresh for the next interval
        synchronized (lock) {
            issues.putAll(reportedIssues);
            reportedIssues.values().forEach((issue) -> mergeIssue(dailyReportedIssues, issue));
            reportedIssues = new ConcurrentHashMap<>();
        }
        cachedIssues = new ArrayList<>(issues.values());
        lastIssuesUpdate = currentTimeMillis();
    }

    private String getFileName(String prefix, String extension) {
        String timestamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(LocalDateTime.now());
        return prefix + "_" + timestamp + "." + extension;
    }

    private static boolean isDailyReport() {
        return DAILY_REPORT.get();
    }

    private void mergeIssue(Map<String, Issue> issues, Issue issue) {
        Issue previous = issues.putIfAbsent(issue.getId(), issue);
        if (previous != null) {
            issue = previous.merge(issue);
            issues.put(issue.getId(), issue);
        }
    }

    private void cancelTasks() {
        for (Future<?> task : scheduledTasks) {
            task.cancel(false);
        }
        scheduledTasks.clear();
    }

    @Provider
    public static class ReportingLoggerListener implements LoggerListener, Initializable {

        @Override
        public void initialize(Object... context) {
            Issue.create(Issue.Type.AVAILABILITY, "Reporting")
                    .withSeverity(Issue.Severity.NOTICE)
                    .withDescription("Reporting service initialized")
                    .register();
        }

        @Override
        public void onEvent(LoggerEvent event) {
            if (event.isLowerThanWarnSeverity()) return;
            Issue.create(Issue.Type.STABILITY, toLabel(event.getLevel())).withModule("Logger")
                    .withSeverity(event.getLevel() == LoggerEvent.Level.WARN ? Issue.Severity.LOW : Issue.Severity.MEDIUM)
                    .withDescription("Most recent entry: " + event.getMessage())
                    .register();
        }
    }

    @Provider
    public static class ReportingIssueListener implements IssueListener {

        private ReportService reportService;

        @Override
        public void onIssue(Issue issue) {
            getReportService().register(issue);
        }

        private ReportService getReportService() {
            if (reportService == null) reportService = ReportService.getInstance();
            return reportService;
        }
    }

    private class SendStartupReportTask implements Runnable {

        @Override
        public void run() {
            sendStartup();
        }
    }

    private class IssuesReportTask implements Runnable, IdentifiableTask {

        private final Issue.Severity severity;

        public IssuesReportTask(Issue.Severity severity) {
            this.severity = severity;
        }

        @Override
        public String getId() {
            return "support.report.issues." + severity.name().toLowerCase();
        }

        @Override
        public void run() {
            extractAndSendIssues(severity);
        }
    }

    private class SendReportTask implements Runnable, IdentifiableTask {

        private final Duration interval;
        private final String suffix;

        public SendReportTask(Duration interval) {
            this(interval, null);
        }

        public SendReportTask(Duration interval, String suffix) {
            this.interval = interval;
            if (StringUtils.isEmpty(suffix)) {
                if (interval.toHours() >= 24) {
                    suffix = "Daily";
                } else {
                    suffix = "Hourly";
                }
            }
            this.suffix = suffix;

        }

        @Override
        public String getId() {
            return "support.report.daily";
        }

        private void cleanup() {
            if (isDailyReport()) {
                synchronized (lock) {
                    dailyReportedIssues = new ConcurrentHashMap<>();
                    cachedDailyIssues = null;
                }
            }
            DAILY_REPORT.remove();
        }

        @Override
        public void run() {
            DAILY_REPORT.set(interval.toHours() >= 24);
            try {
                METRICS.count("Send Report: " + formatDuration(interval));
                send(interval, suffix);
            } finally {
                cleanup();
            }
        }
    }

    private class ReleaseEngineTask implements Runnable {

        @Override
        public void run() {
            if (templateEngine == null) return;
            if (millisSince(lastRenderingTime) > ONE_MINUTE) {
                templateEngine = null;
                LOGGER.info("Template engine released due to inactivity");
            }
        }
    }

    @Getter
    @ToString
    private static class Application {

        private final String url = "http://localhost:8080";
        private final String name = "Test";
        private final String owner = "The team";
        private final String version;
        private final String buildNumber;
        private final String buildTime;

        public Application() {
            version = System.getProperty("application.version", NA_STRING);
            buildNumber = System.getProperty("application.build.number", NA_STRING);
            buildTime = System.getProperty("application.build.time", NA_STRING);
        }
    }


}
