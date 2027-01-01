# Argus

An opinionated self-monitoring & self-diagnostics library for JVM services.

Argus lives inside your application instead of beside it: every service that depends on it becomes able to
score its own health, describe the resources it depends on, capture logging events and issues as they
happen, and render all of that into a single, self-contained HTML report. When the host application is a
Spring Boot service, Argus also exposes the same information through Actuator and, if present, through
Spring Boot Admin.

## Contents

* [Introduction](#introduction)
* [Scope](#scope)
* [Getting started](#getting-started)
* [Core concepts](#core-concepts)
* [Self-diagnostics](#self-diagnostics)
* [Architecture](#architecture)
* [HTML report](#html-report)
* [Spring Boot integration](#spring-boot-integration)
  ([Spring Boot Admin walkthrough](docs/spring-boot-admin.md))
* [Configuration](#configuration)
* [Security](#security)
* [License](#license)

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
* **Self-healing** *(planned)* — beyond notifying administrators that a service is struggling, a service in a
  genuinely unrecoverable state (score below a configurable floor, just above `Health.MIN`) will be able to
  self-terminate rather than keep serving traffic in a broken state, relying on the surrounding orchestration
  engine (Kubernetes, a process supervisor, ...) to restart the instance. The `Health.Policy.RESTART_IF_NEEDED`
  item policy already marks the items meant to trigger it, but nothing acts on it yet.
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
  the time, with or without Spring Boot, and acts on its own health — for example by collecting a flight
  recording when CPU or memory runs hot.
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

## Getting started

### Requirements

* Java 21
* Maven 3.x
* For the Spring modules: Spring Boot 3.5 and, for the fleet view, Spring Boot Admin 3.5 (the build uses Spring
  Boot 3.5.16 and Spring Boot Admin 3.5.11).

Argus depends on other `net.microfalx` libraries (`lang`, `metrics`, `tracing`, `jvm`, `resource`, `registry`,
...), which are published to Maven Central and resolve without extra repositories.

### Building

Argus is currently at `1.0.0-SNAPSHOT` and isn't published yet. Build it and install it into your local Maven
repository:

```sh
mvn install
```

Add `-DskipTests` to skip the tests.

### Adding Argus to an application

Import the BOM once, so all Argus modules share one version:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>net.microfalx.argus</groupId>
            <artifactId>argus-bom</artifactId>
            <version>1.0.0-SNAPSHOT</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

Then add the modules you need. A **Spring Boot** service usually needs only the Actuator module, which brings
`argus-core`, `argus-logger`, `argus-diagnostics` and `argus-spring-core` (and through it `argus-report`) with it:

```xml
<dependency>
    <groupId>net.microfalx.argus</groupId>
    <artifactId>argus-spring-actuator</artifactId>
</dependency>
```

Expose the Argus endpoints next to `health`, and show the health details so Spring Boot Admin can read them
(secure them first, see [Security](#security)):

```properties
management.endpoints.web.exposure.include=health,info,resource,healthevents,issues,alerts,diagnostics,workloads
management.endpoint.health.show-details=when-authorized
```

Each Argus health indicator can be turned off like any Actuator indicator, with
`management.health.<name>.enabled=false`, where `<name>` is `health` or `logger`.

Two parts are left to the application:

* **Serving the HTML report.** `argus-spring-core` defines the
  [`ReportController`](spring/core/src/main/java/net/microfalx/argus/spring/report/ReportController.java) contract
  (served at `/support/report`, the path `HealthHealthIndicator` advertises) and a `ReportHelper` that does the
  rendering. The application implements the controller and decides who may see the report:

  ```java
  @RestController
  @RequestMapping(ReportController.PATH)
  public class MyReportController implements ReportController {

      private final ReportHelper helper = new ReportHelper(
              () -> ReportService.getInstance().createReport(),
              token -> { if (!isAllowed(token)) throw new SecurityException("Not allowed"); });

      @Override
      public ResponseEntity<StreamingResponseBody> home(boolean dynamic, boolean secure, String token, String theme,
                                                        String navTheme, boolean navCollapsed) {
          return helper.home(dynamic, secure, token, theme, navTheme, navCollapsed);
      }

      @Override
      public ResponseEntity<StreamingResponseBody> fragment(String id, boolean dynamic, boolean secure, String token) {
          return helper.fragment(id, dynamic, secure, token);
      }
  }
  ```

  The `argus-spring-deploy` [`ReportController`](spring/deploy/src/main/java/net/microfalx/argus/spring/deploy/ReportController.java)
  is a complete example: it accepts logged-in users and requests carrying the report token.
* **Signaling that the application is ready.** Some services wait for it before they start (the startup
  diagnostics baseline, the startup report). Call `ServiceLocator.current().ready()` once the application has
  started, for example from an `ApplicationStartedEvent` listener, as
  [`ArgusApplicationListener`](spring/deploy/src/main/java/net/microfalx/argus/spring/deploy/ArgusApplicationListener.java)
  does.

To see the health of a **fleet**, add `argus-spring-sba` to your Spring Boot Admin server, or run
`argus-spring-deploy`, a ready-made Spring Boot Admin server with Argus included (see
[Architecture](#architecture)). The monitored services register with it as usual, through
`spring-boot-admin-starter-client` or discovery.

### Using Argus from code

The services are singletons, available with or without Spring:

```java
HealthService healthService = HealthService.getInstance();
Health health = healthService.getHealth(Health.Type.INSTANCE);
System.out.println(health.getScore() + " " + health.getSeverity());
System.out.println(health.getReport());
```

Report a problem the code detected itself as an [issue](#issues-and-alerts). Repeated registrations of the same
issue are merged:

```java
Issue.create(Issue.Type.CAPACITY, "Order Queue")
        .withSeverity(Issue.Severity.HIGH)
        .withDescription("The order queue is almost full")
        .withAttribute("queue", "orders")
        .register();
```

Add your own checks to the health score with a [`HealthContributor`](#healthcontributor-and-healthservice). Each
measured value is scored against a pair of thresholds (warning, error):

```java
@Provider
public class OrderQueueHealthContributor extends AbstractHealthContributor {

    private static final Thresholds QUEUE_USAGE = Thresholds.create("Queue Usage", 75f, 90f, Unit.PERCENT)
            .withId("orders.queue.usage").withGroup("Orders");

    @Override
    public String getName() {
        return "Orders";
    }

    @Override
    public boolean supports(Resource.Type type) {
        return type == Resource.Type.SERVICE;
    }

    @Override
    public void update(Health health) {
        health.getGroup("Orders").update(asPercentageItem(QUEUE_USAGE, queue.getUsage()));
    }

    @Override
    public Collection<Thresholds> getThresholds() {
        return List.of(QUEUE_USAGE);
    }
}
```

Contributors annotated with `@Provider` (`net.microfalx.lang.annotation.Provider`) are discovered from the
classpath. Register others with `HealthService.getInstance().register(contributor)`.

## Core concepts

### Health

[`Health`](api/src/main/java/net/microfalx/argus/api/Health.java) is the central concept of the library: a
rating assigned to something (a resource, a service instance, an entire site) to represent how healthy it
is. A `Health` instance is a tree of named **groups** (e.g. "JVM" → "Memory" → "Eden") whose leaves are
**items**, each with a score between `Health.MIN` (1, completely faulty) and `Health.MAX` (10, completely
healthy):

```
 Score:       10 -------- 7 -------- 4 -------- 1
 Thresholds:           warning     error
 Areas:         healthy    impacted    faulty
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
and exposes them (via the `registry` library) alongside any resources a service chooses to register for its
external dependencies (`DATABASE`, `CACHE`, `BROKER`, `STORAGE`, `SEARCH` or `OTHER`). Every resource carries a read-only `Health` snapshot and
can nest child **instances** (e.g. a clustered service's individual replicas, or a database's read replicas)
so a single `Resource` can represent both an individual instance and the aggregate of a whole fleet.

### Health events

A health score describes the present. Once a resource recovers, the evidence of what went wrong is gone
from it. A [`Health.Event`](api/src/main/java/net/microfalx/argus/api/Health.java) keeps that history: an
immutable record of a resource **crossing a threshold**, so the unhealthy periods of each resource survive
the recovery and can be counted, timed and reported on later.

Events are based on the three `Health.Area`s, delimited by the `WARNING` and `ERROR` thresholds
(`HEALTHY`, `IMPACTED`, `FAULTY`). Every event has a `Health.Event.Kind`:

* `DEGRADATION` - the health got worse (`HEALTHY -> IMPACTED`, `IMPACTED -> FAULTY` or `HEALTHY -> FAULTY`);
* `RECOVERY` - the health got better (`FAULTY -> IMPACTED`, `IMPACTED -> HEALTHY` or `FAULTY -> HEALTHY`).
  A recovery is not necessarily a return to healthy: `FAULTY -> IMPACTED` is a (partial) recovery.

The events of one unhealthy period form an **episode**: it starts with a degradation from `HEALTHY` and ends
with a recovery to `HEALTHY`, with any escalations and partial recoveries in between. Every event of an episode
carries the same `episodeId` (the id of the event which started it), so the duration of an episode is the time
between its first and its last event, and an episode without a recovery is still **ongoing**.

An event holds:

* a unique id, the episode id and a timestamp (`Timestampable<LocalDateTime>`, the time the health was calculated);
* the kind and the areas before and after the crossing (`from`, `to`);
* the `Health.Type` (`scope`) and the overall score (and therefore its `Health.Severity`);
* the score of every **top-level group**, in group order;
* the **N lowest-scoring items** with issues (3 by default), ordered worst first. Each item keeps its
  name, group, score, value and description, but not its trend or thresholds, so an event stays small.
  A degradation shows what caused it; a recovery to healthy usually has no items.

An event is independent of what it describes: it carries no resource type and no reference to the
`Health` it came from (create one with `Health.toEvent(from, episodeId)` or
`Health.Event.create(health, from, episodeId, maxItems)`). The resource type comes from **where it is stored**:
`HealthService` keeps a separate store for each `Resource.Type` (`health_event_service`, `health_event_server`, ...).

How events are recorded:

* every time `HealthService` calculates the health of a resource type (every 30 seconds), it compares the area
  of the score with the last recorded area; scores which are not available (`Health.NA`) are ignored;
* to avoid a pair of events on every calculation when a score hovers around a threshold, a new area must be
  seen in **2 consecutive calculations** before an event is recorded; the event describes the health at the
  time of the confirmation;
* the last recorded area and the open episode are **restored from the store** on startup, so a restart neither
  starts a new episode for a resource which was already unhealthy, nor loses the recovery of one which recovered
  while the service was down (the recovery is recorded at the first calculation after the restart, and the
  episode duration includes the downtime);
* events are kept for **30 days**.

Query them by resource type, optionally within a time interval:

```java
HealthService healthService = HealthService.getInstance();
Collection<Health.Event> all = healthService.getEvents(Resource.Type.SERVER);
Collection<Health.Event> lastDay = healthService.getEvents(Resource.Type.SERVER,
        LocalDateTime.now().minusDays(1), LocalDateTime.now());
```

The [HTML report](#html-report) rebuilds the episodes from the events and counts and times them per resource,
per group and per item (see the Summary and Health fragments).

Outside the process, `argus-spring-actuator` exposes them through the `healthevents` endpoint
(`GET /actuator/healthevents`, optionally `?since=<ISO-8601 instant>` and `?type=<resource type>`), each event
tagged with its resource type, its timestamp with an offset and a one-line summary. `argus-spring-sba` polls it
and shows the events in the Spring Boot Admin **Journal**, as `HEALTH_DEGRADED` / `HEALTH_RECOVERED` entries
next to the `STATUS_CHANGED` (`UP`/`DOWN`) ones (see [Spring Boot integration](#spring-boot-integration)).

```json
[
  {
    "id": "9374a319-b1ca-49f1-9353-fbd9778e7f78",
    "episodeId": "9374a319-b1ca-49f1-9353-fbd9778e7f78",
    "kind": "DEGRADATION",
    "resource": "DATABASE",
    "scope": "RESOURCE",
    "from": "HEALTHY",
    "to": "IMPACTED",
    "score": 5.4,
    "severity": "HIGH",
    "episodeStart": true,
    "episodeEnd": false,
    "createdAt": "2026-12-16T16:53:12.046-05:00",
    "summary": "Database health degraded from HEALTHY to IMPACTED (score 5.4), worst: Connections 3.1",
    "groups": { "Connections": 5.4 },
    "items": [
      { "name": "Connections", "group": "Pool", "score": 3.1, "value": 95.0, "description": "95% of the pool in use" }
    ]
  }
]
```

![Spring Boot Admin Journal with health events](docs/images/sba-journal-health-events.png "The SBA Journal: HEALTH_DEGRADED and HEALTH_RECOVERED entries listed next to the REGISTERED, STATUS_CHANGED and ENDPOINTS_DETECTED instance events")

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

Each diagnostic is stored under the application's variable directory (`diagnostics/<type>/`), together with
its metadata: when it started, how long it took, its size, its status and a description of why it was
collected.

### Collected automatically

Argus collects two kinds of diagnostics without being asked:

* **A startup baseline.** Once the application is ready, Argus takes a heap histogram and a VM report. A later
  diagnostic then has something to be compared with: "the heap has 3 million more `byte[]` than at startup"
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
running. A collected diagnostic is also kept by `DiagnosticsService`, so it shows up in the report like any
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
| `database`             | `argus-database`           | Health contributors for databases: `DataSourceHealthContributor` scores the service's connection pool (usage, pending threads, acquire time, timeouts, leaks, connectivity) and `DatabaseHealthContributor` the database server itself (MySQL only for now: global status, InnoDB, transactions, statement latency, replication), as a `DATABASE` resource. |
| `cache` / `broker`     | `argus-cache` / `argus-broker` | Reserved for health contributors for caches and message brokers; currently empty. |
| `logger`               | `argus-logger`             | Captures logging events (Logback-based) and turns them into `LoggerEvent`s/alerts, independent of the logging framework the host application uses. |
| `report`               | `argus-report`             | Builds the self-contained HTML report (Thymeleaf-based) out of pluggable fragments; also schedules and sends the report by email/notification. |
| `spring/core`          | `argus-spring-core`        | Spring Boot bootstrapping glue: indexes Spring-managed services, and registers Spring/Hibernate/JPA/Security-aware object-size estimators so JVM memory diagnostics correctly account for framework object overhead. |
| `spring/actuator`      | `argus-spring-actuator`    | Exposes `Health` and log counters through Spring Boot Actuator health indicators, and adds the `resource`, `healthevents`, `issues`, `alerts` and `diagnostics` endpoints. |
| `spring/sba`           | `argus-spring-sba`         | Spring Boot Admin server-side UI extensions: health badges and filters on the wallboard/applications views, Issues and Alerts views, a "Health" section per instance (report, issues, alerts, thread dump, memory histogram, VM report), and the health events in the Journal. |
| `spring/deploy`        | `argus-spring-deploy`      | A ready-to-run Spring Boot Admin server with `argus-spring-sba` included, packaged as a container image. It monitors itself with Argus, serves its own HTML report, and is configured through environment variables (`SBA_USERNAME`, `SBA_PASSWORD`, `SBA_PUBLIC_URL`, `ARGUS_REPORT_TOKEN`, ...; see its [`application.properties`](spring/deploy/src/main/resources/application.properties)). |
| `web`                  | `argus-web`                | Reserved for a future first-class web UI; currently an empty placeholder module depending on `core`. |
| `monitor`              | `argus-monitor`            | Placeholder, currently excluded from the build. |
| `bom`                  | `argus-bom`                | Bill of materials for consumers that want to align versions across the Argus modules. |

Outside the Maven build, [`grafana/docker`](infra/grafana/README.md) holds a Docker Compose stack (Grafana,
Prometheus, Loki, Tempo and Alloy) for the metrics, logs and traces of services that run Argus.

A typical dependency direction is `api` ← `core` ← `report`/`logger`, with the `spring/*` modules layering
Spring Boot auto-configuration on top of `core`/`api` without the rest of the stack needing to know Spring
exists.

## HTML report

The `report` module renders a single, self-contained HTML page (Thymeleaf templates, offline-capable —
CSS/JS can be inlined instead of loaded from a CDN) that is organized into independent **fragments**, each
contributed by a `Fragment.Provider` and rendered in isolation so one failing fragment doesn't take down the
rest of the report. The report can be generated on demand, on a daily schedule, or automatically when issues
of a given severity are detected or the health of the service is
above high (`ReportService`/`ReportSettings`), and — when a password is configured —
encrypted into a zip before being sent.

> The screenshots below are taken from **Heimdall**, a Spring Boot service that embeds Argus, running in
> **demo mode**: they exist purely to show how
> each fragment renders, and every score, metric and log entry shown is randomly generated rather than
> pulled from a real, running system.

![Argus HTML report overview](docs/images/report-overview.png "Full HTML report open in a browser: left-hand fragment navigation (Summary, Health, Services, Meters, Performance, Tasks, Workloads, Diagnostics, Logger, Environment) with the Summary fragment selected")

Current sections, in display order:

1. **Summary** — headline numbers for the reporting interval, which includes the summary of the health, the health degradations, Issue Types, Pending Alerts and the state of the application services and workloads.

   ![Report – Summary fragment](docs/images/report-section-summary.png "The report's Summary fragment: headline counters for the reporting interval (issues by severity, resource/service counts, ...)")

2. **Health** — the service and server `Resource`s with their computed `Health`.

   ![Report – Health fragment](docs/images/report-section-health.png "The report's Health fragment, showing the SERVICE and SERVER resources with their health score, severity and the group/item breakdown behind it")

   Both the Summary (the body of the report email) and the Health fragment include a **Degradations**
   table when any [degradation episode](#health-events) overlaps the reporting interval, including episodes
   which started before it or are still ongoing. The table counts them at three levels:

   | Level    | Counts                                                                                     |
   |----------|--------------------------------------------------------------------------------------------|
   | Resource | episodes of the resource (e.g. *Server (host-01)*), marked *Ongoing* if it did not recover |
   | Group    | episodes in which the top-level group scored below `Health.WARNING` in a degradation       |
   | Item     | episodes in which the item was among the lowest-scoring items of a degradation             |

   Each level also shows the **duration**: the time spent unhealthy in those episodes, clipped to the
   reporting interval, and when the episodes (for groups and items, the degradations which involved them)
   were first and last detected. A group or an item is counted once per episode, even if it was part of
   several degradations (escalations) of that episode.

   Groups and items are sorted by count, highest first, so the parts of a resource that degrade most often
   come first. Item counts only include items that made a degradation's lowest-scoring list (3 by
   default), so they show *what* degrades most often rather than every item that was ever below
   `WARNING`.

   <!-- TODO: add screenshot docs/images/report-section-degradations.png -->
   ![Report – Degradations](docs/images/report-section-degradations.png "The Degradations table in the Summary/Health fragment: number and duration of degradation episodes in the reporting interval per resource, per health group and per item")

3. **Services** — registered services/resources, their metadata and core metrics (memory, events, tasks, etc).

   ![Report – Services fragment](docs/images/report-section-services.png "The report's Services fragment: registered services/resources and their metadata (id, group, instances)")

4. **Meters** — application metrics collected during the interval (timers, summaries, counters, etc).

   ![Report – Meters fragment](docs/images/report-section-meters.png "The report's Meters fragment: application metrics collected during the reporting interval")

5. **Performance** — timing/performance statistics.

   ![Report – Performance fragment](docs/images/report-section-performance.png "The report's Performance fragment: timing/performance statistics for the reporting interval")

6. **Tasks** — scheduled/background task status.

   ![Report – Tasks fragment](docs/images/report-section-tasks.png "The report's Tasks fragment: scheduled/background task status")

7. **Workloads** — the work performed by the service (web requests, jobs, messages): what is in flight now, the
   last 5 minutes (averages for the work in flight, counts for the finished work) and the totals since startup. A
   `-` means the metric is not available (or not sampled yet).

8. **Diagnostics** — diagnostics collected during the interval (flight recordings, histograms, dumps, VM
   reports, ...), grouped by type, each with its status, the reason it was collected, and its content or text
   summary. See [Self-diagnostics](#self-diagnostics).

   <!-- TODO: add screenshot docs/images/report-section-diagnostics.png -->
   ![Report – Diagnostics fragment](docs/images/report-section-diagnostics.png "The report's Diagnostics fragment: diagnostics collected during the reporting interval, grouped by type, with status, reason and an expandable summary")

9. **Logger** — captured log events and alerts.

   ![Report – Logger fragment](docs/images/report-section-logger.png "The report's Logger fragment: captured log events and alerts (with severity and occurrence count)")

10. **Environment** — environment/system information.

    ![Report – Environment fragment](docs/images/report-section-environment.png "The report's Environment fragment: environment/system information (JVM, OS, application build info)")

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
    * `LoggerHealthIndicator`, which publishes the warning/error log counters as health details (the
      Applications list reads its log counters from there).
    * `UptimeInfoContributor`, which adds `uptime` to the `info` endpoint: `startedAt` (ISO-8601) and `duration`
      (human-readable, e.g. `3d 4h`). Turn it off with `management.info.uptime.enabled=false`.
    * A custom `resource` Actuator endpoint that exposes every registered `Resource`, grouped by type.
    * A `healthevents` endpoint that lists the [health events](#health-events) (degradations and recoveries)
      of every resource type, oldest first; `?since=` returns only the newer ones and `?type=` one resource type.
    * `issues` and `alerts` endpoints: `GET` lists the active issues (most severe first) or the pending alerts,
      `POST` acknowledges all of them, `POST /{id}` acknowledges one. They must be exposed for Spring Boot Admin
      to show the Issues/Alerts views, counts and badges; issues and alerts are not listed under `health`.
    * A `diagnostics` endpoint that collects a thread dump, memory histogram or VM report on demand (see
      [On demand, through Actuator and Spring Boot Admin](#on-demand-through-actuator-and-spring-boot-admin)).
* **`argus-spring-sba`** adds Spring Boot Admin server-side UI extensions (plain JS/CSS dropped into
  `META-INF/spring-boot-admin-server-ui/extensions`, auto-loaded by SBA):
    * Health badges overlaid on the wallboard hexagons and on the applications list, both service-level
      (worst score across instances) and per-instance, without modifying SBA's own Vue components. Hovering a
      badge lists the worst items behind the score.
    * Warnings/Errors log-event counters (startup/5m/1h/24h) on each instance row and application group, colored by
      severity.
    * The uptime of each instance, above its version on the Applications list.
    * Pending Issues/Alerts counts on each instance row and application group, and an **All / Impacted /
      Faulty** filter on the Applications list.
    * Top-level **Issues** and **Alerts** views, next to Applications, listing the entries of every instance,
      with acknowledgement.
    * Instance actions on the Applications list: the health report overview, plus **Thread Dump**, **Memory
      Histogram**, **VM Report** and **Report** (the application's own HTML report), each shown in a dialog.
    * A "Health" section on each instance's detail page with Report, Alerts, Issues, Thread Dump, Memory
      Histogram and VM Report tabs; Report embeds the application's own HTML report in an iframe, using the
      `reportPath` detail published by `HealthHealthIndicator`. The SBA server pulls the report from the application
      and streams it to the browser (`/argus/instances/{id}/report`), so an SBA served over HTTPS can show the
      reports of internal HTTP applications, which only the server needs to reach. The report is requested from the
      service URL of the instance, or from its `report-base-url` metadata when the server cannot use that one, and
      has to start within `spring.boot.admin.monitor.timeout.report` (`60s`).
    * Health events in the **Journal**: a server-side collector polls the `healthevents` endpoint of every
      instance (through SBA's own instance client, so with the same credentials) and the events show up as
      `HEALTH_DEGRADED` / `HEALTH_RECOVERED` entries next to the instance events, live and filterable by type;
      expanding one shows the event (summary, areas, score, group scores and the worst items). They are merged
      only into the Journal's feed (`/instances/events`), never into SBA's event store, so they do not affect the
      instances or the notifiers. The applications persist their events, so the SBA keeps them only in memory and
      loads them again after a restart. Configured with `argus.sba.health-events.*`: `enabled` (`true`),
      `interval` (`30s`), `timeout` (`10s`), `history` (`7d`, how far back to load) and `max-events` (`100` per
      instance).

![Spring Boot Admin wallboard with health badges](docs/images/sba-wallboard-health-badges.png "SBA Wallboard view: application hexagons, each overlaid with an Argus Health badge (score pill, plus avg/max when the application has multiple instances)")

A walkthrough of each view, with screenshots, is in [docs/spring-boot-admin.md](docs/spring-boot-admin.md).

Together these mean a Spring Boot application only needs `argus-spring-actuator` (and, for a fleet view,
`argus-spring-sba` on the Spring Boot Admin server) to get health scores, issues, alerts and diagnostics
surfaced. The only code it adds is the report controller and the "ready" signal described in
[Getting started](#adding-argus-to-an-application).

## Configuration

Argus is configured in code, not through Spring properties: each service holds an immutable settings object.
Read the current one, change it with its `with...` methods, and set it back:

```java
HealthService healthService = HealthService.getInstance();
healthService.setSettings(healthService.getSettings()
        .withScrapeInterval(Duration.ofSeconds(30))
        .withReportToken(System.getenv("ARGUS_REPORT_TOKEN")));

ReportService reportService = ReportService.getInstance();
reportService.setSettings(reportService.getSettings()
        .withEnabled(true)
        .withRecipients("ops@example.com")
        .withPassword(System.getenv("ARGUS_REPORT_PASSWORD")));
```

A Spring Boot application usually does this once, at startup, from its own properties, as
[`ArgusApplicationListener`](spring/deploy/src/main/java/net/microfalx/argus/spring/deploy/ArgusApplicationListener.java)
does for `argus.report.token`.

### Health ([`HealthSettings`](api/src/main/java/net/microfalx/argus/api/HealthSettings.java))

| Setting          | Default    | Meaning                                                                                     |
|------------------|------------|---------------------------------------------------------------------------------------------|
| `scrapeInterval` | 10 seconds | How often metrics are scraped and the health is recalculated.                               |
| `healthInterval` | 5 minutes  | The window of data points the health (and its trend) is calculated from.                    |
| `reportToken`    | not set    | A secret that gives access to the HTML report without logging in (see [Security](#security)). |

### Report ([`ReportSettings`](report/src/main/java/net/microfalx/argus/report/ReportSettings.java))

| Setting                      | Default                 | Meaning                                                                  |
|------------------------------|-------------------------|--------------------------------------------------------------------------|
| `enabled`                    | `false`                 | Whether reports are sent at all.                                         |
| `onBoot`                     | `false`                 | Send a report when the application starts.                               |
| `onNotice`                   | `false`                 | Send a report when a notice is detected.                                 |
| `dailySchedule`              | `0 0 0 * * ?` (midnight)| CRON schedule of the daily report.                                       |
| `withIssuesSchedule`         | every 6 hours           | CRON schedule of the report sent while the application has issues.      |
| `withCriticalIssuesSchedule` | every 15 minutes        | CRON schedule of the report sent while the application has critical issues or the health of the service is critical. |
| `highIssuesThreshold`        | `10`                    | Number of non-critical issues that triggers the issues report.           |
| `criticalIssuesThreshold`    | `1`                     | Number of critical issues that triggers the critical report.             |
| `recipients`                 | all admins              | Comma-separated email addresses that receive the report.                 |
| `password`                   | a built-in default      | Password of the encrypted zip the report is sent in; empty disables encryption. **Change it** (see [Security](#security)). |
| `systemName` / `systemVersion` | hostname / not set    | How the application is named in the report.                              |
| `reportTheme` / `summaryTheme` | `LIGHT` / `DARK`      | Themes of the full report and of the summary (email body).               |

### Logging ([`LoggerSettings`](api/src/main/java/net/microfalx/argus/api/LoggerSettings.java))

| Setting                     | Default       | Meaning                                                                        |
|-----------------------------|---------------|--------------------------------------------------------------------------------|
| `directory`                 | auto-detected | Where log files are written. Also the `argus.logger.directory` system property. |
| `fileCount` / `fileSize`    | 5 / 20 MB     | Number and size of the rolled log files per appender.                          |
| `debug` / `trace`           | `false`       | Log `DEBUG` / `TRACE` statements across all appenders.                         |
| `application` / `process`   | not set       | Names sent to external log aggregation systems.                                |
| `syslog` / `gelf`           | not set       | Forward log events (only alerts, by default) to a Syslog or GELF receiver.     |

Set the `argus.logger.lazy` system property to `true` to have the logger service capture events but not store
or process them until its settings are set; `argus-spring-deploy` uses it to configure logging before the
application has started.

## Security

Argus exposes what a service knows about itself, and some of it is sensitive. Before enabling it in
production:

* **Secure the Actuator endpoints.** Expose `resource`, `healthevents`, `issues`, `alerts` and `diagnostics` only to
  authenticated users, or only to the Spring Boot Admin server. `diagnostics` returns thread dumps (thread
  names, stack traces) and VM reports (JVM flags and the command line, which can contain secrets). A memory
  histogram **triggers a full GC**, so an open endpoint is also an easy way to pause the service. `POST` on
  `issues` and `alerts` acknowledges entries, which changes the health score.
* **Protect the HTML report.** It includes the environment, logs and the full health breakdown. Your
  `ReportController` decides who may see it. If `HealthSettings.reportToken` is set, a request that carries it
  (`?token=...`) is let in without logging in, so use a long random value and treat it as a secret. Add
  `secure=true` to mask sensitive values. `HealthHealthIndicator` publishes the token in the health details
  only to requests from the local machine.
* **Framing.** The report is served with `Content-Security-Policy: frame-ancestors *`, so Spring Boot Admin
  can embed it. Any site can therefore frame it. Keep it behind authentication.
* **Change the report password.** Emailed reports are encrypted with `ReportSettings.password`, which has a
  built-in default that is the same for every installation. Set your own, or the encryption protects nothing.
* **Spring Boot Admin.** `argus-spring-deploy` disables security when `SBA_PASSWORD` is not set (it logs a
  warning). Always set it outside a local setup.

## License

Apache License, Version 2.0 — see [LICENSE](LICENSE).
