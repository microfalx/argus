# Argus

An opinionated self-monitoring & self-diagnostics library for JVM services.

Argus lives inside your application instead of beside it: every service that depends on it becomes able to
score its own health, describe the resources it depends on, capture logging events and issues as they
happen, and render all of that into a single, self-contained HTML report. When the host application is a
Spring Boot service, Argus also exposes the same information through Actuator and, if present, through
Spring Boot Admin.

## Introduction

Most monitoring stacks answer "is it up?" from the outside, by polling an endpoint or scraping metrics into
a time-series database. Argus takes the opposite approach: the process itself continuously assesses its own
condition — memory pressure, GC pauses, disk usage, thread/file-descriptor counts, and anything a service
wants to contribute — and reduces that assessment to a single, well-defined **health score**. The score, the
detail behind it, and the resources it was computed from are always available in-process, without depending
on an external system being reachable.

This makes Argus useful in three situations that external monitoring struggles with:

* **Self-diagnostics** — a service can inspect its own health (and act on it: log, refuse traffic, restart)
  without a round-trip to an external system. When CPU or memory runs hot, it also records *why*, collecting
  a Java Flight Recorder recording on its own while the problem is still happening (see
  [Self-diagnostics](#self-diagnostics)).
* **Self-healing** — beyond notifying administrators that a service is struggling, a service in a genuinely
  unrecoverable state (score below a configurable floor, `1.2` by default — just above `Health.MIN`) can
  self-terminate rather than keep serving traffic in a broken state, relying on the surrounding orchestration
  engine (Kubernetes, a process supervisor, ...) to restart the instance. This is the same intent behind the
  `Health.Policy.RESTART_IF_NEEDED` item policy.
* **Support/incident response** — a single HTML report, downloadable or emailed on a schedule or on
  degradation, gives a human everything needed to triage an incident, offline, without needing access to a
  monitoring stack.

### Related projects

Argus grew out of its authors' years of experience building, running and supporting JVM services in
production — and out of the recurring need to answer "how healthy is this service, and why?" quickly. Along
the way, several excellent open source projects served as inspiration and deserve credit:

* [Spring Boot Admin](https://github.com/codecentric/spring-boot-admin) (by codecentric) has been the go-to
  administration UI for Spring Boot fleets for years: it discovers instances, polls their Actuator endpoints
  and presents health, metrics, environment, loggers, thread and heap dumps, log files and more in one
  polished web UI, with notifications when an instance changes status.
* [BootUI](https://github.com/jdubois/boot-ui) (by Julien Dubois) is an embedded, local-only developer
  console for Spring Boot and Quarkus that lets developers — and their AI coding agents, via MCP and a CLI —
  inspect beans, properties, databases and other runtime diagnostics while building an application.
* [Arthas](https://github.com/alibaba/arthas) (by Alibaba) is the closest in spirit to Argus: a production
  diagnostic tool that attaches to a running JVM and offers a real-time dashboard, thread and memory
  inspection, method tracing/watching, decompilation, hot-swapping and profiling — all without restarting the
  application. It sits in a family of similar tools: [Bistoury](https://github.com/qunarcorp/bistoury)
  (Qunar's web-based platform built on top of Arthas), [BTrace](https://github.com/btraceio/btrace) (safe
  dynamic tracing scripts) and [jvm-sandbox](https://github.com/alibaba/jvm-sandbox) (a non-invasive AOP
  runtime for building such tools).
* [JavaMelody](https://github.com/javamelody/javamelody) and [Glowroot](https://github.com/glowroot/glowroot)
  are lightweight, embeddable monitoring/APM tools that collect request, SQL and JVM statistics inside the
  application, with their own UI — JavaMelody can even mail periodic PDF reports.

All of these are well worth using, and Argus is designed to work alongside them rather than replace them (the
`argus-spring-sba` module plugs straight into Spring Boot Admin). They are, however, mostly *instruments*:
they show what is happening, or let a skilled engineer dig into it, but leave the conclusion to a human. What
Argus adds to the mix is a *judgment* about the process, not just a view of it:

* **A graded health score instead of raw data or `UP`/`DOWN`.** Actuator health (and therefore Spring Boot
  Admin) is essentially binary per indicator; Arthas, JavaMelody and Glowroot present metrics and traces for
  a person to interpret. Argus computes a 1–10 score from thresholds over JVM, server, service and custom
  metrics, explains which group and item pulled it down, and tracks its trend over time — the same score Argus
  then surfaces inside Spring Boot Admin as badges.
* **Continuous self-assessment, not on-demand investigation.** Arthas-style tools are attached by an
  engineer once something already looks wrong; Spring Boot Admin needs a separate server that can reach the
  instance; BootUI is intentionally limited to local development. Argus runs in production, in-process, all
  the time, with or without Spring Boot, and can act on its own health — including self-terminating when the
  score falls below a floor so the orchestrator restarts the instance.
* **Issues and alerts feed the score.** Problems a service reports about itself (`Issue`) and spikes of
  `WARN`/`ERROR` log events (`Alert`) are first-class inputs to the health score rather than something an
  operator has to correlate by hand.
* **A self-contained, offline HTML report built around the verdict.** Argus renders the health breakdown,
  services, metrics, tasks, logs and environment into a single HTML file that can be downloaded, emailed on a
  schedule *or as soon as the health degrades*, and optionally encrypted — useful for support and incident
  response when nobody has access to a live UI or to the running process.
* **A model of the application's resources.** Argus describes the service, its host and its external
  dependencies (databases, caches, brokers, storage, search) as `Resource`s, each with its own health, so the
  score reflects the whole picture an application depends on.

In short: use BootUI while developing, Spring Boot Admin to administer a fleet, Arthas (or its siblings) to
dig into a live JVM, and Argus to let each service continuously grade, explain and report on its own health —
and surface that verdict in Spring Boot Admin too.

## Scope

Argus is a library, not a standalone service. It is meant to be embedded in a JVM application (with or
without Spring Boot) and covers:

* Computing a **health score** for the current process, aggregated from pluggable contributors (JVM memory,
  GC, file system, services, custom checks, ...).
* Modeling the **resources** an application is made of (its own service instances, servers, and external
  dependencies such as databases or caches) and attaching health to each of them.
* Capturing **issues** (self-reported problems) and **alerts** (aggregated from logging events) so both
  voluntary and observed problems feed into diagnostics and reporting.
* Collecting **diagnostics** (flight recordings, heap histograms and dumps, thread dumps, VM reports, CPU
  profiles), on demand or automatically when process CPU or memory is critical, and keeping them with the
  report.
* Rendering a **self-contained HTML report** (metrics, health, services, logs, tasks, environment, ...) that
  can be viewed offline and sent by email/notification on a schedule or when things go wrong.
* Integrating with **Spring Boot Actuator** (a `HealthIndicator` and a `resource` endpoint) and
  **Spring Boot Admin** (UI extensions that surface the health score and the HTML report directly in SBA).

It intentionally does *not* try to be a metrics time-series store, a tracing system, or a replacement for
centralized observability — it builds on top of companion libraries (`metrics`, `tracing`, `jvm`) for the
low-level data and focuses on turning that data into a single, actionable health signal and a human-readable
report.

## Core concepts

### Health

[`Health`](api/src/main/java/net/microfalx/argus/api/Health.java) is the central concept of the library: a
rating assigned to something (a resource, a service instance, an entire site) to represent how healthy it
is. A `Health` instance is a tree of named **groups** (e.g. "JVM" → "Memory" → "Eden") whose leaves are
**items**, each with a score between `Health.MIN` (1, completely faulty) and `Health.MAX` (10, completely
healthy):

```
Score:        10 -------- 7 -------- 4 -------- 1
Thresholds:            warning     error
Areas:        healthy    with issues   faulty
```

* The score of a group (and of the `Health` instance itself) is always the score of its **worst** item —
  a single failing item is enough to drag the whole score down, mirroring how an incident actually plays out.
* `Health.Severity` translates a score into `OK` / `LOW` / `MEDIUM` / `HIGH` / `CRITICAL`, and
  `Health.Type` records what the score represents: `INSTANCE` (this process), `RESOURCE` (a resource and
  all its instances), or `SITE` (the whole application).
* `getReport()` renders a human-readable, indented text summary that highlights the group and item
  responsible for the current score — the same text used in Slack/email alerts and the actuator health
  details.
* Once built, a `Health` can be turned `readOnly()` — a defensive snapshot that is safe to hand out (e.g.
  attached to a `Resource`) without risking further mutation.

Scores are not assigned by hand: they are derived from a value and a pair of [`Thresholds`](api/src/main/java/net/microfalx/argus/api/Thresholds.java)
(a warning level and an error level, optionally reversed for metrics where *higher is better*, e.g.
available disk space). `Thresholds.getScore(value)` linearly interpolates between the configured bounds to
produce a score, which is how a raw metric (85% memory used, 350 open file descriptors, ...) becomes a
comparable `Health.Item`.

### HealthContributor and HealthService

A [`HealthContributor`](api/src/main/java/net/microfalx/argus/api/HealthContributor.java) is how a service
plugs into the scoring process: it declares which `Resource.Type` it applies to, contributes items into a
shared `Health` instance when asked (`update(Health)`), and optionally reports its own metrics
(`update(Batch)`). Argus ships several built-in contributors (see
[`core/.../contributor`](core/src/main/java/net/microfalx/argus/core/contributor)):

* `VirtualMachineHealthContributor` — JVM memory pools, GC pause times, thread and file-descriptor counts,
  file system usage.
* `ProcessHealthContributor` — process CPU and resident memory (RSS), measured against the limits actually
  available to the process: the container (cgroup v1/v2) CPU quota, CPU set and memory limit when present,
  otherwise the server's cores and physical memory. 4 busy cores in a 4-core container is 100% CPU, however
  many cores the host has.
* `ServerHealthContributor` / `ServiceHealthContributor` — host- and service-level health.
* `AlertHealthContributor` / `IssueHealthContributor` — turn active alerts/issues into health items, so a
  spike in errors or a self-reported issue is reflected in the score, not just in a side channel.

[`HealthService`](api/src/main/java/net/microfalx/argus/api/HealthService.java) is the orchestrator:
it discovers contributors and thresholds from the classpath (and accepts manual registration), scrapes them
on a schedule (`HealthSettings.scrapeInterval`, 10s by default), keeps a rolling trend per resource/group/item
(`HealthSettings.healthInterval`, 5 minutes by default), and is the single place to ask "what is the health
of X" (`getHealth(Resource.Type)`, `getHealth(Health.Type)`) or "what does X look like" (`getResource(Resource.Type)`).

### Resource

[`Resource`](api/src/main/java/net/microfalx/argus/api/Resource.java) is the other core concept: a
description of something an application depends on or is made of. Every resource has a `Type`:

| Type       | Meaning                                            |
|------------|-----------------------------------------------------|
| `SERVICE`  | The application itself (a service replica)          |
| `SERVER`   | The host/VM/container the service runs on           |
| `DATABASE` | An external database dependency                     |
| `CACHE`    | An external cache dependency                         |
| `BROKER`   | A message broker/queue dependency (Kafka, RabbitMQ, SQS, ...) |
| `STORAGE`  | An external object/blob/file storage dependency (S3, ...)     |
| `SEARCH`   | An external search engine dependency (Elasticsearch, Solr, ...) |
| `OTHER`    | Anything else worth tracking                         |

A service **registers its own resources**: `HealthService` always builds and registers a `SERVICE` resource
(itself) and a `SERVER` resource (its host), computed from the same contributors that feed the health score,
and exposes them (via the `registry` library) alongside any `DATABASE`/`CACHE`/`OTHER` resources a service
chooses to register for its external dependencies. Every resource carries a read-only `Health` snapshot and
can nest child **instances** (e.g. a clustered service's individual replicas, or a database's read replicas)
so a single `Resource` can represent both an individual instance and the aggregate of a whole fleet.

### Degradations

A health score describes the present. Once a resource recovers, the evidence of what went wrong is gone
from it. A [`Health.Degradation`](api/src/main/java/net/microfalx/argus/api/Health.java) keeps that history:
an immutable, point-in-time digest of a `Health` that is recorded whenever a resource is **not healthy**, so
the "bad" moments of each resource survive the recovery and can be counted and reported on later.

A degradation holds:

* a unique id and a timestamp (`Timestampable<LocalDateTime>`, the time the health was calculated);
* the `Health.Type` and the overall score (and therefore its `Health.Severity`);
* the score of every **top-level group**, in group order;
* the **N lowest-scoring items** with issues (3 by default), ordered worst first. Each item keeps its
  name, group, score, value and description, but not its trend or thresholds, so a degradation stays small.

A degradation is independent of what it describes: it carries no resource type and no reference to the
`Health` it came from (create one with `Health.toDegradation()` or `Health.Degradation.create(health, maxItems)`).
The resource type comes from **where it is stored**: `HealthService` keeps a separate store for each
`Resource.Type` (`health_degradation_service`, `health_degradation_server`, ...).

How degradations are recorded:

* every time `HealthService` calculates the health of a resource type, it records a degradation if the score
  is below `Health.WARNING`;
* health is recalculated every few seconds, so to avoid flooding the store a new degradation is recorded for
  a resource type only when the **severity changes** or **5 minutes** have passed since the last one. One
  degradation is therefore a throttled sample of an unhealthy period, not one entry per health update;
* the tracking resets once the resource is back to healthy, so the next bad period is recorded right away;
* degradations are kept for **30 days**.

Query them by resource type, optionally within a time interval:

```java
HealthService healthService = HealthService.getInstance();
Collection<Health.Degradation> all = healthService.getDegradations(Resource.Type.SERVER);
Collection<Health.Degradation> lastDay = healthService.getDegradations(Resource.Type.SERVER,
        LocalDateTime.now().minusDays(1), LocalDateTime.now());
```

The [HTML report](#html-report) uses degradations in two ways (see the Summary and Health fragments):

* it **counts** the degradations of its reporting interval per resource, per group and per item;
* it **explains the trend**: each bar of a resource's score sparkline shows, as a tooltip, the degradation
  report for that point in time (the group scores and the lowest-scoring items behind the score), so a dip in
  the trend can be explained without leaving the report.

### Issues and alerts

Argus distinguishes between two ways a problem can surface:

* An [`Issue`](api/src/main/java/net/microfalx/argus/api/Issue.java) is a **voluntary** declaration — code
  explicitly calls `Issue.create(type, name)...register()` when it detects a problem (a typed category such
  as `SECURITY`, `AVAILABILITY`, `CAPACITY`, `LATENCY`, ...), with a severity, description and free-form
  attributes. Repeated occurrences of the same issue are merged (counted, timestamps widened) rather than
  duplicated.
* An [`Alert`](api/src/main/java/net/microfalx/argus/api/Alert.java) is **derived** — an aggregation built
  indirectly from events the system already produces, primarily logger events (a spike of `WARN`/`ERROR`
  log lines of the same failure type becomes a single alert with an event count).

Both are tracked by their respective services (`IssueService`, `LoggerService`/`NotificationService`) and,
through `AlertHealthContributor`/`IssueHealthContributor`, feed back into the overall health score — so an
unhandled exception or a self-reported capacity problem is visible in the same score as a JVM memory
threshold breach.

## Self-diagnostics

A health score tells you *that* a service is in trouble. It rarely tells you *why*. When an instance pins its
CPU or its memory creeps toward the container limit, the evidence that explains it (which methods were hot,
what was allocating, which locks were contended) only exists while the problem is happening. By the time
someone gets paged, logs in and attaches a profiler, the spike is over, or the orchestrator has already
killed the pod for running out of memory, and the evidence is gone with it.

The `argus-diagnostics` module closes that gap. Argus already watches its own process continuously, so it
can also collect diagnostics itself, at the moment the health score says something is wrong. The question
moves from "can someone reproduce this?" to "here is a recording of what the JVM was doing when it happened."

### Available diagnostics

[`DiagnosticsService`](diagnostics/src/main/java/net/microfalx/argus/diagnostics/DiagnosticsService.java)
can collect any of the following, on demand (`DiagnosticsService.getInstance().start(type, name, options)`)
or automatically:

| Type               | What it captures                                                                                  | How it is collected                                                                                   |
|--------------------|----------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------|
| `FLIGHT_RECORDING` | A Java Flight Recorder recording: CPU samples, allocations, lock contention, GC, safepoints, I/O, exceptions, ... (60s with the `profile` settings by default). | In-process, through the JFR API. No external tool or agent needed. A text summary (hot methods, allocations, GC pauses, contention, exceptions) is extracted once the recording ends. |
| `HISTOGRAM`        | A heap histogram: instance count and shallow size per class, the same output as `jmap -histo`.     | The `GC.class_histogram` diagnostic command over JMX, with [jattach](https://github.com/jattach/jattach) as a fallback. |
| `HEAP_DUMP`        | A full heap dump in HPROF format, compressed.                                                      | The HotSpot diagnostic MBean. A text summary (top classes, largest instances) is extracted with `hprof` if it is installed. |
| `THREAD_DUMP`      | A thread dump in `jstack` format (with locks and deadlock detection), or text/JSON including virtual threads. | The `Thread.print` diagnostic command or the HotSpot diagnostic MBean.                                  |
| `VM_REPORT`        | The JVM's internals: `VM.info` (flags, GC and heap layout, metaspace, code cache, OS, CPU, memory) and native memory usage by area. | Diagnostic commands over JMX. Native memory needs `-XX:NativeMemoryTracking=summary` (or `detail`).       |
| `PROFILE`          | A sampling CPU (or allocation, lock, wall-clock) profile, rendered as a flame graph.               | [async-profiler](https://github.com/async-profiler/async-profiler) (`asprof`), if it is installed.          |

Each diagnostics is stored under the application's variable directory (`diagnostics/<type>/`), together with
its metadata: when it started, how long it took, its size, its status and a description of why it was
collected.

### Collected automatically

Argus collects two kinds of diagnostics without being asked:

* **A startup baseline.** Once the application is ready, Argus takes a heap histogram and a VM report. A later
  diagnostics then has something to be compared with: "the heap has 3 million more `byte[]` than at startup"
  says much more than a histogram on its own.
* **A flight recording when the process is in the red.** `DiagnosticsService` listens to the health of the
  `SERVICE` resource. When a `ProcessHealthContributor` item falls below `Health.BAD`, it starts a flight
  recording. The trigger is either process CPU (`process.cpu.*`) or resident memory (`process.memory.*`),
  both measured against the container or server limits. The recording is named after the cause (for example
  `CPU (Total) on <service>`). Its description gives the health score and the items that triggered it, so
  whoever opens it later knows why it exists.

A flight recording is the default for automatic collection because it is safe to take on a struggling
production JVM. It runs in-process, adds only a few percent of overhead, doesn't stop the world the way a heap
dump does, and doesn't depend on a native tool being installed. One recording covers both cases: CPU samples
show where the time went, and allocation events show where the memory went.

Automatic collection is deliberately conservative:

* Only one automatic flight recording runs at a time. A health check that fails again while it is recording
  doesn't start a second one.
* Nothing is collected during the first 5 minutes after startup, so warm-up (class loading, JIT compilation,
  caches filling up) doesn't trigger recordings.
* Collection runs on a background thread, so the health check that triggered it is never blocked.

Heap dumps, thread dumps and async-profiler profiles are heavier or depend on external tools, so they are
only collected on demand.

### On demand, through Actuator and Spring Boot Admin

`argus-spring-actuator` exposes a `diagnostics` endpoint, so an operator can take a thread dump, a memory
histogram or a VM report of a running instance without shell access to its host:

| Request                                 | Result                                                                    |
|-----------------------------------------|---------------------------------------------------------------------------|
| `GET /actuator/diagnostics`             | The types that can be collected on demand: `thread-dump`, `histogram`, `vm-report`. |
| `POST /actuator/diagnostics/{type}`     | Collects one right away and returns it: name, duration, size and its text content, or the reason it failed. |

Only these three types are exposed. They are text, they take at most a few seconds, and none of them needs
an external tool. Heap dumps, flight recordings and profiles stay out because they are large, binary or long
running. A collected diagnostics is also kept by `DiagnosticsService`, so it shows up in the report like any
other. A memory histogram counts live objects only, which **triggers a full GC**: the JVM pauses while it runs.

`argus-spring-sba` builds on this endpoint: each instance gets **Thread Dump**, **Memory Histogram** and
**VM Report** tabs, plus matching buttons on the Applications list (see
[Spring Boot integration](#spring-boot-integration)).

### Diagnostics in the report

Diagnostics collected during the reporting interval appear in the HTML report (see
[HTML report](#html-report)). The report lists them in a **Diagnostics** fragment, grouped by type. Each row
shows the name, start time, duration, size, status and reason. A row expands to show the content, or its text
summary for binary formats such as flight recordings and heap dumps. The **Summary** fragment also lists the
diagnostics, so an operator sees at a glance that Argus caught something.

When the report is sent as an encrypted archive, the diagnostics files themselves (`.jfr`, `.hprof`,
histograms, ...) are added to it under `diagnostics/`. Support gets the evidence together with the verdict
and can open it in JDK Mission Control, IntelliJ or any HPROF analyzer without access to the running
service.

## Architecture

| Module                | Artifact                 | Purpose                                                                 |
|------------------------|---------------------------|--------------------------------------------------------------------------|
| `api`                  | `argus-api`               | Public API: `Health`, `Resource`, `Thresholds`, `Issue`, `Alert`, and the `HealthService`/`IssueService`/`LoggerService`/`NotificationService` contracts. No implementation dependencies. |
| `spi`                  | `argus-spi`               | Extension points for pluggable implementations (currently minimal).      |
| `core`                 | `argus-core`               | Default implementations of the API services, plus the built-in health contributors (JVM, process, server, service, alerts, issues). |
| `diagnostics`          | `argus-diagnostics`        | Collects diagnostics (flight recordings, heap histograms and dumps, thread dumps, VM reports, CPU profiles) on demand or automatically when process CPU or memory is critical; see [Self-diagnostics](#self-diagnostics). |
| `logger`               | `argus-logger`             | Captures logging events (Logback-based) and turns them into `LoggerEvent`s/alerts, independent of the logging framework the host application uses. |
| `report`               | `argus-report`             | Builds the self-contained HTML report (Thymeleaf-based) out of pluggable fragments; also schedules and sends the report by email/notification. |
| `spring/core`          | `argus-spring-core`        | Spring Boot bootstrapping glue: indexes Spring-managed services, and registers Spring/Hibernate/JPA/Security-aware object-size estimators so JVM memory diagnostics correctly account for framework object overhead. |
| `spring/actuator`      | `argus-spring-actuator`    | Exposes `Health`, issues, alerts and log counters through Spring Boot Actuator health indicators, and adds the `resource`, `issues`, `alerts` and `diagnostics` endpoints. |
| `spring/sba`           | `argus-spring-sba`         | Spring Boot Admin server-side UI extensions: health badges and filters on the wallboard/applications views, Issues and Alerts views, and a "Health" section per instance (report, issues, alerts, thread dump, memory histogram, VM report). |
| `monitor` / `inspector` / `web` | `argus-monitor` / `argus-inspector` / `argus-web` | Reserved for a future first-class web UI; currently empty placeholder modules depending on `core`. |
| `bom`                  | —                          | Bill of materials for consumers that want to align versions across the Argus modules. |

A typical dependency direction is `api` ← `core` ← `report`/`logger`, with the `spring/*` modules layering
Spring Boot auto-configuration on top of `core`/`api` without the rest of the stack needing to know Spring
exists.

## HTML report

The `report` module renders a single, self-contained HTML page (Thymeleaf templates, offline-capable —
CSS/JS can be inlined instead of loaded from a CDN) that is organized into independent **fragments**, each
contributed by a `Fragment.Provider` and rendered in isolation so one failing fragment doesn't take down the
rest of the report. The report can be generated on demand, on a daily schedule, or automatically when issues
of a given severity are detected (`ReportService`/`ReportSettings`), and — when a password is configured —
encrypted into a zip before being sent.

> The screenshots below are taken from **Heimdall** running in **demo mode**: they exist purely to show how
> each fragment renders, and every score, metric and log entry shown is randomly generated rather than
> pulled from a real, running system.

![Argus HTML report overview](docs/images/report-overview.png "Full HTML report open in a browser: left-hand fragment navigation (Summary, Health, Services, Meters, Performance, Tasks, Diagnostics, Logger, Environment) with the Summary fragment selected")

Current sections, in display order:

1. **Summary** — headline numbers for the reporting interval, which includes the summary of the health, the health degradations, Issue Types, Pending Alerts and the state of the application services.

   ![Report – Summary fragment](docs/images/report-section-summary.png "The report's Summary fragment: headline counters for the reporting interval (issues by severity, resource/service counts, ...)")

2. **Health** — the service and server `Resource`s with their computed `Health`.

   ![Report – Health fragment](docs/images/report-section-health.png "The report's Health fragment, showing the SERVICE and SERVER resources with their health score, severity and the group/item breakdown behind it")

   Both the Summary (the body of the report email) and the Health fragment include a **Degradations**
   table when any [degradations](#degradations) were recorded during the reporting interval. The table counts
   them at three levels:

   | Level    | Counts                                                                       |
   |----------|------------------------------------------------------------------------------|
   | Resource | degradations recorded for the resource (e.g. *Server (host-01)*)             |
   | Group    | degradations in which the top-level group scored below `Health.WARNING`      |
   | Item     | degradations in which the item was among the lowest-scoring items            |

   Groups and items are sorted by count, highest first, so the parts of a resource that degrade most often
   come first. Item counts only include items that made a degradation's lowest-scoring list (3 by
   default), so they show *what* degrades most often rather than every item that was ever below
   `WARNING`.

   The score trend of each resource (the bar sparkline next to the resource name) is also backed by
   degradations: hovering a bar shows a tooltip with the **degradation report** for that score, with the
   score of each top-level group and the lowest-scoring items (`Group/Item: score (description)`), each
   marked with its severity. Bars where the resource was healthy have no degradation, so they have no report.
   The counts tell you *how often* a resource degraded in the interval, and the tooltips tell you *why* it
   degraded at a given moment.

   <!-- TODO: add screenshot docs/images/report-section-degradations.png -->
   ![Report – Degradations](docs/images/report-section-degradations.png "The Degradations table in the Summary/Health fragment: number of degradations in the reporting interval per resource, per health group and per item")

   <!-- TODO: add screenshot docs/images/report-section-health-trend-tooltip.png -->
   ![Report – Health trend tooltip](docs/images/report-section-health-trend-tooltip.png "A resource's score sparkline with a bar hovered, showing the degradation report (group scores and lowest-scoring items) for that score as a tooltip")

3. **Services** — registered services/resources, their metadata and core metrics (memory, events, tasks, etc).

   ![Report – Services fragment](docs/images/report-section-services.png "The report's Services fragment: registered services/resources and their metadata (id, group, instances)")

4. **Meters** — application metrics collected during the interval (timers, summaries, counters, etc).

   ![Report – Meters fragment](docs/images/report-section-meters.png "The report's Meters fragment: application metrics collected during the reporting interval")

5. **Performance** — timing/performance statistics.

   ![Report – Performance fragment](docs/images/report-section-performance.png "The report's Performance fragment: timing/performance statistics for the reporting interval")

6. **Tasks** — scheduled/background task status.

   ![Report – Tasks fragment](docs/images/report-section-tasks.png "The report's Tasks fragment: scheduled/background task status")

7. **Diagnostics** — diagnostics collected during the interval (flight recordings, histograms, dumps, VM
   reports, ...), grouped by type, each with its status, the reason it was collected, and its content or text
   summary. See [Self-diagnostics](#self-diagnostics).

   <!-- TODO: add screenshot docs/images/report-section-diagnostics.png -->
   ![Report – Diagnostics fragment](docs/images/report-section-diagnostics.png "The report's Diagnostics fragment: diagnostics collected during the reporting interval, grouped by type, with status, reason and an expandable summary")

8. **Logger** — captured log events and alerts.

   ![Report – Logger fragment](docs/images/report-section-logger.png "The report's Logger fragment: captured log events and alerts (with severity and occurrence count)")

9. **Environment** — environment/system information.

   ![Report – Environment fragment](docs/images/report-section-environment.png "The report's Environment fragment: environment/system information (JVM, OS, application build info)")

> **Health Report** — a dedicated, drill-down view of the health score and its trend (already surfaced as an
> iframe-embedded tab in the Spring Boot Admin extension, see below) is planned as its own report section.
> This section will be documented here once it lands.

## Spring Boot integration

Argus ships three layered Spring modules:

* **`argus-spring-core`** provides the bootstrapping glue used by the modules above it — for example,
  making sure the `jvm` module's object-size estimator understands Spring/Hibernate/JPA/Security types
  (proxies, repositories, lazy wrappers) so the JVM memory contributor's numbers aren't skewed by framework
  overhead it doesn't recognize.
* **`argus-spring-actuator`** auto-configures:
    * `HealthHealthIndicator`, a Spring Boot Actuator `HealthIndicator` that maps the process's `Health`
      (`Health.Type.INSTANCE`) onto an Actuator `Status` (`UP`, a custom `IMPACTED` status for `HIGH`
      severity, `OUT_OF_SERVICE` for `CRITICAL`), including the score, severity, textual report and a link
      to the full HTML report as details.
    * `IssuesHealthIndicator`, `AlertsHealthIndicator` and `LoggerHealthIndicator`, which publish the pending
      issues, the pending alerts and the warning/error log counters as health details (the Applications list
      reads its counters and badges from there).
    * A custom `resource` Actuator endpoint that exposes every registered `Resource`, grouped by type.
    * `issues` and `alerts` endpoints: `GET` lists the active issues (most severe first) or the pending alerts,
      `POST` acknowledges all of them, `POST /{id}` acknowledges one.
    * A `diagnostics` endpoint that collects a thread dump, memory histogram or VM report on demand (see
      [On demand, through Actuator and Spring Boot Admin](#on-demand-through-actuator-and-spring-boot-admin)).
* **`argus-spring-sba`** adds Spring Boot Admin server-side UI extensions (plain JS/CSS dropped into
  `META-INF/spring-boot-admin-server-ui/extensions`, auto-loaded by SBA):
    * Health badges overlaid on the wallboard hexagons and on the applications list, both service-level
      (worst score across instances) and per-instance, without modifying SBA's own Vue components. Hovering a
      badge lists the worst items behind the score.
    * Warnings/Errors log-event counters (startup/5m/1h/24h) on each instance row, colored by severity.
    * Pending Issues/Alerts counts on each instance row and application group, and an **All / Faulty /
      Impacted** filter on the Applications list.
    * Top-level **Issues** and **Alerts** views, next to Applications, listing the entries of every instance,
      with acknowledgement.
    * Instance actions on the Applications list: the health report overview, plus **Thread Dump**, **Memory
      Histogram** and **VM Report**, each shown in a dialog.
    * A "Health" section on each instance's detail page with Report, Alerts, Issues, Thread Dump, Memory
      Histogram and VM Report tabs; Report embeds the application's own HTML report in an iframe, using the
      `reportPath` detail published by `HealthHealthIndicator`.

The Wallboard is SBA's fleet-wide, at-a-glance view (one hexagon per application). Overlaying the Argus
health score there means an operator can spot a degraded application without opening it — the badge shows
the worst instance score, plus the average/max when the application has more than one instance.

![Spring Boot Admin wallboard with health badges](docs/images/sba-wallboard-health-badges.png "SBA Wallboard view: application hexagons, each overlaid with an Argus Health badge (score pill, plus avg/max when the application has multiple instances)")

The Applications list is where an operator drills from "something is degraded" into "which application and
which instance." The same badge is repeated at both levels — next to the application group title (aggregated)
and next to each instance row (individual) — so the worst-scoring instance is identifiable without opening
every instance's own page.

![Spring Boot Admin applications list with health badges](docs/images/sba-applications-health-badges.png "SBA Applications list, grouped by application: a Health badge next to each application group title (worst score across instances) and, on each instance row, the Warnings/Errors counters followed by the instance's Health badge")

Each instance row also shows two counters before its Health badge: **Warnings** and **Errors**, the number of
`WARN`/`ERROR` log events captured by the `logger` module. Each counter is a group of four numbers, one per time
window — **since startup / last 5 minutes / last hour / last 24 hours** — so an operator can tell at a glance
whether a problem is old (only the startup count is high) or happening right now (the 5m/1h counts are rising).
Each number is colored by the score of the matching `Logger` health item (green = healthy, yellow = with issues,
red = faulty), the same items that feed the instance's health score. Hovering the counters shows a tooltip that
explains the order of the windows.

![Warnings/Errors counters tooltip](docs/images/sba-applications-health-badges-logger-tooltip.png "Instance row in the SBA Applications list: Warnings 12/1/13/13 and Errors 0/0/2/2, colored per window, with the tooltip 'Counts for: startup/5m/1h/24h'")

The Health badge itself has a tooltip too: hovering it lists the **worst items** — the few health items with the
lowest scores, each with its group path, score and the value behind it (e.g. `JVM/GC/Eden: 5.1 (162ms)`). This
answers "what is the problem, and why is the score low?" without opening anything. On an application group badge
the tooltip shows the worst items of the worst-scoring instance.

![Health badge tooltip with worst items](docs/images/sba-applications-health-badges-worst-items.png "Hovering an instance Health badge (5.1): a tooltip listing the worst items - JVM/GC/Eden 5.1 (162ms), Logger/Warning/Startup 5.6 (12), Logger/Warning/Last 1h 6.8 (12)")

For the full picture, each instance can open its health report overview by clicking the button with the "heart"
icon. It shows the whole group/item tree as plain text, with each score colored by severity, so the operator can
see right away which component(s) brought the score down without leaving the applications list.

![Spring Boot Admin applications list with health overview](docs/images/sba-applications-health-overview.png "Health Report overlay for the heimdall instance (score 5.1): the full report as an indented tree - JVM (Memory, GC, File System, Other), Alerts, Issues, Logger - each item with its colored score and the value behind it")

When the fleet is large, the healthy instances are mostly noise. The toolbar of the Applications list gets an
**All / Faulty / Impacted** filter on the health score. **Faulty** keeps instances in the warning (yellow)
range, **Impacted** those in the error (red) range. An application stays visible while at least one of its
instances matches, and an expanded application only shows the matching instances. Each option shows how many
instances it matches. The filter works on top of SBA's own text filter, and the browser remembers the choice.

<!-- TODO: add screenshot docs/images/sba-applications-score-filter.png - capture the Applications list toolbar with the All / Faulty / Impacted filter (counts visible), "Faulty" or "Impacted" selected, and the list below reduced to the matching applications/instances -->
![Spring Boot Admin applications list – score filter](docs/images/sba-applications-score-filter.png "The All / Faulty / Impacted filter in the Applications list toolbar, with Impacted selected: only applications with an instance in the red range are listed")

Instances also show their pending **Issues** and **Alerts**: a count per instance, summed on the application
group title, colored by the highest severity among them. Hovering a count lists the first entries, and clicking
it opens the matching tab of that instance.

<!-- TODO: add screenshot docs/images/sba-applications-pending-badges.png - capture an application group (expanded) with Issues/Alerts counts on the group title and on the instance rows, ideally with the tooltip of one count open -->
![Spring Boot Admin applications list – pending issues and alerts](docs/images/sba-applications-pending-badges.png "Issues and Alerts counts on an application group title (summed) and on its instance rows, colored by severity, with the tooltip listing the pending issues of one instance")

The **Issues** and **Alerts** views, in the top navigation bar next to Applications, answer "what is wrong
across the whole fleet?" in a single table. They list the entries of every online instance, sorted by
application and instance, with the instance linking to its own tab. Issues show their type, severity, module,
description and attributes. Alerts show their failure type, severity and message. Both show pending and total
occurrences, when they were first and last detected, and when they were last acknowledged. **Ack**
acknowledges one entry and **Acknowledge all** every entry listed. The tables refresh every 10 seconds, and the
counts on the Applications list catch up on SBA's next status poll. Each instance has the same two tables, for
that instance only, as the **Issues** and **Alerts** tabs of its Health section.

<!-- TODO: add screenshot docs/images/sba-issues-view.png - capture the top-level Issues view (navbar "Issues") with entries from at least two applications/instances: Service and Instance columns, severity badges, occurrences, detected and acknowledged columns, and the "Acknowledge all" button -->
![Spring Boot Admin – Issues across instances](docs/images/sba-issues-view.png "The top-level Issues view: active issues of every instance, with Service and Instance columns, type, severity, module, issue description, pending/total occurrences, first/last detected, last acknowledged, and Ack / Acknowledge all buttons")

<!-- TODO: add screenshot docs/images/sba-alerts-view.png - capture the top-level Alerts view (navbar "Alerts") with alerts from at least two instances, showing failure type, severity, message and the occurrence/detected/acknowledged columns -->
![Spring Boot Admin – Alerts across instances](docs/images/sba-alerts-view.png "The top-level Alerts view: pending alerts of every instance, with Service and Instance columns, failure type, severity, message, pending/total occurrences, first/last detected, last acknowledged, and Ack / Acknowledge all buttons")

A score tells you *that* an instance is in trouble, and the diagnostics tell you *why*. Each instance row on
the Applications list has three more buttons next to the health report one: **Thread Dump**, **Memory
Histogram** and **VM Report**. Each collects one through the instance's `diagnostics` endpoint (see
[On demand, through Actuator and Spring Boot Admin](#on-demand-through-actuator-and-spring-boot-admin)) and
shows it in a dialog. The dialog says when it was collected, how long it took and how large it is, and has
**Copy** and **Download** buttons. All requests go through SBA's own instance proxy, so the browser never
needs direct access to the monitored application.

<!-- TODO: add screenshot docs/images/sba-applications-diagnostics-actions.png - capture (zoomed) an instance row's action buttons: heart-pulse (health report), staggered bars (thread dump), column chart (memory histogram) and microchip (VM report), ideally hovering one to show its tooltip -->
![Spring Boot Admin applications list – diagnostics actions](docs/images/sba-applications-diagnostics-actions.png "An instance row's actions in the Applications list: Health report, Thread Dump, Memory Histogram and VM Report buttons next to SBA's own buttons")

<!-- TODO: add screenshot docs/images/sba-applications-thread-dump-dialog.png - click the thread dump button of an instance and capture the dialog: title with the application name, the instance URL, the "Collected at ... · in ... · size" line with Copy/Download, and the beginning of the dump -->
![Spring Boot Admin applications list – thread dump dialog](docs/images/sba-applications-thread-dump-dialog.png "The Thread Dump dialog opened from the Applications list: collection time, duration and size, Copy and Download buttons, and the jstack-style thread dump")

Once an operator has narrowed the problem down to one instance, the badges and the overview aren't enough to
diagnose it — the "Health Report" tab closes that gap by embedding that instance's own Argus HTML report (the
same report described above, with the full group/item breakdown, logs and environment) directly in SBA, without
leaving the SBA UI or needing separate access to the monitored application.

The tab opens on the **Summary** fragment: one card per resource (here `Service` and `Server`), each with its
score, the score of every group with a trend sparkline, and a **Worst Items** table naming the items responsible
for the score.

![Spring Boot Admin instance Health Report tab – Summary](docs/images/sba-health-report-tab-overview.png "An instance's detail page in SBA with the 'Health Report' tab (Insights group) open: the Summary fragment with the Service (4.6) and Server (5.9) cards, their group scores and trends, and the Worst Items tables")

External dependencies registered as resources get their own card. The example below shows a `Database` resource,
scored on its queries, transactions, connections, InnoDB and replication groups, with the worst item
(`Queries / Temporary Disk Tables`, 36.4%) called out.

![Spring Boot Admin instance Health Report tab – Database resource](docs/images/sba-health-report-tab-overview-database.png "The Summary fragment scrolled down to the Database resource card (5.6): Queries, Transactions, Connections, InnoDB and Replication groups with scores and trends, and the Worst Items table showing Queries / Temporary Disk Tables at 36.4%")

The **Health** fragment is the drill-down view: every group can be expanded into its items, each with its score
and the value it was computed from (e.g. `GC → Eden: 4.6, 181ms`, `CPU → System: 5.9, 8.7%`).

![Spring Boot Admin instance Health Report tab – Health](docs/images/sba-health-report-tab-health.png "The Health fragment in the SBA Health Report tab: Service and Server cards with expandable groups - JVM/GC expanded to Eden 4.6 (181ms) and Tenured 10 (0ms), Server/CPU expanded to Total, User, System, Nice and I/O Wait")

The **Logger** fragment explains the Warnings/Errors counters seen on the applications list: trend charts of
warnings and errors over time, followed by the table of alerts (level, message, failure type, total count,
acknowledged state) the log events were aggregated into.

![Spring Boot Admin instance Health Report tab – Logger](docs/images/sba-health-report-tab-logger.png "The Logger fragment in the SBA Health Report tab: Warnings and Errors trend bar charts, followed by the Alerts table (created/modified at, level, message, failure type, acknowledged, total count)")

> These screenshots are only examples, cropped from a much larger report. The tab embeds the complete HTML
> report described in [HTML report](#html-report), so every fragment is available there: Summary, Health,
> Services, Meters, Performance, Tasks, Diagnostics, Logger and Environment. You can move between them with the icon bar on
> the left. The resource cards depend on what the instance registers, so an application with a cache, broker
> or other dependency gets a card for each one, next to the `Service`, `Server` and `Database` cards shown
> here. Like the report screenshots above, these were taken from Heimdall in demo mode, so the scores and
> values are randomly generated.

The same diagnostics are available on each instance's detail page, as the last three tabs of its **Health**
section. **Thread Dump** and **VM Report** are collected as soon as the tab opens. **Memory Histogram** waits
for the **Collect** button, because it triggers a full GC. **Collect again** takes a fresh one, and the last
result of each instance stays in the tab (and in the dialog) until the page is reloaded.

* **Thread Dump**: the `jstack` format, with thread states, full stack traces, the locks each thread holds or
  waits for, and deadlock detection.
* **Memory Histogram**: the number of instances and bytes per class, largest first, the same output as
  `jmap -histo`.
* **VM Report**: `VM.info` (JVM version and flags, GC and heap layout, metaspace, code cache, OS, CPU and
  memory) followed by native memory usage by area, when native memory tracking is enabled.

<!-- TODO: add screenshot docs/images/sba-instance-thread-dump-tab.png - open an instance's details, Health section > "Thread Dump" tab; capture the sidebar (Report, Alerts, Issues, Thread Dump, Memory Histogram, VM Report) and the collected dump with its Collect again / Copy / Download buttons -->
![Spring Boot Admin instance Thread Dump tab](docs/images/sba-instance-thread-dump-tab.png "The Thread Dump tab of an instance's Health section: Collect again button, collection time/duration/size with Copy and Download, and the thread dump")

<!-- TODO: add screenshot docs/images/sba-instance-memory-histogram-tab.png - Health section > "Memory Histogram" tab after pressing Collect; capture the histogram header (num, #instances, #bytes, class name) and the top classes -->
![Spring Boot Admin instance Memory Histogram tab](docs/images/sba-instance-memory-histogram-tab.png "The Memory Histogram tab: the class histogram of live objects (instances and bytes per class, largest first)")

<!-- TODO: add screenshot docs/images/sba-instance-vm-report-tab.png - Health section > "VM Report" tab; capture the beginning of the VM Info section (JVM version, flags) and, if possible, scroll to the Native Memory section on an instance started with -XX:NativeMemoryTracking=summary -->
![Spring Boot Admin instance VM Report tab](docs/images/sba-instance-vm-report-tab.png "The VM Report tab: VM.info output (JVM version, flags, GC, heap, metaspace, code cache, OS) followed by native memory usage by area")

Together these mean a Spring Boot application only needs `argus-spring-actuator` (and, for a fleet view,
`argus-spring-sba` on the Spring Boot Admin server) to get health scores and reports surfaced without any
custom integration code.

## Requirements

* Java 21
* Maven (multi-module reactor build, see `pom.xml`)

## License

Apache License, Version 2.0 — see [LICENSE](LICENSE).
