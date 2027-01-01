# Spring Boot Admin walkthrough

A tour of what `argus-spring-sba` adds to Spring Boot Admin, view by view. See
[Spring Boot integration](../README.md#spring-boot-integration) for the modules and how to set them up.

> These screenshots were taken from **Heimdall**, a Spring Boot service that embeds Argus, running in demo mode:
> every score, metric and log entry shown is randomly generated.

## Wallboard

The Wallboard is SBA's fleet-wide, at-a-glance view (one hexagon per application). Overlaying the Argus
health score there means an operator can spot a degraded application without opening it — the badge shows
the worst instance score, plus the average/max when the application has more than one instance.

Wherever a health score is shown (Wallboard, Applications list, Servers view, health report dialog), it is followed by
its **trend** over the last 5 minutes. The arrow shows where the score is going, and hovering it also tells whether that
is good or bad:

| Glyph | Trend |
|-------|-------|
| `⇈` / `↑` / `↗` | sharply rising / rising / slightly rising (improving) |
| `→` / `↕` | stable / fluctuating |
| `↘` / `↓` / `⇊` | slightly falling / falling / sharply falling (worsening) |

There is no glyph while there are not enough scores to calculate a trend. When the score is the worst one across
several instances, the trend belongs to that same instance.

![Spring Boot Admin wallboard with health badges](images/sba-wallboard-health-badges.png "SBA Wallboard view: application hexagons, each overlaid with an Argus Health badge (score pill, plus avg/max when the application has multiple instances)")

## Applications list

The Applications list is where an operator drills from "something is degraded" into "which application and
which instance." The same badge is repeated at both levels — next to the application group title (aggregated)
and next to each instance row (individual) — so the worst-scoring instance is identifiable without opening
every instance's own page.

![Spring Boot Admin applications list with health badges](images/sba-applications-health-badges.png "SBA Applications list, grouped by application: a Health badge next to each application group title (worst score across instances) and, on each instance row, the Warnings/Errors counters followed by the instance's Health badge")

The **uptime** of an instance is shown above its version (e.g. `Uptime: 3d 4h`), and hovering it shows when the instance
was started. It comes from the `info` endpoint, which must be exposed.

Each instance row also shows two counters before its Health badge: **Warnings** and **Errors**, the number of
`WARN`/`ERROR` log events captured by the `logger` module. Each counter is a group of four numbers, one per time
window — **since startup / last 5 minutes / last hour / last 24 hours** — so an operator can tell at a glance
whether a problem is old (only the startup count is high) or happening right now (the 5m/1h counts are rising).
Each number is colored by the score of the matching `Logger` health item (green = healthy, yellow = with issues,
red = faulty), the same items that feed the instance's health score. Hovering the counters shows a tooltip that
explains the order of the windows. The application group title shows the sum over its instances, and its tooltip lists
the counts of each instance. The thresholds behind the colors apply to one instance, so a sum has the color of the
instance with the highest count in that window.

The 5m, 1h and 24h counts are followed by an arrow when the number of events has a clear **trend** within that window:
red and pointing up when it is getting worse (more events), green and pointing down when it is getting better (fewer
events). As everywhere else, the arrow shows where the value is going and the color whether that is good or bad.
Nothing is shown when the trend is stable, fluctuating or not known yet, and hovering an arrow describes it. An
application group title shows the trend of the instance with the highest count in that window.

Each instance row also shows the used and maximum memory of the **Tenured** pool of its JVM and, under it, the
**Resident** memory: all the memory the process holds (heap, metaspace, threads, buffers, etc) out of the maximum memory
available to it, which is the container limit or, without one, the physical memory of the server. Resident is not shown
for applications with an older Argus, which do not publish that maximum. Each usage is followed by the glyph of its trend over the last 5 minutes: a red up arrow when it grows, a green down arrow when it
shrinks, gray when it is stable or fluctuating. Nothing is shown while the trend is not known yet.

![Warnings/Errors counters tooltip](images/sba-applications-health-badges-logger-tooltip.png "Instance row in the SBA Applications list: Warnings 12/1/13/13 and Errors 0/0/2/2, colored per window, with the tooltip 'Counts for: startup/5m/1h/24h'")

The Health badge itself has a tooltip too: hovering it lists the **worst items** — the few health items with the
lowest scores, each with its group path, score and the value behind it (e.g. `JVM/GC/Eden: 5.1 (162ms)`). This
answers "what is the problem, and why is the score low?" without opening anything. On an application group badge
the tooltip shows the worst items of the worst-scoring instance.

![Health badge tooltip with worst items](images/sba-applications-health-badges-worst-items.png "Hovering an instance Health badge (5.1): a tooltip listing the worst items - JVM/GC/Eden 5.1 (162ms), Logger/Warning/Startup 5.6 (12), Logger/Warning/Last 1h 6.8 (12)")

For the full picture, each instance can open its health report overview by clicking the button with the "heart"
icon. It shows the whole group/item tree as plain text, with each score colored by severity, so the operator can
see right away which component(s) brought the score down without leaving the applications list.

![Spring Boot Admin applications list with health overview](images/sba-applications-health-overview.png "Health Report overlay for the heimdall instance (score 5.1): the full report as an indented tree - JVM (Memory, GC, File System, Other), Alerts, Issues, Logger - each item with its colored score and the value behind it")

Next to these counters, **Requests** and **Pending** show the work an instance is doing, taken from its
`workloads` endpoint: web requests, and any other workload (jobs, messages) the service registers. **Requests**
counts what is **active / finished / failed or rejected** and **Pending** what is **waiting / queued**: started but
waiting to continue, and not started because there is no free worker. All of them are over the **last 5 minutes**,
like the health score; active, waiting and queued are averages of samples taken every 30 seconds. The application
group title shows the sum over its instances. Hovering a row explains the order of the values and lists them per
workload (on an instance) or per instance (on an application), together with the whole picture: what is in flight now
and what finished since startup. A `-` means the metric is not available (or not sampled yet, right after startup).

When the fleet is large, the healthy instances are mostly noise. The toolbar of the Applications list gets an
**All / Impacted / Faulty** filter on the health score. **Impacted** keeps instances in the warning (yellow)
range, **Faulty** those in the error (red) range. An application stays visible while at least one of its
instances matches, and an expanded application only shows the matching instances. Each option shows how many
instances it matches. The filter works on top of SBA's own text filter, and the browser remembers the choice.

![Spring Boot Admin applications list – score filter](images/sba-applications-score-filter.png "The All / Impacted / Faulty filter in the Applications list toolbar, with Faulty selected: only applications with an instance in the red range are listed")

Instances also show their pending **Issues** and **Alerts**: a count per instance, summed on the application
group title, colored by the highest severity among them. Hovering a count lists the first entries, and clicking
it opens the matching tab of that instance.

![Spring Boot Admin applications list – pending issues and alerts](images/sba-applications-pending-badges.png "Issues and Alerts counts on an application group title (summed) and on its instance rows, colored by severity, with the tooltip listing the pending issues of one instance")

## Issues and Alerts views

The **Issues** and **Alerts** views, in the top navigation bar next to Applications, answer "what is wrong
across the whole fleet?" in a single table. They list the entries of every online instance, sorted by
application and instance, with the instance linking to its own tab. Issues show their type, severity, module,
description and attributes. Alerts show their failure type, severity and message. Both show pending and total
occurrences, when they were first and last detected, and when they were last acknowledged. **Ack**
acknowledges one entry and **Acknowledge all** every entry listed. The tables refresh every 10 seconds, and the
counts on the Applications list follow right away. Each instance has the same two tables, for
that instance only, as the **Issues** and **Alerts** tabs of its Health section.

![Spring Boot Admin – Issues across instances](images/sba-issues-view.png "The top-level Issues view: active issues of every instance, with Service and Instance columns, type, severity, module, issue description, pending/total occurrences, first/last detected, last acknowledged, and Ack / Acknowledge all buttons")

![Spring Boot Admin – Alerts across instances](images/sba-alerts-view.png "The top-level Alerts view: pending alerts of every instance, with Service and Instance columns, failure type, severity, message, pending/total occurrences, first/last detected, last acknowledged, and Ack / Acknowledge all buttons")

## Servers view

The **Servers** view, in the top navigation bar, has a row per server (host) the monitored instances run on, with its
CPU, memory, swap, disk, load and health. The CPU, memory, disk and load values are followed by the glyph of
their trend over the last 5 minutes: a red up arrow when the usage grows, a green down arrow when it shrinks, gray when
it is stable or fluctuating. Hovering a glyph describes it. A glyph is missing when the trend is not
known yet or the application does not publish it.

## Health events in the Journal

SBA's **Journal** lists what happened to each instance: registrations, endpoint detection and the
`STATUS_CHANGED` events, which only say `UP` or `DOWN`. Argus adds its [health events](../README.md#health-events)
to the same list. Each time the score of a resource crosses the warning or error threshold, an entry appears:
`HEALTH_DEGRADED` when the health gets worse (`HEALTHY -> IMPACTED`, `IMPACTED -> FAULTY`) and `HEALTH_RECOVERED`
when it gets better. The degradations that stay above `DOWN` now leave a trace, and the "Event" filter can show
just them. Expand an entry to see the event: its summary (for example *Database health degraded from HEALTHY to
IMPACTED (score 5.4), worst: Connections 3.1*), the resource type, the areas before and after, the score, the
episode it belongs to, the score of each group and the lowest scored items.

<!-- TODO: add screenshot docs/images/sba-journal-health-events.png -->
![Spring Boot Admin – Journal with health events](images/sba-journal-health-events.png "The Journal: HEALTH_DEGRADED and HEALTH_RECOVERED entries listed next to the REGISTERED, STATUS_CHANGED and ENDPOINTS_DETECTED instance events")

<!-- TODO: add screenshot docs/images/sba-journal-health-events-filter.png -->
![Spring Boot Admin – Journal filtered by health events](images/sba-journal-health-events-filter.png "The Journal's Event filter with HEALTH_DEGRADED and HEALTH_RECOVERED selected: only the threshold crossings of the fleet")

<!-- TODO: add screenshot docs/images/sba-journal-health-event-details.png -->
![Spring Boot Admin – health event details](images/sba-journal-health-event-details.png "An expanded HEALTH_DEGRADED entry: summary, resource type, areas before and after, score, episode, group scores and the lowest scored items")

The events come from the `healthevents` endpoint of each instance, which the SBA polls every 30 seconds and as
soon as the instance's endpoints are detected (`argus.sba.health-events.interval`). The endpoint has to be
exposed (`management.endpoints.web.exposure.include`). The first poll loads the last 7 days
(`argus.sba.health-events.history`). After that, each poll asks only for the events newer than the last one.

## Diagnostics from the Applications list

A score tells you *that* an instance is in trouble, and the diagnostics tell you *why*. Each instance row on
the Applications list has three more buttons next to the health report one: **Thread Dump**, **Memory
Histogram** and **VM Report**. Each collects one through the instance's `diagnostics` endpoint (see
[On demand, through Actuator and Spring Boot Admin](../README.md#on-demand-through-actuator-and-spring-boot-admin)) and
shows it in a dialog. The dialog says when it was collected, how long it took and how large it is, and has
**Copy** and **Download** buttons. All requests go through SBA's own instance proxy, so the browser never
needs direct access to the monitored application.

![Spring Boot Admin applications list – diagnostics actions](images/sba-applications-diagnostics-actions.png "An instance row's actions in the Applications list: Health report, Thread Dump, Memory Histogram and VM Report buttons next to SBA's own buttons")

![Spring Boot Admin applications list – thread dump dialog](images/sba-applications-thread-dump-dialog.png "The Thread Dump dialog opened from the Applications list: collection time, duration and size, Copy and Download buttons, and the jstack-style thread dump")

The last button, **Report**, opens the instance's full HTML report in a dialog, the same one as in the tab
described below, without leaving the Applications list.

## Health Report tab

Once an operator has narrowed the problem down to one instance, the badges and the overview aren't enough to
diagnose it — the "Health Report" tab closes that gap by embedding that instance's own Argus HTML report (the
same report described above, with the full group/item breakdown, logs and environment) directly in SBA, without
leaving the SBA UI or needing separate access to the monitored application: the SBA server pulls the report from the
instance and streams it to the browser, so it works over HTTPS even when the instance is an internal HTTP application.

The tab opens on the **Summary** fragment: one card per resource (here `Service` and `Server`), each with its
score, the score of every group with a trend sparkline, and a **Worst Items** table naming the items responsible
for the score.

![Spring Boot Admin instance Health Report tab – Summary](images/sba-health-report-tab-overview.png "An instance's detail page in SBA with the 'Health Report' tab (Insights group) open: the Summary fragment with the Service (4.6) and Server (5.9) cards, their group scores and trends, and the Worst Items tables")

External dependencies registered as resources get their own card. The example below shows a `Database` resource,
scored on its queries, transactions, connections, InnoDB and replication groups, with the worst item
(`Queries / Temporary Disk Tables`, 36.4%) called out.

![Spring Boot Admin instance Health Report tab – Database resource](images/sba-health-report-tab-overview-database.png "The Summary fragment scrolled down to the Database resource card (5.6): Queries, Transactions, Connections, InnoDB and Replication groups with scores and trends, and the Worst Items table showing Queries / Temporary Disk Tables at 36.4%")

The **Health** fragment is the drill-down view: every group can be expanded into its items, each with its score
and the value it was computed from (e.g. `GC → Eden: 4.6, 181ms`, `CPU → System: 5.9, 8.7%`).

![Spring Boot Admin instance Health Report tab – Health](images/sba-health-report-tab-health.png "The Health fragment in the SBA Health Report tab: Service and Server cards with expandable groups - JVM/GC expanded to Eden 4.6 (181ms) and Tenured 10 (0ms), Server/CPU expanded to Total, User, System, Nice and I/O Wait")

The **Logger** fragment explains the Warnings/Errors counters seen on the applications list: trend charts of
warnings and errors over time, followed by the table of alerts (level, message, failure type, total count,
acknowledged state) the log events were aggregated into.

![Spring Boot Admin instance Health Report tab – Logger](images/sba-health-report-tab-logger.png "The Logger fragment in the SBA Health Report tab: Warnings and Errors trend bar charts, followed by the Alerts table (created/modified at, level, message, failure type, acknowledged, total count)")

> These screenshots are only examples, cropped from a much larger report. The tab embeds the complete HTML
> report described in [HTML report](../README.md#html-report), so every fragment is available there: Summary, Health,
> Services, Meters, Performance, Tasks, Workloads, Diagnostics, Logger and Environment. You can move between them with the icon bar on
> the left. The resource cards depend on what the instance registers, so an application with a cache, broker
> or other dependency gets a card for each one, next to the `Service`, `Server` and `Database` cards shown
> here.

## Diagnostics tabs

The same diagnostics are available on each instance's detail page, as the three tabs before **Report** in its **Health**
section. **Thread Dump** and **VM Report** are collected as soon as the tab opens. **Memory Histogram** waits
for the **Collect** button, because it triggers a full GC. **Collect again** takes a fresh one, and the last
result of each instance stays in the tab (and in the dialog) until the page is reloaded.

* **Thread Dump**: the `jstack` format, with thread states, full stack traces, the locks each thread holds or
  waits for, and deadlock detection.
  ![Spring Boot Admin instance Thread Dump tab](images/sba-instance-thread-dump-tab.png "The Thread Dump tab of an instance's Health section: Collect again button, collection time/duration/size with Copy and Download, and the thread dump")
* **Memory Histogram**: the number of instances and bytes per class, largest first, the same output as
  `jmap -histo`.
  ![Spring Boot Admin instance Memory Histogram tab](images/sba-instance-memory-histogram-tab.png "The Memory Histogram tab: the class histogram of live objects (instances and bytes per class, largest first)")
* **VM Report**: `VM.info` (JVM version and flags, GC and heap layout, metaspace, code cache, OS, CPU and
  memory) followed by native memory usage by area, when native memory tracking is enabled.
  ![Spring Boot Admin instance VM Report tab](images/sba-instance-vm-report-tab.png "The VM Report tab: VM.info output (JVM version, flags, GC, heap, metaspace, code cache, OS) followed by native memory usage by area")
