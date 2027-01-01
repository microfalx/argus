/*
 * Spring Boot Admin UI extension: overlays a Health pill onto the Wallboard hexagons and
 * onto the Applications list (service-level aggregate in the group title, per-instance value
 * next to each instance row), each score followed by the glyph of its trend (see argus-trend.js), plus a "Health" action on each instance row that opens a dialog
 * with the instance health report (full report and worst items), and "Thread Dump" / "Memory Histogram" /
 * "VM Report" actions (when the instance exposes the "diagnostics" endpoint, see argus-diagnostics.js) which collect
 * one and show it in the same kind of dialog, and, last, a "Report" action which shows the HTML report of the
 * application in an iframe (see argus-health-report.js). The Applications list also shows
 * pending Issues/Alerts counts (per instance, and summed on the service title) linking to the
 * "Issues"/"Alerts" instance tabs registered by argus-issues.js, the Warnings/Errors logged (same) and the
 * requests processed and pending over the last 5 minutes (same, from the "workloads" endpoint), and its toolbar gets an
 * "All | Impacted | Faulty" filter on the health score range. Loaded automatically by SBA
 * because it lives under META-INF/spring-boot-admin-server-ui/extensions/ (see UiExtensionsScanner).
 *
 * Both views are Vue-rendered components we do not own, so instead of replacing them we
 * overlay badges and keep them in sync with two update sources: the application store's
 * "changed" event (real data updates) and a MutationObserver (catches the DOM being
 * replaced on re-render/resize/expand-collapse). Re-applying is idempotent - a badge is
 * only rebuilt when its computed values actually change, so the observer loop settles on
 * its own instead of fighting Vue's own re-renders.
 *
 * Applications list note: sba-panel (used for each service's group row) has
 * inheritAttrs: false and only forwards `id` to its outer wrapper div and `class` to an
 * *inner* content div that (a) only exists while the group is expanded and (b) is a
 * sibling of <header>, not an ancestor of it. So the service row can't be found via the
 * "application-group" class passed to <sba-panel> - instead we anchor on the always-present
 * `header h3 button` title element and walk up to the nearest ancestor with an `id`
 * (which sba-panel sets to the application name when grouped by application).
 */
(function () {
  'use strict';

  // Mirrors net.microfalx.argus.api.Health: MIN=1, MAX=10, ERROR=4, WARNING=7.
  var THRESHOLD_WARNING = 7;
  var THRESHOLD_ERROR = 4;

  // All instance data (health components, JVM memory) comes from argus-instance-data.js, which polls the
  // actuator endpoints of every instance; never from instance.statusInfo, which SBA only replaces when the
  // overall status flips (see there).
  function data() {
    return globalThis.ArgusInstanceData;
  }

  function extractScore(instance) {
    return data().score(instance);
  }

  function extractTrend(instance) {
    return data().trend(instance);
  }

  function extractReport(instance) {
    return data().reportText(instance);
  }

  function extractReportHtml(instance) {
    return data().reportHtml(instance);
  }

  function extractSummaryHtml(instance) {
    return data().summaryHtml(instance);
  }

  // Warning/error counts published by the "logger" health indicator (LoggerHealthContributor):
  // per severity, a reportHtml with one colored count per window ("startup", "5m", "1h", "24h") and the trends (Trend
  // names) by window, except for "startup"; no trends from older applications.
  function extractLogs(instance) {
    var logger = data().healthDetails(instance, 'logger');
    if (!logger) return null;
    var warnings = logger.warnings && logger.warnings.reportHtml;
    var errors = logger.errors && logger.errors.reportHtml;
    if (typeof warnings !== 'string' && typeof errors !== 'string') return null;
    var windows = logWindows(logger);
    return {
      warnings: typeof warnings === 'string' ? warnings : null,
      errors: typeof errors === 'string' ? errors : null,
      windows: windows,
      warningTrends: logTrends(logger.warnings, windows),
      errorTrends: logTrends(logger.errors, windows),
      warningLines: [],
      errorLines: [],
    };
  }

  function logWindows(logger) {
    return Array.isArray(logger.windows) && logger.windows.length > 0 ? logger.windows : ['startup', '5m', '1h', '24h'];
  }

  // The trend of one severity ("logger.warnings" or "logger.errors") per window, null where it is not published.
  function logTrends(counts, windows) {
    var trends = (counts && counts.trends) || {};
    return windows.map(function (window) {
      return trends[window] || null;
    });
  }

  // The colored counts of a reportHtml, one element per window; empty when it does not have that shape.
  function logCountElements(html, windows) {
    var template = document.createElement('template');
    template.innerHTML = typeof html === 'string' ? html : '';
    var elements = Array.prototype.slice.call(template.content.children);
    return elements.length === windows.length ? elements : [];
  }

  // Sum of one severity ("warnings" or "errors") across instances, per window, as { html, trends, lines }. The thresholds
  // behind the colors apply to one instance, so a sum takes the color of the instance with the highest count, which is
  // also the worst one in that window; the trend is the one of the same instance.
  function sumLogs(instances, severity, windows) {
    var totals = windows.map(function () {
      return { count: 0, highest: -1, element: null, trend: null };
    });
    var lines = [];
    instances.forEach(function (instance) {
      var logger = data().healthDetails(instance, 'logger');
      var counts = logger && logger[severity];
      if (!counts) return;
      var instanceWindows = logWindows(logger);
      var elements = logCountElements(counts.reportHtml, instanceWindows);
      var trends = logTrends(counts, windows);
      var values = windows.map(function (window, index) {
        var count = counts[window];
        if (!isNumber(count)) return '-';
        var total = totals[index];
        total.count += count;
        if (count > total.highest) {
          total.highest = count;
          total.element = elements[instanceWindows.indexOf(window)] || null;
          total.trend = trends[index];
        }
        return count.toLocaleString();
      });
      lines.push(instanceName(instance) + ': ' + values.join(' / '));
    });
    if (lines.length === 0) return null;
    var html = totals.map(function (total) {
      var element = document.createElement('span');
      if (total.element) {
        element.style.color = total.element.style.color;
        element.style.fontWeight = total.element.style.fontWeight;
      }
      element.textContent = formatCount(total.highest < 0 ? null : total.count);
      return element.outerHTML;
    });
    var highestTrends = totals.map(function (total) {
      return total.trend;
    });
    return { html: html.join('/'), trends: highestTrends, lines: lines };
  }

  // Warning/error counts of a service: the ones of its instance when only one reports them, otherwise the sums.
  function aggregateLogs(instances) {
    var reporting = instances.filter(function (instance) {
      return extractLogs(instance) !== null;
    });
    if (reporting.length === 0) return null;
    if (reporting.length === 1) return extractLogs(reporting[0]);
    // Every window known by at least one instance; instances can run different versions.
    var windows = [];
    reporting.forEach(function (instance) {
      logWindows(data().healthDetails(instance, 'logger')).forEach(function (window) {
        if (windows.indexOf(window) === -1) windows.push(window);
      });
    });
    var warnings = sumLogs(reporting, 'warnings', windows);
    var errors = sumLogs(reporting, 'errors', windows);
    return {
      warnings: warnings && warnings.html,
      errors: errors && errors.html,
      windows: windows,
      warningTrends: warnings ? warnings.trends : [],
      errorTrends: errors ? errors.trends : [],
      warningLines: warnings ? warnings.lines : [],
      errorLines: errors ? errors.lines : [],
    };
  }

  // Native title tooltip (a positioned popup would be clipped by the wallboard hexagons).
  // For an aggregate, names the instance the report comes from.
  function tooltip(instance, named) {
    var report = extractReport(instance);
    if (!report) return null;
    return named ? 'Lowest score: ' + instanceName(instance) + '\n\n' + report : report;
  }

  function computeStats(application) {
    var instances = application.instances || [];
    var scores = instances.map(extractScore).filter(function (score) {
      return score !== null;
    });
    if (scores.length === 0) return null;
    // The tooltip shows the report of the worst (lowest-scoring) instance - the one that
    // determines the displayed score.
    var worst = null;
    instances.forEach(function (instance) {
      var score = extractScore(instance);
      if (score !== null && (worst === null || score < extractScore(worst))) worst = instance;
    });
    var sum = scores.reduce(function (a, b) {
      return a + b;
    }, 0);
    return {
      avg: sum / scores.length,
      // The service's health is the worst (lowest) score across its instances,
      // mirroring how Health.getScore() picks the lowest-scoring item within a group.
      min: Math.min.apply(null, scores),
      max: Math.max.apply(null, scores),
      count: scores.length,
      // The trend of the displayed score, so also the one of the worst instance.
      trend: extractTrend(worst),
      report: tooltip(worst, scores.length > 1),
      reportInstanceId: hasReportView(worst) ? worst.id : null,
    };
  }

  // Mirrors argus-health-report.js: its "Health Report" instance tab is only enabled when the
  // instance publishes a reportPath and has a service URL to resolve it against.
  function hasReportView(instance) {
    var base = instance && instance.registration && instance.registration.serviceUrl;
    return data().reportPath(instance) !== null && !!base;
  }

  // Opens an instance tab (e.g. "Health Report" registered by argus-health-report.js, or
  // "Issues"/"Alerts" registered by argus-issues.js) through SBA's own Vue router, so it is an
  // in-app navigation; Vue 3 exposes the app on its mount element. Falls back to a regular page
  // load, relative to SBA's <base href>.
  function showInstanceView(view, instanceId) {
    var root = document.querySelector('#app');
    var app = root && root.__vue_app__;
    var router = app && app.config.globalProperties.$router;
    if (router) {
      router.push({ name: 'instances/' + view, params: { instanceId: instanceId } });
    } else {
      location.assign(new URL('instances/' + encodeURIComponent(instanceId) + '/' + view, document.baseURI));
    }
  }

  function showReportView(instanceId) {
    showInstanceView('health-report', instanceId);
  }

  // Makes an element behave as a link (click / Enter) without triggering the click behavior of
  // the service title or the instance row it sits in.
  function makeLink(element, onOpen) {
    element.setAttribute('role', 'link');
    element.tabIndex = 0;
    var open = function (event) {
      event.preventDefault();
      event.stopPropagation();
      onOpen();
    };
    element.addEventListener('click', open);
    element.addEventListener('keydown', function (event) {
      if (event.key === 'Enter') open(event);
    });
  }

  // Pending issues/alerts, listed by the "issues"/"alerts" actuator endpoints of
  // argus-spring-actuator (IssuesEndpoint / AlertsEndpoint), each linking to the
  // matching instance tab registered by argus-issues.js.
  var PENDING_TYPES = [
    { key: 'issues', label: 'Issues', view: 'argus-issues', itemText: function (item) { return item.name; } },
    { key: 'alerts', label: 'Alerts', view: 'argus-alerts', itemText: function (item) { return item.message; } },
  ];

  var SEVERITY_RANK = { NOTICE: 0, INFO: 0, LOW: 1, WARN: 2, MEDIUM: 2, HIGH: 3, ERROR: 4, CRITICAL: 4 };
  var MAX_TOOLTIP_ITEMS = 5;

  function severityRank(severity) {
    return Object.prototype.hasOwnProperty.call(SEVERITY_RANK, severity) ? SEVERITY_RANK[severity] : -1;
  }

  function pendingSeverityClass(severity) {
    switch (severityRank(severity)) {
      case 4:
        return 'argus-pending-critical';
      case 3:
        return 'argus-pending-high';
      case 2:
        return 'argus-pending-medium';
      case 1:
        return 'argus-pending-low';
      default:
        return 'argus-pending-notice';
    }
  }

  // A URL without the http(s):// prefix and any trailing slash, so just the host[:port][/path] remains.
  function shortUrl(url) {
    return url.replace(/^https?:\/\//i, '').replace(/\/+$/, '');
  }

  // Display name of an instance: its service URL as shortUrl gives it, as the Issues/Alerts views show it.
  function instanceName(instance) {
    var url = instance.registration && instance.registration.serviceUrl;
    return (url && shortUrl(url)) || instance.id;
  }

  // SBA's instance row (ItemInformation) shows the full service URL; show it as instanceName does.
  // The full URL stays in the row's tooltip and homepage link. Vue sets this text once from a constant,
  // so it is not written back on later renders.
  function shortenInstanceUrl(info) {
    var urlElement = info.querySelector(':scope > div:first-child > .text-ellipsis');
    if (!urlElement) return;
    var text = urlElement.textContent;
    var short = shortUrl(text);
    if (short && short !== text) urlElement.textContent = short;
  }

  // How long the instance has been running, in the row of the instance URL, above its version (which is in
  // the row of the instance id). The stylesheet places it in SBA's grid, so it is simply the last child.
  function upsertUptime(info, uptime) {
    var existing = info.querySelector(':scope > .argus-uptime');
    if (!uptime) {
      if (existing) existing.remove();
      return;
    }
    if (!existing) {
      existing = document.createElement('span');
      // Aligned like SBA's version element.
      existing.className = 'argus-uptime text-right lg:text-left';
      info.appendChild(existing);
    }
    setText(existing, 'Uptime: ' + uptime.duration);
    var startedAt = new Date(uptime.startedAt);
    var title = isNaN(startedAt.getTime()) ? '' : 'Started at ' + startedAt.toLocaleString();
    if (existing.title !== title) existing.title = title;
  }

  function instanceHasEndpoint(instance, id) {
    return data().hasEndpoint(instance, id);
  }

  // Set by install(): re-applies the badges on the next animation frame.
  var scheduleApply = function () {};

  function isNumber(value) {
    return typeof value === 'number' && isFinite(value);
  }

  // The pool of the given type (MemoryPool.Type name); "maximum" already falls back to the committed size
  // when the pool has no maximum (e.g. G1 Eden).
  function memoryPool(data, type) {
    var pools = (data && Array.isArray(data.memoryPools) && data.memoryPools) || [];
    for (var i = 0; i < pools.length; i++) {
      var pool = pools[i];
      if (!pool || pool.type !== type) continue;
      var maximum = isNumber(pool.maximum) && pool.maximum > 0 ? pool.maximum : pool.committed;
      if (!isNumber(pool.used) || !isNumber(maximum) || maximum <= 0) return null;
      return { used: pool.used, maximum: maximum, committed: pool.committed, trend: pool.usedTrend || null };
    }
    return null;
  }

  // The resident memory of the process out of the memory available to it (container limit or server memory); null when
  // the application does not publish the limit (older Argus).
  function residentMemory(data) {
    var process = data && data.process;
    if (!process || !isNumber(process.memoryResident) || process.memoryResident <= 0) return null;
    if (!isNumber(process.memoryMaximum) || process.memoryMaximum <= 0) return null;
    return { used: process.memoryResident, maximum: process.memoryMaximum, trend: process.memoryResidentTrend || null };
  }

  // The memory usages shown on an instance row, in display order.
  var MEMORY_USAGES = [
    {
      id: 'tenured',
      label: 'Tenured',
      extract: function (data) {
        return memoryPool(data, 'TENURED');
      },
    },
    { id: 'resident', label: 'Resident', extract: residentMemory },
  ];

  // Tenured/Resident usage of an instance (its own SERVICE resource, the VirtualMachine model with its memory pools and
  // process, with the Trend name of each usage); null while unknown (not polled yet, endpoint missing, stale).
  function extractMemory(instance) {
    var service = data().service(instance);
    if (!service) return null;
    var memory = {};
    var found = false;
    MEMORY_USAGES.forEach(function (definition) {
      var usage = definition.extract(service);
      memory[definition.id] = usage;
      if (usage) found = true;
    });
    return found ? memory : null;
  }

  var BYTE_UNITS = ['B', 'KB', 'MB', 'GB', 'TB', 'PB'];

  // Same format as the Servers view (argus-servers.js).
  function formatBytes(bytes) {
    if (!isNumber(bytes) || bytes < 0) return '-';
    var index = 0;
    var value = bytes;
    while (value >= 1024 && index < BYTE_UNITS.length - 1) {
      value /= 1024;
      index++;
    }
    return (index === 0 || value >= 100 ? value.toFixed(0) : value.toFixed(1)) + ' ' + BYTE_UNITS[index];
  }

  // "Tenured: used / max" over a usage bar, styled like the Servers view (argus-usage in argus-servers.css).
  function appendMemoryUsage(badge, label, memory) {
    if (!memory) return;
    var percent = Math.max(0, Math.min(100, (memory.used / memory.maximum) * 100));
    var row = document.createElement('span');
    row.className = 'argus-memory-row';
    var labelEl = document.createElement('span');
    labelEl.className = 'argus-memory-label';
    labelEl.textContent = label + ':';
    row.appendChild(labelEl);

    var value = document.createElement('span');
    value.className = 'argus-memory-value';
    var title = [label + ': ' + percent.toFixed(1) + '% used', 'Used: ' + formatBytes(memory.used), 'Maximum: ' + formatBytes(memory.maximum)];
    if (isNumber(memory.committed)) title.push('Committed: ' + formatBytes(memory.committed));
    value.title = title.join('\n');
    var text = document.createElement('span');
    text.textContent = formatBytes(memory.used) + ' / ' + formatBytes(memory.maximum);
    var glyph = buildTrendGlyph(label, memory.trend);
    if (glyph) text.append(' ', glyph);
    value.appendChild(text);
    var usage = document.createElement('span');
    usage.className = 'argus-usage' + (percent >= 90 ? ' argus-usage--high' : percent >= 75 ? ' argus-usage--medium' : '');
    var bar = document.createElement('span');
    bar.className = 'argus-usage__bar';
    bar.style.width = percent.toFixed(1) + '%';
    usage.appendChild(bar);
    value.appendChild(usage);
    row.appendChild(value);
    badge.appendChild(row);
  }

  // Tenured/Resident usage on an instance row, after its pending Issues/Alerts badge (if any) and before its logs
  // and Health badges.
  function upsertMemoryBadge(info, memory) {
    var existing = info.parentNode.querySelector(':scope > .argus-memory-badge');
    if (!memory) {
      if (existing) existing.remove();
      return;
    }

    var sig = MEMORY_USAGES.map(function (definition) {
      var usage = memory[definition.id];
      return usage ? usage.used + '/' + usage.maximum + '/' + usage.committed + '/' + usage.trend : '';
    }).join('|');
    if (existing && existing.dataset.sig === sig) return;

    var badge = document.createElement('p');
    badge.className = 'argus-memory-badge is-muted';
    badge.dataset.sig = sig;
    MEMORY_USAGES.forEach(function (definition) {
      appendMemoryUsage(badge, definition.label, memory[definition.id]);
    });

    if (existing) {
      existing.replaceWith(badge);
    } else {
      info.insertAdjacentElement('afterend', badge);
    }
  }

  // The metrics of a workload (net.microfalx.argus.api.Workload) which are added up; the ones a workload does
  // not support are missing from the response.
  var WORKLOAD_METRICS = ['active', 'waiting', 'queued', 'completed', 'failed', 'rejected'];

  function sumMetrics(items) {
    var sum = {};
    WORKLOAD_METRICS.forEach(function (metric) {
      items.forEach(function (item) {
        if (item && isNumber(item[metric])) sum[metric] = (sum[metric] || 0) + item[metric];
      });
    });
    return sum;
  }

  // The metrics over the last 5 minutes (work in flight is an average) and the current ones (work in flight now, work
  // finished since startup).
  function workloadMetrics(workload) {
    return { last5m: sumMetrics([workload.last5m]), current: sumMetrics([workload]) };
  }

  function sumLines(lines) {
    return {
      last5m: sumMetrics(
        lines.map(function (line) {
          return line.sum.last5m;
        }),
      ),
      current: sumMetrics(
        lines.map(function (line) {
          return line.sum.current;
        }),
      ),
    };
  }

  // Sum of the workloads of one instance, with a tooltip line per workload; null when it does not report any.
  function extractWorkload(instance) {
    var workloads = data().workloads(instance);
    if (!workloads || workloads.length === 0) return null;
    var lines = workloads.map(function (workload) {
      return { name: workload.name || workload.id, sum: workloadMetrics(workload) };
    });
    return { sum: sumLines(lines), lines: lines };
  }

  // Sum across the instances of a service, with a tooltip line per instance.
  function aggregateWorkload(instances) {
    var lines = [];
    instances.forEach(function (instance) {
      var workload = extractWorkload(instance);
      if (workload) lines.push({ name: instanceName(instance), sum: workload.sum });
    });
    if (lines.length === 0) return null;
    return { sum: sumLines(lines), lines: lines };
  }

  function sumOf(sum, metrics) {
    var known = metrics.filter(function (metric) {
      return isNumber(sum[metric]);
    });
    if (known.length === 0) return null;
    return known.reduce(function (total, metric) {
      return total + sum[metric];
    }, 0);
  }

  // Each row shows its values over the last 5 minutes separated by "/", like the log counts. The tooltip also has the
  // current ones, introduced by currentLabel.
  var WORKLOAD_ROWS = [
    {
      label: 'Requests',
      values: [
        { label: 'active', currentLabel: 'active now', metrics: ['active'] },
        { label: 'total', metrics: ['completed', 'failed', 'rejected'] },
        { label: 'failed', metrics: ['failed', 'rejected'] },
      ],
      description: 'active (average) / finished / failed or rejected, over the last 5 minutes',
      currentLabel: 'Since startup',
    },
    {
      label: 'Pending',
      values: [
        { label: 'waiting', metrics: ['waiting'] },
        { label: 'queued', metrics: ['queued'] },
      ],
      description: 'started, waiting to continue / queued, not started yet (averages over the last 5 minutes)',
      currentLabel: 'Now',
    },
  ];

  // 0.4, 950, 12.3K, 4.5M: only the averages have decimals, the exact values are in the tooltip.
  function formatCount(value) {
    if (value === null) return '-';
    if (value < 10) return String(Math.round(value * 10) / 10);
    if (value < 1000) return String(Math.floor(value));
    var units = ['', 'K', 'M', 'B', 'T'];
    var index = 0;
    while (value >= 1000 && index < units.length - 1) {
      value /= 1000;
      index++;
    }
    // Truncated, so 999,999 is 999K and not 1000K.
    return (value >= 100 ? Math.floor(value) : Math.floor(value * 10) / 10) + units[index];
  }

  function workloadRowTooltip(row, workload) {
    function describe(sum, current) {
      return row.values
        .map(function (value) {
          var count = sumOf(sum, value.metrics);
          var text = count === null ? '-' : count.toLocaleString(undefined, { maximumFractionDigits: 1 });
          return text + ' ' + ((current && value.currentLabel) || value.label);
        })
        .join(', ');
    }
    var lines = workload.lines.slice();
    if (lines.length > 1) lines.unshift({ name: 'Total', sum: workload.sum });
    var blocks = lines.map(function (line) {
      return [
        line.name,
        '  Last 5m: ' + describe(line.sum.last5m, false),
        '  ' + row.currentLabel + ': ' + describe(line.sum.current, true),
      ].join('\n');
    });
    return row.label + ': ' + row.description + '\n\n' + blocks.join('\n');
  }

  // "Requests: active / total / failed" over "Pending: waiting / queued", stacked like the logs badge on both the
  // instance rows and the service title (where it is a sum over the instances).
  function upsertWorkloadBadge(existing, workload, variant, insertNew) {
    if (!workload) {
      if (existing) existing.remove();
      return;
    }

    var sig = JSON.stringify(workload);
    if (existing && existing.dataset.sig === sig) return;

    var badge = document.createElement('p');
    badge.className = 'argus-logs-badge argus-workload-badge argus-workload-badge--' + variant + ' is-muted';
    badge.dataset.sig = sig;
    WORKLOAD_ROWS.forEach(function (definition) {
      var row = document.createElement('span');
      row.className = 'argus-logs-row';
      var label = document.createElement('span');
      label.className = 'argus-logs-label';
      label.textContent = definition.label + ':';
      row.appendChild(label);
      var value = document.createElement('span');
      value.className = 'argus-logs-value';
      value.title = workloadRowTooltip(definition, workload);
      value.textContent = definition.values
        .map(function (item) {
          return formatCount(sumOf(workload.sum.last5m, item.metrics));
        })
        .join(' / ');
      row.appendChild(value);
      badge.appendChild(row);
    });

    if (existing) {
      existing.replaceWith(badge);
    } else {
      insertNew(badge);
    }
  }

  // Count/severity of one type for one instance; null when the instance does not report it (offline,
  // or no such endpoint), a zero count when everything is acknowledged.
  function extractPending(instance, type) {
    var items = data().pending(instance, type.key);
    if (!items) return null;
    var count = items.length;
    var instanceId = instanceHasEndpoint(instance, type.key) ? instance.id : null;
    if (count === 0) {
      return { count: 0, severity: null, tooltip: 'Nothing pending', instanceId: instanceId };
    }
    var lines = items.slice(0, MAX_TOOLTIP_ITEMS).map(function (item) {
      return '• ' + (item.severity ? '[' + item.severity + '] ' : '') + (type.itemText(item) || '-');
    });
    if (count > lines.length) lines.push('… and ' + (count - lines.length) + ' more');
    return {
      count: count,
      severity: items[0].severity || null, // most severe first
      tooltip: lines.join('\n'),
      instanceId: instanceId,
    };
  }

  // Sum across the instances of a service; the link (and the color) goes to the instance with the
  // most severe entries, then the most entries.
  function aggregatePending(instances, type) {
    var total = 0;
    var worst = null;
    var worstInstance = null;
    var lines = [];
    var empty = null;
    instances.forEach(function (instance) {
      var pending = extractPending(instance, type);
      if (!pending) return;
      if (pending.count === 0) {
        if (empty === null || (!empty.instanceId && pending.instanceId)) empty = pending;
        return;
      }
      total += pending.count;
      lines.push(instanceName(instance) + ': ' + pending.count);
      var better =
        worst === null ||
        severityRank(pending.severity) > severityRank(worst.severity) ||
        (severityRank(pending.severity) === severityRank(worst.severity) && pending.count > worst.count);
      if (better) {
        worst = pending;
        worstInstance = instance;
      }
    });
    if (worst === null) return empty;
    if (lines.length === 1) {
      return worst;
    }
    return {
      count: total,
      severity: worst.severity,
      tooltip: lines.join('\n') + '\n\nOpens: ' + instanceName(worstInstance),
      instanceId: worst.instanceId,
    };
  }

  function pendingSignature(pendingByType) {
    return PENDING_TYPES.map(function (type) {
      var pending = pendingByType[type.key];
      return pending ? pending.count + ':' + pending.severity + ':' + pending.instanceId + ':' + pending.tooltip : '-';
    }).join('|');
  }

  function buildPendingBadge(pendingByType, variant) {
    var badge = document.createElement('p');
    badge.className = 'argus-pending-badge argus-pending-badge--' + variant + ' is-muted';
    PENDING_TYPES.forEach(function (type) {
      var pending = pendingByType[type.key];
      if (!pending) return;
      // A row per type, stacked into a grid.
      var row = document.createElement('span');
      row.className = 'argus-pending-row';
      var label = document.createElement('span');
      label.className = 'argus-pending-label';
      label.textContent = type.label + ':';
      row.appendChild(label);

      var pill = document.createElement('span');
      pill.className =
        'argus-pending-pill ' + (pending.count === 0 ? 'argus-pending-none' : pendingSeverityClass(pending.severity));
      pill.textContent = String(pending.count);
      pill.title = type.label + (pending.tooltip ? '\n' + pending.tooltip : '');
      if (pending.instanceId) {
        pill.classList.add('argus-pending-pill--link');
        makeLink(pill, function () {
          showInstanceView(type.view, pending.instanceId);
        });
      }
      // The cell carries the row separator of the stacked layout, so it never lands on the pill itself.
      var cell = document.createElement('span');
      cell.className = 'argus-pending-cell';
      cell.appendChild(pill);
      row.appendChild(cell);
      badge.appendChild(row);
    });
    return badge;
  }

  // "Issues: n  Alerts: m" (every type the instance reports, zero included); removed when none is reported.
  function upsertPendingBadge(existing, pendingByType, variant, insertNew) {
    var present = PENDING_TYPES.some(function (type) {
      return !!pendingByType[type.key];
    });
    if (!present) {
      if (existing) existing.remove();
      return;
    }
    var sig = pendingSignature(pendingByType);
    if (existing && existing.dataset.sig === sig) return;
    var badge = buildPendingBadge(pendingByType, variant);
    badge.dataset.sig = sig;
    if (existing) {
      existing.replaceWith(badge);
    } else {
      insertNew(badge);
    }
  }

  function pendingOf(instances, aggregate) {
    var result = {};
    PENDING_TYPES.forEach(function (type) {
      result[type.key] = aggregate ? aggregatePending(instances, type) : extractPending(instances[0], type);
    });
    return result;
  }

  function format(value) {
    return value.toFixed(1);
  }

  // Score range of a value, shared by the pill colors and the Applications list score filter so a
  // yellow pill is always "impacted" and a red one always "faulty".
  function scoreLevel(score) {
    if (score >= THRESHOLD_WARNING) return 'healthy';
    if (score >= THRESHOLD_ERROR) return 'impacted';
    return 'faulty';
  }

  var LEVEL_CLASS = { healthy: 'argus-health-green', impacted: 'argus-health-yellow', faulty: 'argus-health-red' };

  function severityClass(score) {
    return LEVEL_CLASS[scoreLevel(score)];
  }

  // The pill of a score: its value, colored by its range, and the glyph of its trend (nothing while not known).
  function buildPill(score, trend) {
    var pill = document.createElement('span');
    pill.className = 'argus-health-pill ' + severityClass(score);
    pill.textContent = format(score);
    if (globalThis.ArgusTrend.isKnown(trend)) {
      var glyph = document.createElement('span');
      glyph.className = 'argus-health-trend';
      glyph.textContent = globalThis.ArgusTrend.toText(trend, globalThis.ArgusTrend.HIGHER_IS_BETTER);
      glyph.title = globalThis.ArgusTrend.toDescription(trend, globalThis.ArgusTrend.HIGHER_IS_BETTER);
      pill.appendChild(glyph);
    }
    return pill;
  }

  function signature(stats, variant) {
    var base = stats.count > 1 ? format(stats.min) + '|' + format(stats.avg) + '|' + format(stats.max) : format(stats.min);
    return variant + '|' + base + '|' + (stats.trend || '') + '|' + (stats.report || '') + '|' + (stats.reportInstanceId || '');
  }

  function buildBadge(stats, variant) {
    var badge = document.createElement('p');
    badge.className = 'argus-health-badge argus-health-badge--' + variant + ' is-muted';
    if (stats.report) badge.title = stats.report;

    var label = document.createElement('span');
    label.className = 'argus-health-label';
    label.textContent = 'Health';
    badge.appendChild(label);

    var pill = buildPill(stats.min, stats.trend);
    // Applications list only (the wallboard hexagon already links to the instance): the
    // pill opens the Health Report tab of the instance the score comes from - for a
    // service, its lowest-scoring instance.
    if (variant !== 'wallboard' && stats.reportInstanceId) {
      pill.classList.add('argus-health-pill--link');
      makeLink(pill, function () {
        showReportView(stats.reportInstanceId);
      });
    }
    badge.appendChild(pill);

    if (stats.count > 1) {
      var extra = document.createElement('span');
      extra.className = 'argus-health-extra';
      extra.textContent = format(stats.avg) + ' / ' + format(stats.max);
      extra.title = 'Average / maximum health score across ' + stats.count +
        ' instances (the pill shows the lowest)';
      badge.appendChild(extra);
    }

    return badge;
  }

  function upsertBadge(existing, stats, variant, insertNew) {
    if (!stats) {
      if (existing) existing.remove();
      return;
    }

    var sig = signature(stats, variant);
    if (existing && existing.dataset.sig === sig) return;

    var replacement = buildBadge(stats, variant);
    replacement.dataset.sig = sig;

    if (existing) {
      existing.replaceWith(replacement);
    } else {
      insertNew(replacement);
    }
  }

  // The glyph of a trend, shown after a log count or a memory usage (lower is better); null for an unknown trend.
  function buildTrendGlyph(name, trend) {
    if (!globalThis.ArgusTrend.isKnown(trend)) return null;
    var glyph = document.createElement('span');
    glyph.className = globalThis.ArgusTrend.toClass(trend);
    glyph.textContent = globalThis.ArgusTrend.toText(trend, globalThis.ArgusTrend.LOWER_IS_BETTER);
    glyph.title = name + ': ' + globalThis.ArgusTrend.toDescription(trend, globalThis.ArgusTrend.LOWER_IS_BETTER);
    return glyph;
  }

  // The trend of each window goes after its count. There is little space for the counts, so, unlike the other metrics,
  // only when the count is going somewhere: nothing for a stable or fluctuating trend.
  function appendLogTrends(value, windows, trends) {
    var counts = Array.prototype.slice.call(value.children);
    if (counts.length !== windows.length) return;
    counts.forEach(function (count, index) {
      var trend = trends[index];
      if (!globalThis.ArgusTrend.isWorsening(trend) && !globalThis.ArgusTrend.isImproving(trend)) return;
      var glyph = buildTrendGlyph(windows[index], trend);
      if (glyph) count.after(glyph);
    });
  }

  function appendLogCount(badge, label, html, windows, trends, lines) {
    if (html === null) return;
    var row = document.createElement('span');
    row.className = 'argus-logs-row';
    var labelEl = document.createElement('span');
    labelEl.className = 'argus-logs-label';
    labelEl.textContent = label + ':';
    row.appendChild(labelEl);
    var value = document.createElement('span');
    value.className = 'argus-logs-value';
    value.title = label + ' logged, in order: ' + windows.join(', ') + (lines.length > 0 ? '\n\n' + lines.join('\n') : '');
    // Rendered by the monitored application, same as the health reportHtml.
    value.innerHTML = html;
    appendLogTrends(value, windows, trends);
    row.appendChild(value);
    badge.appendChild(row);
  }

  // "Warnings: a/b/c/d" over "Errors: a/b/c/d" on both the instance rows and the service title (where it is a sum
  // over the instances).
  function upsertLogsBadge(existing, logs, variant, insertNew) {
    if (!logs) {
      if (existing) existing.remove();
      return;
    }

    var sig = JSON.stringify(logs);
    if (existing && existing.dataset.sig === sig) return;

    var badge = document.createElement('p');
    badge.className = 'argus-logs-badge argus-logs-badge--' + variant + ' is-muted';
    badge.dataset.sig = sig;
    appendLogCount(badge, 'Warnings', logs.warnings, logs.windows, logs.warningTrends, logs.warningLines);
    appendLogCount(badge, 'Errors', logs.errors, logs.windows, logs.errorTrends, logs.errorLines);

    if (existing) {
      existing.replaceWith(badge);
    } else {
      insertNew(badge);
    }
  }

  function collectStats(applications) {
    var statsByName = {};
    applications.forEach(function (application) {
      var stats = computeStats(application);
      if (stats) statsByName[application.name] = stats;
    });
    return statsByName;
  }

  // Wallboard hexagons are SVG <g class="hex"> elements whose HTML body sits inside a
  // <foreignObject>; browsers don't show HTML title tooltips there, so the tooltip is an
  // SVG <title> child of the hexagon instead (which also covers the whole hexagon). It is
  // appended last so Vue's own insertions, which anchor on its own nodes, leave it alone.
  function upsertSvgTitle(hex, text) {
    if (!hex) return;
    var existing = hex.querySelector(':scope > title.argus-health-title');
    if (!text) {
      if (existing) existing.remove();
      return;
    }
    if (existing) {
      if (existing.textContent !== text) existing.textContent = text;
      return;
    }
    var title = document.createElementNS('http://www.w3.org/2000/svg', 'title');
    title.setAttribute('class', 'argus-health-title');
    title.textContent = text;
    hex.appendChild(title);
  }

  function applyWallboardBadges(applications) {
    var wallboard = document.querySelector('.wallboard');
    if (!wallboard) return;

    var statsByName = collectStats(applications);

    wallboard.querySelectorAll('.application__name').forEach(function (nameEl) {
      var body = nameEl.closest('.hex__body');
      if (!body) return;

      var stats = statsByName[nameEl.textContent];
      upsertSvgTitle(body.closest('g.hex'), stats && stats.report);

      upsertBadge(body.querySelector('.argus-health-badge'), stats, 'wallboard', function (badge) {
        var instancesEl = body.querySelector('.application__instances');
        if (instancesEl && instancesEl.parentNode) {
          instancesEl.parentNode.insertBefore(badge, instancesEl.nextSibling);
        } else {
          body.appendChild(badge);
        }
      });
    });
  }

  // Latest application list from the store; the report dialog reads it when opened so it
  // always shows current data, not what was known when the button was created.
  var currentApplications = [];

  function closeReportDialog() {
    var existing = document.querySelector('.argus-health-modal');
    if (existing) existing.remove();
    document.removeEventListener('keydown', onDialogKeyDown, true);
  }

  function onDialogKeyDown(event) {
    if (event.key === 'Escape') {
      event.stopPropagation();
      closeReportDialog();
    }
  }

  function appendReport(section, title, html) {
    if (!html) return;
    var heading = document.createElement('h5');
    heading.textContent = title;
    section.appendChild(heading);
    var report = document.createElement('div');
    report.className = 'argus-health-report';
    report.innerHTML = html;
    section.appendChild(report);
  }

  function findInstance(instanceId) {
    for (var i = 0; i < currentApplications.length; i++) {
      var application = currentApplications[i];
      var instances = application.instances || [];
      for (var j = 0; j < instances.length; j++) {
        if (instances[j].id === instanceId) return { application: application, instance: instances[j] };
      }
    }
    return null;
  }

  // Opens a dialog with a title and an (empty) body, returned to the caller to be filled. Plain DOM instead of
  // sba-modal: SBA's components can't be mounted from a non-Vue extension, so the look of sba-modal is
  // reproduced in the CSS file. "wide" fits wide text (thread dumps, histograms).
  function openDialog(titleText, wide) {
    closeReportDialog();

    var overlay = document.createElement('div');
    overlay.className = 'argus-health-modal';
    overlay.addEventListener('click', function (event) {
      if (event.target === overlay) closeReportDialog();
    });

    var panel = document.createElement('div');
    panel.className = 'argus-health-modal__panel' + (wide ? ' argus-health-modal__panel--wide' : '');
    panel.setAttribute('role', 'dialog');
    panel.setAttribute('aria-modal', 'true');
    overlay.appendChild(panel);

    var header = document.createElement('div');
    header.className = 'argus-health-modal__header';
    var title = document.createElement('h3');
    title.textContent = titleText;
    header.appendChild(title);
    var close = document.createElement('button');
    close.type = 'button';
    close.setAttribute('aria-label', 'Close');
    close.innerHTML = '<span aria-hidden="true">&times;</span>';
    close.addEventListener('click', closeReportDialog);
    header.appendChild(close);
    panel.appendChild(header);

    var body = document.createElement('div');
    body.className = 'argus-health-modal__body';
    panel.appendChild(body);

    document.body.appendChild(overlay);
    document.addEventListener('keydown', onDialogKeyDown, true);
    close.focus();
    return body;
  }

  // An error/warning box styled like SBA's sba-alert (see argus-alert.css). severity: 'error' or 'warning'.
  function alertElement(severity, title, message) {
    var alert = document.createElement('div');
    alert.className = 'argus-alert argus-alert--' + severity;
    alert.setAttribute('role', 'alert');
    var text = document.createElement('div');
    text.className = 'argus-alert__text';
    var titleElement = document.createElement('p');
    titleElement.className = 'argus-alert__title';
    titleElement.textContent = title;
    text.appendChild(titleElement);
    if (message) {
      var messageElement = document.createElement('p');
      messageElement.className = 'argus-alert__message';
      messageElement.textContent = message;
      text.appendChild(messageElement);
    }
    alert.appendChild(text);
    return alert;
  }

  // Shows the full health report (reportHtml) of an instance followed by its worst items
  // (reportSummaryHtml).
  function openReportDialog(instanceId) {
    var found = findInstance(instanceId);
    var instance = found && found.instance;
    showHealthReport({
      title: 'Health Report' + (found ? ' - ' + found.application.name : ''),
      name: instance ? instanceName(instance) : null,
      score: instance ? extractScore(instance) : null,
      trend: instance ? extractTrend(instance) : null,
      reportHtml: instance ? extractReportHtml(instance) : null,
      summaryHtml: instance ? extractSummaryHtml(instance) : null,
      emptyMessage: 'No health report available for this instance.',
    });
  }

  /*
   * Opens the health report dialog. options: { title, name (heading of the report), subtitle (optional, below the
   * heading), score (number or null), trend (a Trend name, optional), reportHtml, summaryHtml, emptyMessage (shown when there is no reportHtml) }.
   * Both reports are rendered as HTML by Health on the monitored application: the full report (getReport) and the
   * summary of its worst items (getWorstItemsReport). Shared with argus-servers.js through globalThis.ArgusHealthDialog.
   */
  function showHealthReport(options) {
    var body = openDialog(options.title || 'Health Report', false);
    if (!options.reportHtml) {
      body.appendChild(alertElement('warning', options.emptyMessage || 'No health report available.'));
      return;
    }
    var section = document.createElement('section');
    section.className = 'argus-health-modal__instance';

    var heading = document.createElement('h4');
    var label = document.createElement('span');
    label.textContent = options.name || '';
    heading.appendChild(label);
    if (typeof options.score === 'number' && isFinite(options.score)) {
      heading.appendChild(buildPill(options.score, options.trend));
    }
    section.appendChild(heading);
    if (options.subtitle) {
      var subtitle = document.createElement('div');
      subtitle.className = 'argus-health-modal__subtitle';
      subtitle.textContent = options.subtitle;
      section.appendChild(subtitle);
    }

    appendReport(section, 'Full Report', options.reportHtml);
    appendReport(section, 'Worst Items', options.summaryHtml);

    body.appendChild(section);
  }

  // Collects a diagnostics (thread dump, memory histogram) of an instance through the "diagnostics" actuator
  // endpoint and shows it in a dialog; see argus-diagnostics.js, which owns the collection and the rendering.
  function openDiagnosticsDialog(instanceId, type) {
    var diagnostics = globalThis.ArgusDiagnostics;
    var found = findInstance(instanceId);
    var body = openDialog(type.label + (found ? ' - ' + found.application.name : ''), true);
    if (!found || !diagnostics) {
      body.appendChild(alertElement('warning', 'Diagnostics are not available for this instance.'));
      return;
    }

    var section = document.createElement('section');
    section.className = 'argus-health-modal__instance';
    var heading = document.createElement('h4');
    heading.textContent = instanceName(found.instance);
    section.appendChild(heading);
    var status = document.createElement('div');
    status.className = 'argus-health-modal__status';
    status.textContent = 'Collecting…';
    section.appendChild(status);
    body.appendChild(section);

    diagnostics
      .collect(found.instance, type.key)
      .then(function (result) {
        status.replaceWith(diagnostics.renderResult(result, type.key, found.application.name));
      })
      .catch(function (message) {
        status.replaceWith(alertElement('error', 'Failed to collect the ' + type.label.toLowerCase(), message));
      });
  }

  // Shows the HTML report of the application (the same as the "Report" tab of the instance) in a dialog; see
  // argus-health-report.js, which owns the iframe.
  function openHtmlReportDialog(instanceId) {
    var report = globalThis.ArgusHealthReport;
    var found = findInstance(instanceId);
    var body = openDialog('Report' + (found ? ' - ' + found.application.name : ''), true);
    if (!found || !report || !report.isAvailable(found.instance)) {
      body.appendChild(alertElement('warning', 'No health report available for this instance.'));
      return;
    }

    var section = document.createElement('section');
    section.className = 'argus-health-modal__instance';
    var heading = document.createElement('h4');
    heading.textContent = instanceName(found.instance);
    section.appendChild(heading);
    var content = document.createElement('div');
    section.appendChild(content);
    body.appendChild(section);
    // What is left of the maximum height of the panel (85vh) below the title and the heading.
    report.render(found.instance, content, 'calc(85vh - 7.5rem)');
  }

  // Font Awesome Free 6.7.2 "heart-pulse" (solid, https://fontawesome.com, icons licensed CC BY 4.0), as an
  // icon definition like the diagnostics icons of argus-diagnostics.js.
  var HEALTH_ICON = {
    prefix: 'fas',
    iconName: 'heart-pulse',
    icon: [512, 512, [], 'f21e',
      'M228.3 469.1L47.6 300.4c-4.2-3.9-8.2-8.1-11.9-12.4l87 0c22.6 0 43-13.6 51.7-34.5l10.5-25.2 49.3 109.5c3.8 8.5 12.1 14 21.4 14.1s17.8-5 22-13.3L320 253.7l1.7 3.4c9.5 19 28.9 31 50.1 31l104.5 0c-3.7 4.3-7.7 8.5-11.9 12.4L283.7 469.1c-7.5 7-17.4 10.9-27.7 10.9s-20.2-3.9-27.7-10.9zM503.7 240l-132 0c-3 0-5.8-1.7-7.2-4.4l-23.2-46.3c-4.1-8.1-12.4-13.3-21.5-13.3s-17.4 5.1-21.5 13.3l-41.4 82.8L205.9 158.2c-3.9-8.7-12.7-14.3-22.2-14.1s-18.1 5.9-21.8 14.8l-31.8 76.3c-1.2 3-4.2 4.9-7.4 4.9L16 240c-2.6 0-5 .4-7.3 1.1C3 225.2 0 208.2 0 190.9l0-5.8c0-69.9 50.5-129.5 119.4-141C165 36.5 211.4 51.4 244 84l12 12 12-12c32.6-32.6 79-47.5 124.6-39.9C461.5 55.6 512 115.2 512 185.1l0 5.8c0 16.9-2.8 33.5-8.3 49.1z'],
  };

  // Renders a Font Awesome icon definition as the <svg> SBA's font-awesome-icon component renders. It starts from
  // a shallow clone of the template button's own <svg>, so it keeps its size/alignment classes (svg-inline--fa,
  // fa-fw, ...) and scoped-style attributes; falls back to a standalone <svg>.
  function actionIcon(templateSvg, definition) {
    var width = definition.icon[0];
    var height = definition.icon[1];
    var pathData = definition.icon[4];
    var svg;
    if (templateSvg) {
      svg = templateSvg.cloneNode(false);
      var classes = (svg.getAttribute('class') || '').replace(/\bfa-(?!fw\b|xs\b|sm\b|lg\b|2xs\b)[\w-]+/g, '').trim();
      svg.setAttribute('class', classes + ' fa-' + definition.iconName);
    } else {
      svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      svg.setAttribute('class', 'svg-inline--fa fa-' + definition.iconName);
      svg.setAttribute('aria-hidden', 'true');
      svg.setAttribute('focusable', 'false');
      svg.setAttribute('role', 'img');
    }
    svg.setAttribute('data-prefix', definition.prefix);
    svg.setAttribute('data-icon', definition.iconName);
    svg.setAttribute('viewBox', '0 0 ' + width + ' ' + height);
    var path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('fill', 'currentColor');
    path.setAttribute('d', pathData);
    svg.appendChild(path);
    return svg;
  }

  // Adds an action button (e.g. "Health") next to the instance's own actions (journal, notifications,
  // unregister, ...). It is a clone of an existing button so it carries the same classes and Vue
  // scoped-style attributes, and is appended last so Vue's own patching, which anchors on its own
  // nodes, leaves it alone. action: { className, title, icon (a Font Awesome icon definition), onClick(instanceId) }.
  function upsertActionButton(group, action, instanceId, show) {
    if (!group) return;
    var existing = group.querySelector(':scope > .' + action.className);
    if (!show) {
      if (existing) existing.remove();
      return;
    }
    if (existing) {
      existing.dataset.instance = instanceId;
      return;
    }
    var template = group.querySelector('button:not([data-argus-action])');
    if (!template) return;

    var button = template.cloneNode(false);
    button.removeAttribute('id');
    button.classList.remove('is-danger', 'btn-unregister', 'btn-shutdown');
    button.classList.add(action.className);
    button.setAttribute('data-argus-action', '');
    button.type = 'button';
    button.title = action.title;
    button.setAttribute('aria-label', action.title);
    button.appendChild(actionIcon(template.querySelector('svg'), action.icon));
    button.dataset.instance = instanceId;
    button.addEventListener('click', function (event) {
      // The instance row navigates to the instance details on click.
      event.preventDefault();
      event.stopPropagation();
      action.onClick(button.dataset.instance);
    });
    group.appendChild(button);
  }

  var HEALTH_ACTION = {
    className: 'argus-health-button',
    title: 'Health report',
    icon: HEALTH_ICON,
    onClick: openReportDialog,
  };

  // Thread Dump / Memory Histogram / VM Report actions, defined by argus-diagnostics.js (none when it isn't loaded).
  var diagnosticsActions = null;

  function getDiagnosticsActions() {
    if (diagnosticsActions) return diagnosticsActions;
    var diagnostics = globalThis.ArgusDiagnostics;
    if (!diagnostics) return [];
    diagnosticsActions = diagnostics.types.map(function (type) {
      return {
        className: 'argus-diagnostics-button-' + type.key,
        title: type.label,
        icon: type.icon,
        onClick: function (instanceId) {
          openDiagnosticsDialog(instanceId, type);
        },
      };
    });
    return diagnosticsActions;
  }

  var reportAction = null;

  // The Report action, null when argus-health-report.js isn't loaded.
  function getReportAction() {
    var report = globalThis.ArgusHealthReport;
    if (!reportAction && report) {
      reportAction = {
        className: 'argus-report-button',
        title: 'Report',
        icon: report.icon,
        onClick: openHtmlReportDialog,
      };
    }
    return reportAction;
  }

  // Instance actions, in order: Health, then the diagnostics (when the instance exposes the endpoint and
  // is reachable: an OFFLINE instance cannot collect them, while an unhealthy (DOWN, ...) one still can), then
  // the Report (pulled from the instance, so it must be reachable too).
  function upsertInstanceActions(group, instance, instanceId, hasReport) {
    upsertActionButton(group, HEALTH_ACTION, instanceId, hasReport);
    var diagnostics = globalThis.ArgusDiagnostics;
    var offline = data().isOffline(instance);
    var hasDiagnostics = !!(instance && !offline && diagnostics && diagnostics.isAvailable(instance));
    getDiagnosticsActions().forEach(function (action) {
      upsertActionButton(group, action, instanceId, hasDiagnostics);
    });
    var report = getReportAction();
    if (!group || !report) return;
    var hasHtmlReport = !!(instance && !offline && globalThis.ArgusHealthReport.isAvailable(instance));
    upsertActionButton(group, report, instanceId, hasHtmlReport);
    // Keep it last when another action was added after it (e.g. the health data arrived later).
    var button = group.querySelector(':scope > .' + report.className);
    if (button && group.querySelector(':scope > .' + report.className + ' ~ [data-argus-action]')) group.appendChild(button);
  }

  // Applications list score filter: "All", "Impacted" (yellow, THRESHOLD_ERROR..THRESHOLD_WARNING) or
  // "Faulty" (red, below THRESHOLD_ERROR). It only hides what SBA rendered (on top of SBA's own text
  // filter): a service is shown when at least one of its instances is in the selected range, and an
  // expanded service only shows those instances. Instances without a score only show under "All".
  // Hiding uses an attribute rather than a class, because Vue rewrites `class` when it patches it.
  var SCORE_FILTERS = [
    { key: 'all', label: 'All', title: 'Show all instances' },
    {
      key: 'impacted',
      label: 'Impacted',
      title: 'Show instances in the warning range (health score ' + THRESHOLD_ERROR + ' - ' + THRESHOLD_WARNING + ')',
    },
    {
      key: 'faulty',
      label: 'Faulty',
      title: 'Show instances in the error range (health score below ' + THRESHOLD_ERROR + ')',
    },
  ];
  var SCORE_FILTER_STORAGE_KEY = 'argus.sba.scoreFilter';
  var HIDDEN_ATTRIBUTE = 'data-argus-score-hidden';

  function loadScoreFilter() {
    try {
      var value = sessionStorage.getItem(SCORE_FILTER_STORAGE_KEY);
      return SCORE_FILTERS.some(function (filter) { return filter.key === value; }) ? value : 'all';
    } catch (e) {
      return 'all';
    }
  }

  var scoreFilter = loadScoreFilter();

  function setScoreFilter(key) {
    scoreFilter = key;
    try {
      sessionStorage.setItem(SCORE_FILTER_STORAGE_KEY, key);
    } catch (e) {
      // storage unavailable: the selection just doesn't survive a reload
    }
    scheduleApply();
  }

  function instanceMatchesFilter(instance) {
    if (scoreFilter === 'all') return true;
    var score = extractScore(instance);
    return score !== null && scoreLevel(score) === scoreFilter;
  }

  function setHidden(element, hidden) {
    if (hidden === element.hasAttribute(HIDDEN_ATTRIBUTE)) return;
    if (hidden) {
      element.setAttribute(HIDDEN_ATTRIBUTE, '');
    } else {
      element.removeAttribute(HIDDEN_ATTRIBUTE);
    }
  }

  function setText(element, text) {
    if (element.textContent !== text) element.textContent = text;
  }

  function countByFilter(applications) {
    var counts = { all: 0, impacted: 0, faulty: 0 };
    applications.forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        counts.all++;
        var score = extractScore(instance);
        if (score === null) return;
        var level = scoreLevel(score);
        if (Object.prototype.hasOwnProperty.call(counts, level)) counts[level]++;
      });
    });
    return counts;
  }

  // "All n | Impacted n | Faulty n" segmented control, appended last to the Applications toolbar
  // (after SBA's text filter) so Vue's own patching, which anchors on its own nodes, leaves it alone.
  // Built once, then only updated in place when the counts or the selection change.
  function upsertScoreFilter(counts) {
    var input = document.querySelector('#subnavigation input[name="filter"]');
    var toolbar = input && input.closest('.flex-1') && input.closest('.flex-1').parentNode;
    if (!toolbar) return;

    var control = toolbar.querySelector(':scope > .argus-score-filter');
    if (!control) {
      control = document.createElement('div');
      control.className = 'argus-score-filter';
      var group = document.createElement('div');
      group.className = 'argus-score-filter__group';
      group.setAttribute('role', 'group');
      group.setAttribute('aria-label', 'Filter by health score');
      SCORE_FILTERS.forEach(function (filter) {
        var button = document.createElement('button');
        button.type = 'button';
        button.className = 'argus-score-filter__option argus-score-filter__option--' + filter.key;
        button.dataset.filter = filter.key;
        button.title = filter.title;
        var label = document.createElement('span');
        label.textContent = filter.label;
        button.appendChild(label);
        var count = document.createElement('span');
        count.className = 'argus-score-filter__count';
        button.appendChild(count);
        button.addEventListener('click', function () {
          setScoreFilter(filter.key);
        });
        group.appendChild(button);
      });
      control.appendChild(group);
      toolbar.appendChild(control);
    }

    control.querySelectorAll('.argus-score-filter__option').forEach(function (button) {
      var key = button.dataset.filter;
      var pressed = String(key === scoreFilter);
      if (button.getAttribute('aria-pressed') !== pressed) button.setAttribute('aria-pressed', pressed);
      var count = button.querySelector('.argus-score-filter__count');
      setText(count, String(counts[key] || 0));
      count.classList.toggle('argus-score-filter__count--some', key !== 'all' && counts[key] > 0);
    });
  }

  // Instances behind a service panel: the application with that name (grouped by application, the
  // default), otherwise the instances of that metadata group (SBA's "Ungrouped" for none); null when
  // the panel can't be matched, in which case it is never hidden.
  function panelInstances(applications, panelId) {
    var instances = null;
    applications.forEach(function (application) {
      if (application.name === panelId) instances = application.instances || [];
    });
    if (instances) return instances;
    var grouped = [];
    applications.forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        var group = (instance.registration && instance.registration.metadata && instance.registration.metadata.group) || 'Ungrouped';
        if (group === panelId) grouped.push(instance);
      });
    });
    return grouped.length > 0 ? grouped : null;
  }

  function applyApplicationsBadges(applications) {
    if (location.pathname.indexOf('applications') === -1) return;

    upsertScoreFilter(countByFilter(applications));
    var instanceById = {};
    applications.forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        instanceById[instance.id] = instance;
      });
    });

    var statsByName = collectStats(applications);
    var statsByInstanceId = {};
    var hasReportByInstanceId = {};
    var logsByInstanceId = {};
    var logsByName = {};
    var workloadByName = {};
    var pendingByName = {};
    var pendingByInstanceId = {};
    applications.forEach(function (application) {
      logsByName[application.name] = aggregateLogs(application.instances || []);
      workloadByName[application.name] = aggregateWorkload(application.instances || []);
      pendingByName[application.name] = pendingOf(application.instances || [], true);
      (application.instances || []).forEach(function (instance) {
        pendingByInstanceId[instance.id] = pendingOf([instance], false);
        if (extractReportHtml(instance) !== null) hasReportByInstanceId[instance.id] = true;
        logsByInstanceId[instance.id] = extractLogs(instance);
        var score = extractScore(instance);
        if (score !== null) {
          statsByInstanceId[instance.id] = {
            min: score,
            avg: score,
            max: score,
            count: 1,
            trend: extractTrend(instance),
            report: tooltip(instance, false),
            reportInstanceId: hasReportView(instance) ? instance.id : null,
          };
        }
      });
    });

    // Service-level: one badge per group title, found via the title button and matched
    // back to an application through the nearest ancestor with an id. Only matches (and
    // only shows a badge) when the list is grouped by application - the default, and the
    // only case where the aggregate is unambiguous; a custom metadata group can span
    // several applications and is intentionally left alone.
    document.querySelectorAll('header h3 button').forEach(function (button) {
      var panel = button.closest('[id]');
      if (!panel || !panel.id) return;

      var instances = panelInstances(applications, panel.id);
      if (instances) setHidden(panel, !instances.some(instanceMatchesFilter));

      // Order within the title, same as on the instance rows: workload, logs, pending Issues/Alerts (all a sum over
      // instances), then Health.
      upsertWorkloadBadge(
        button.querySelector(':scope > .argus-workload-badge'),
        workloadByName[panel.id] || null,
        'title',
        function (badge) {
          var next =
            button.querySelector(':scope > .argus-logs-badge') ||
            button.querySelector(':scope > .argus-pending-badge') ||
            button.querySelector(':scope > .argus-health-badge');
          button.insertBefore(badge, next);
        },
      );

      upsertLogsBadge(
        button.querySelector(':scope > .argus-logs-badge:not(.argus-workload-badge)'),
        logsByName[panel.id] || null,
        'title',
        function (badge) {
          var next =
            button.querySelector(':scope > .argus-pending-badge') || button.querySelector(':scope > .argus-health-badge');
          button.insertBefore(badge, next);
        },
      );

      upsertPendingBadge(
        button.querySelector(':scope > .argus-pending-badge'),
        pendingByName[panel.id] || {},
        'title',
        function (badge) {
          var healthBadge = button.querySelector(':scope > .argus-health-badge');
          button.insertBefore(badge, healthBadge);
        },
      );

      upsertBadge(button.querySelector('.argus-health-badge'), statsByName[panel.id], 'title', function (badge) {
        button.appendChild(badge);
      });
    });

    // Instance-level: the same "Health [pill]" badge, single value, no avg/max, plus the
    // "Health" report button among the instance's actions.
    document.querySelectorAll('li[data-testid]').forEach(function (li) {
      var instanceId = li.dataset.testid;
      var instance = instanceById[instanceId];
      if (instance) setHidden(li, !instanceMatchesFilter(instance));

      var actions = li.querySelector('.application-list-item__header__actions');
      upsertInstanceActions(actions, instance, instanceId, hasReportByInstanceId[instanceId] === true);

      var info = li.querySelector('.instance-item-information');
      if (!info) return;
      shortenInstanceUrl(info);
      upsertUptime(info, instance ? data().uptime(instance) : null);

      // Order after the instance info: memory badge, workload badge, logs badge, then the count pills kept together (pending
      // Issues/Alerts badge, then Health badge last, next to the instance actions).
      upsertMemoryBadge(info, extractMemory(instance));

      upsertWorkloadBadge(
        info.parentNode.querySelector(':scope > .argus-workload-badge'),
        instance ? extractWorkload(instance) : null,
        'inline',
        function (badge) {
          var previous = info.parentNode.querySelector(':scope > .argus-memory-badge');
          (previous || info).insertAdjacentElement('afterend', badge);
        },
      );

      upsertLogsBadge(
        info.parentNode.querySelector(':scope > .argus-logs-badge:not(.argus-workload-badge)'),
        logsByInstanceId[instanceId] || null,
        'inline',
        function (badge) {
          var previous =
            info.parentNode.querySelector(':scope > .argus-workload-badge') ||
            info.parentNode.querySelector(':scope > .argus-memory-badge');
          (previous || info).insertAdjacentElement('afterend', badge);
        },
      );

      upsertPendingBadge(
        info.parentNode.querySelector(':scope > .argus-pending-badge'),
        pendingByInstanceId[instanceId] || {},
        'inline',
        function (badge) {
          var previous =
            info.parentNode.querySelector(':scope > .argus-logs-badge:not(.argus-workload-badge)') ||
            info.parentNode.querySelector(':scope > .argus-workload-badge') ||
            info.parentNode.querySelector(':scope > .argus-memory-badge');
          (previous || info).insertAdjacentElement('afterend', badge);
        },
      );

      var stats = statsByInstanceId[instanceId] || null;
      var existing = info.parentNode.querySelector(':scope > .argus-health-badge');

      upsertBadge(existing, stats, 'inline', function (badge) {
        var previous =
          info.parentNode.querySelector(':scope > .argus-pending-badge') ||
          info.parentNode.querySelector(':scope > .argus-logs-badge:not(.argus-workload-badge)') ||
          info.parentNode.querySelector(':scope > .argus-workload-badge') ||
          info.parentNode.querySelector(':scope > .argus-memory-badge');
        (previous || info).insertAdjacentElement('afterend', badge);
      });
    });
  }

  function install(context) {
    var applicationStoreFactory = context.applicationStore;
    var store;
    try {
      store = applicationStoreFactory();
    } catch (e) {
      console.warn('[argus] health badge extension: application store not ready yet', e);
      return;
    }

    currentApplications = (store.applications && store.applications.value) || [];
    var scheduled = false;

    function schedule() {
      if (scheduled) return;
      scheduled = true;
      requestAnimationFrame(function () {
        scheduled = false;
        applyWallboardBadges(currentApplications);
        applyApplicationsBadges(currentApplications);
      });
    }

    if (store.applicationStore) {
      store.applicationStore.addEventListener('connected', schedule);
      store.applicationStore.addEventListener('changed', function (applications) {
        currentApplications = applications || [];
        schedule();
      });
      store.applicationStore.addEventListener('removed', schedule);
    }

    new MutationObserver(schedule).observe(document.body, { childList: true, subtree: true });

    // Re-applies whenever argus-instance-data.js received new data, and when a score filter is picked.
    scheduleApply = schedule;
    window.addEventListener('argus:instance-data', schedule);

    schedule();
  }

  // The health report dialog and its icon, for the other extensions (the Servers view, see argus-servers.js).
  globalThis.ArgusHealthDialog = {
    icon: HEALTH_ICON,
    open: showHealthReport,
  };

  globalThis.SBA.use({ install: install });
})();
