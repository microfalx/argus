/*
 * Spring Boot Admin UI extension: overlays a Health pill onto the Wallboard hexagons and
 * onto the Applications list (service-level aggregate in the group title, per-instance value
 * next to each instance row), plus a "Health" action on each instance row that opens a dialog
 * with the instance health report (full report and worst items), and "Thread Dump" / "Memory Histogram" /
 * "VM Report" actions (when the instance exposes the "diagnostics" endpoint, see argus-diagnostics.js) which collect
 * one and show it in the same kind of dialog. The Applications list also shows
 * pending Issues/Alerts counts (per instance, and summed on the service title) linking to the
 * "Issues"/"Alerts" instance tabs registered by argus-issues.js, and its toolbar gets an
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

  function extractScore(instance) {
    // Fresh health when the Applications list polled it (see refreshHealth), so the pills and the
    // score filter follow score changes that don't flip the instance status; statusInfo otherwise.
    var details = healthComponents(instance);
    // SBA normalizes the actuator "components" tree into "details"; "health" is
    // the indicator key Spring derives from the healthHealthIndicator bean name.
    var health = details && details.health;
    var score = health && health.details && health.details.score;
    return typeof score === 'number' && isFinite(score) ? score : null;
  }

  function extractReport(instance) {
    var details = instance && instance.statusInfo && instance.statusInfo.details;
    var health = details && details.health;
    var report = health && health.details && health.details.reportSummaryText;
    return typeof report === 'string' && report.trim().length > 0 ? report : null;
  }

  function extractReportHtml(instance) {
    var details = instance && instance.statusInfo && instance.statusInfo.details;
    var health = details && details.health;
    var report = health && health.details && health.details.reportHtml;
    return typeof report === 'string' && report.trim().length > 0 ? report : null;
  }

  function extractSummaryHtml(instance) {
    var details = instance && instance.statusInfo && instance.statusInfo.details;
    var health = details && details.health;
    var report = health && health.details && health.details.reportSummaryHtml;
    return typeof report === 'string' && report.trim().length > 0 ? report : null;
  }

  // Warning/error counts published by the "logger" health indicator (LoggerHealthContributor):
  // per severity, a reportHtml with one colored count per window ("startup", "5m", "1h", "24h").
  function extractLogs(instance) {
    var details = instance && instance.statusInfo && instance.statusInfo.details;
    var logger = details && details.logger && details.logger.details;
    if (!logger) return null;
    var warnings = logger.warnings && logger.warnings.reportHtml;
    var errors = logger.errors && logger.errors.reportHtml;
    if (typeof warnings !== 'string' && typeof errors !== 'string') return null;
    var windows = Array.isArray(logger.windows) && logger.windows.length > 0 ? logger.windows : ['startup', '5m', '1h', '24h'];
    return {
      warnings: typeof warnings === 'string' ? warnings : null,
      errors: typeof errors === 'string' ? errors : null,
      windows: windows.join(', '),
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
      report: tooltip(worst, scores.length > 1),
      reportInstanceId: hasReportView(worst) ? worst.id : null,
    };
  }

  // Mirrors argus-health-report.js: its "Health Report" instance tab is only enabled when the
  // instance publishes a reportPath and has a service URL to resolve it against.
  function hasReportView(instance) {
    var details = instance && instance.statusInfo && instance.statusInfo.details;
    var health = details && details.health;
    var path = health && health.details && health.details.reportPath;
    var base = instance && instance.registration && instance.registration.serviceUrl;
    return typeof path === 'string' && path.length > 0 && !!base;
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

  // Pending issues/alerts, published by the "issues"/"alerts" health indicators of
  // argus-spring-actuator (IssuesHealthIndicator / AlertsHealthIndicator), each linking to the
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

  function instanceHasEndpoint(instance, id) {
    if (typeof instance.hasEndpoint === 'function') return instance.hasEndpoint(id);
    return (instance.endpoints || []).some(function (endpoint) {
      return endpoint && endpoint.id === id;
    });
  }

  // SBA only replaces an instance's statusInfo when the overall status (UP/DOWN/...) changes -
  // Instance.withStatusInfo() ignores detail-only changes - so statusInfo.details would keep showing
  // the counts from the last status flip (e.g. still 3 issues after one was acknowledged). While the
  // Applications list is shown, the health of each instance is therefore fetched directly through
  // SBA's instance proxy every HEALTH_REFRESH_MS; statusInfo.details remains the fallback.
  var HEALTH_REFRESH_MS = 10000;
  var freshHealth = {};
  var healthInFlight = {};

  function refreshHealth(applications) {
    var now = Date.now();
    applications.forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        var id = instance.id;
        if (healthInFlight[id]) return;
        if (freshHealth[id] && now - freshHealth[id].at < HEALTH_REFRESH_MS) return;
        if (instance.statusInfo && instance.statusInfo.status === 'OFFLINE') return;
        if (!instanceHasEndpoint(instance, 'health')) return;
        healthInFlight[id] = true;
        fetch(new URL('instances/' + encodeURIComponent(id) + '/actuator/health', document.baseURI), {
          headers: { Accept: 'application/vnd.spring-boot.actuator.v3+json,application/json' },
        })
          .then(function (response) {
            // DOWN/OUT_OF_SERVICE answer with 503 but still carry the components when details are shown.
            return response.ok || response.status === 503 ? response.json() : null;
          })
          .then(function (health) {
            freshHealth[id] = { at: Date.now(), components: (health && health.components) || null };
          })
          .catch(function () {
            freshHealth[id] = { at: Date.now(), components: null };
          })
          .finally(function () {
            delete healthInFlight[id];
            scheduleApply();
          });
      });
    });
  }

  function healthComponents(instance) {
    var fresh = instance && freshHealth[instance.id];
    // Ignored once it is no longer polled (e.g. on the Wallboard), where statusInfo may be newer.
    if (fresh && fresh.components && Date.now() - fresh.at < 3 * HEALTH_REFRESH_MS) return fresh.components;
    return instance && instance.statusInfo && instance.statusInfo.details;
  }

  // Set by install(): re-applies the badges on the next animation frame.
  var scheduleApply = function () {};

  // JVM memory of each instance: its own SERVICE resource (argus-spring-actuator ResourceEndpoint, selector
  // "service"), whose data is the VirtualMachine model with one entry per memory pool. Polled like the health
  // (see refreshHealth) while the Applications list is shown; the list of all resources is not used since the
  // registry behind it is shared, so it holds the JVMs of every process, not only the one asked.
  var RESOURCE_ENDPOINT = 'resource';
  var freshMemory = {};
  var memoryInFlight = {};

  function refreshMemory(applications) {
    var now = Date.now();
    applications.forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        var id = instance.id;
        if (memoryInFlight[id]) return;
        if (freshMemory[id] && now - freshMemory[id].at < HEALTH_REFRESH_MS) return;
        if (instance.statusInfo && instance.statusInfo.status === 'OFFLINE') return;
        if (!instanceHasEndpoint(instance, RESOURCE_ENDPOINT)) return;
        memoryInFlight[id] = true;
        fetch(new URL('instances/' + encodeURIComponent(id) + '/actuator/' + RESOURCE_ENDPOINT + '/service', document.baseURI), {
          headers: { Accept: 'application/vnd.spring-boot.actuator.v3+json,application/json' },
        })
          .then(function (response) {
            return response.ok ? response.json() : null;
          })
          .then(function (resource) {
            freshMemory[id] = { at: Date.now(), data: (resource && resource.data) || null };
          })
          .catch(function () {
            freshMemory[id] = { at: Date.now(), data: null };
          })
          .finally(function () {
            delete memoryInFlight[id];
            scheduleApply();
          });
      });
    });
  }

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
      return { used: pool.used, maximum: maximum, committed: pool.committed };
    }
    return null;
  }

  var MEMORY_POOLS = [
    { type: 'EDEN', label: 'Eden' },
    { type: 'TENURED', label: 'Tenured' },
  ];

  // Eden/Tenured usage of an instance; null while unknown (not polled yet, endpoint missing, stale).
  function extractMemory(instance) {
    var fresh = instance && freshMemory[instance.id];
    if (!fresh || !fresh.data || Date.now() - fresh.at > 3 * HEALTH_REFRESH_MS) return null;
    var memory = {};
    var found = false;
    MEMORY_POOLS.forEach(function (definition) {
      var pool = memoryPool(fresh.data, definition.type);
      memory[definition.type] = pool;
      if (pool) found = true;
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

  // "Eden: used / max" over a usage bar, styled like the Servers view (argus-usage in argus-servers.css).
  function appendMemoryPool(badge, label, pool) {
    if (!pool) return;
    var percent = Math.max(0, Math.min(100, (pool.used / pool.maximum) * 100));
    var row = document.createElement('span');
    row.className = 'argus-memory-row';
    var labelEl = document.createElement('span');
    labelEl.className = 'argus-memory-label';
    labelEl.textContent = label + ':';
    row.appendChild(labelEl);

    var value = document.createElement('span');
    value.className = 'argus-memory-value';
    var title = [label + ': ' + percent.toFixed(1) + '% used', 'Used: ' + formatBytes(pool.used), 'Maximum: ' + formatBytes(pool.maximum)];
    if (isNumber(pool.committed)) title.push('Committed: ' + formatBytes(pool.committed));
    value.title = title.join('\n');
    var text = document.createElement('span');
    text.textContent = formatBytes(pool.used) + ' / ' + formatBytes(pool.maximum);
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

  // Eden/Tenured usage on an instance row, after its pending Issues/Alerts badge (if any) and before its logs
  // and Health badges.
  function upsertMemoryBadge(info, memory) {
    var existing = info.parentNode.querySelector(':scope > .argus-memory-badge');
    if (!memory) {
      if (existing) existing.remove();
      return;
    }

    var sig = MEMORY_POOLS.map(function (definition) {
      var pool = memory[definition.type];
      return pool ? pool.used + '/' + pool.maximum + '/' + pool.committed : '';
    }).join('|');
    if (existing && existing.dataset.sig === sig) return;

    var badge = document.createElement('p');
    badge.className = 'argus-memory-badge is-muted';
    badge.dataset.sig = sig;
    MEMORY_POOLS.forEach(function (definition) {
      appendMemoryPool(badge, definition.label, memory[definition.type]);
    });

    if (existing) {
      existing.replaceWith(badge);
    } else {
      info.insertAdjacentElement('afterend', badge);
    }
  }

  // Count/severity of one type for one instance; null when the instance does not report it (offline,
  // or no such indicator), a zero count when everything is acknowledged.
  function extractPending(instance, type) {
    var details = healthComponents(instance);
    var indicator = details && details[type.key] && details[type.key].details;
    var count = indicator && indicator.count;
    if (typeof count !== 'number') return null;
    var instanceId = instanceHasEndpoint(instance, type.key) ? instance.id : null;
    if (count <= 0) {
      return { count: 0, severity: null, tooltip: 'Nothing pending', instanceId: instanceId };
    }
    var items = Array.isArray(indicator.items) ? indicator.items : [];
    var lines = items.slice(0, MAX_TOOLTIP_ITEMS).map(function (item) {
      return '• ' + (item.severity ? '[' + item.severity + '] ' : '') + (type.itemText(item) || '-');
    });
    if (count > lines.length && lines.length > 0) lines.push('… and ' + (count - lines.length) + ' more');
    return {
      count: count,
      severity: typeof indicator.severity === 'string' ? indicator.severity : null,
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
      // A row per type: stacked into a grid on instance rows, laid out in line on the service title.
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

  function signature(stats, variant) {
    var base = stats.count > 1 ? format(stats.min) + '|' + format(stats.avg) + '|' + format(stats.max) : format(stats.min);
    return variant + '|' + base + '|' + (stats.report || '') + '|' + (stats.reportInstanceId || '');
  }

  function buildBadge(stats, variant) {
    var badge = document.createElement('p');
    badge.className = 'argus-health-badge argus-health-badge--' + variant + ' is-muted';
    if (stats.report) badge.title = stats.report;

    var label = document.createElement('span');
    label.className = 'argus-health-label';
    label.textContent = 'Health';
    badge.appendChild(label);

    var pill = document.createElement('span');
    pill.className = 'argus-health-pill ' + severityClass(stats.min);
    pill.textContent = format(stats.min);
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

  function appendLogCount(badge, label, html, windows) {
    if (html === null) return;
    var row = document.createElement('span');
    row.className = 'argus-logs-row';
    var labelEl = document.createElement('span');
    labelEl.className = 'argus-logs-label';
    labelEl.textContent = label + ':';
    row.appendChild(labelEl);
    var value = document.createElement('span');
    value.className = 'argus-logs-value';
    value.title = label + ' logged, in order: ' + windows;
    // Rendered by the monitored application, same as the health reportHtml.
    value.innerHTML = html;
    row.appendChild(value);
    badge.appendChild(row);
  }

  // "Warnings: a/b/c/d" over "Errors: a/b/c/d" on an instance row, placed after its memory badge (if any)
  // and before its pending Issues/Alerts and Health badges.
  function upsertLogsBadge(info, logs) {
    var existing = info.parentNode.querySelector(':scope > .argus-logs-badge');
    if (!logs) {
      if (existing) existing.remove();
      return;
    }

    var sig = (logs.warnings || '') + '|' + (logs.errors || '') + '|' + logs.windows;
    if (existing && existing.dataset.sig === sig) return;

    var badge = document.createElement('p');
    badge.className = 'argus-logs-badge is-muted';
    badge.dataset.sig = sig;
    appendLogCount(badge, 'Warnings', logs.warnings, logs.windows);
    appendLogCount(badge, 'Errors', logs.errors, logs.windows);

    if (existing) {
      existing.replaceWith(badge);
    } else {
      var previous = info.parentNode.querySelector(':scope > .argus-memory-badge');
      (previous || info).insertAdjacentElement('afterend', badge);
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
    var body = openDialog('Health Report' + (found ? ' - ' + found.application.name : ''), false);

    if (!instance || extractReportHtml(instance) === null) {
      body.appendChild(alertElement('warning', 'No health report available for this instance.'));
      return;
    }
    var section = document.createElement('section');
    section.className = 'argus-health-modal__instance';

    var heading = document.createElement('h4');
    var label = document.createElement('span');
    label.textContent = instanceName(instance);
    heading.appendChild(label);
    var score = extractScore(instance);
    if (score !== null) {
      var pill = document.createElement('span');
      pill.className = 'argus-health-pill ' + severityClass(score);
      pill.textContent = format(score);
      heading.appendChild(pill);
    }
    section.appendChild(heading);

    // Both rendered as HTML by Health on the monitored application: the full report
    // (getReport) and the summary of its worst items (getWorstItemsReport).
    appendReport(section, 'Full Report', extractReportHtml(instance));
    appendReport(section, 'Worst Items', extractSummaryHtml(instance));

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

  // Instance actions, in order: Health, then the diagnostics (when the instance exposes the endpoint and
  // is reachable: an OFFLINE instance cannot collect them, while an unhealthy (DOWN, ...) one still can).
  function upsertInstanceActions(group, instance, instanceId, hasReport) {
    upsertActionButton(group, HEALTH_ACTION, instanceId, hasReport);
    var diagnostics = globalThis.ArgusDiagnostics;
    var offline = !!(instance && instance.statusInfo && instance.statusInfo.status === 'OFFLINE');
    var hasDiagnostics = !!(instance && !offline && diagnostics && diagnostics.isAvailable(instance));
    getDiagnosticsActions().forEach(function (action) {
      upsertActionButton(group, action, instanceId, hasDiagnostics);
    });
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

    refreshHealth(applications);
    refreshMemory(applications);
    var statsByName = collectStats(applications);
    var statsByInstanceId = {};
    var hasReportByInstanceId = {};
    var logsByInstanceId = {};
    var pendingByName = {};
    var pendingByInstanceId = {};
    applications.forEach(function (application) {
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

      // Order within the title: pending Issues/Alerts (sum over instances), then Health.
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

      // Order after the instance info: memory badge, logs badge, then the count pills kept together (pending
      // Issues/Alerts badge, then Health badge last, next to the instance actions).
      upsertMemoryBadge(info, extractMemory(instance));

      upsertLogsBadge(info, logsByInstanceId[instanceId] || null);

      upsertPendingBadge(
        info.parentNode.querySelector(':scope > .argus-pending-badge'),
        pendingByInstanceId[instanceId] || {},
        'inline',
        function (badge) {
          var previous =
            info.parentNode.querySelector(':scope > .argus-logs-badge') ||
            info.parentNode.querySelector(':scope > .argus-memory-badge');
          (previous || info).insertAdjacentElement('afterend', badge);
        },
      );

      var stats = statsByInstanceId[instanceId] || null;
      var existing = info.parentNode.querySelector(':scope > .argus-health-badge');

      upsertBadge(existing, stats, 'inline', function (badge) {
        var previous =
          info.parentNode.querySelector(':scope > .argus-pending-badge') ||
          info.parentNode.querySelector(':scope > .argus-logs-badge') ||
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

    // Fresh health fetches (see refreshHealth) complete asynchronously and re-apply through this;
    // the timer keeps polling while the page is otherwise idle.
    scheduleApply = schedule;
    setInterval(schedule, HEALTH_REFRESH_MS);

    schedule();
  }

  globalThis.SBA.use({ install: install });
})();
