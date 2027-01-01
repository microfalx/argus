/*
 * Spring Boot Admin UI extension: a top-level "Servers" view (navbar, after Alerts; route /servers, also
 * listed in routes.txt) with one row per server (host) the monitored instances run on, its navbar label
 * carrying the number of servers (see CountHandle).
 *
 * Data comes from the "resource" actuator endpoint exposed by argus-spring-actuator (ResourceEndpoint), as
 * polled for every instance by argus-instance-data.js (through SBA's instance proxy): only its "server"
 * selector, the server the instance itself runs on. That entry carries the host metrics in its "data"
 * (cores, CPU, memory, swap, disk, load, uptime, ...) and its health (score, trend, reportSummaryText).
 *
 * Several instances usually run on the same server, each reporting it on its own: entries are grouped by
 * data.hostHostname (hostname or id as a fallback) and, per server, the entry with the lowest health score
 * is kept (the most pessimistic view of the host). The Instances column counts the instances that reported
 * the server, their names in its tooltip.
 *
 * The Actions column has a "Health report" button which opens the health report dialog of argus-wallboard-score.js
 * (globalThis.ArgusHealthDialog, the same as the "Health" action on the instances of the Applications list) with the
 * full report and the worst items of the entry kept for the server.
 */
(function () {
  'use strict';

  var ENDPOINT = 'resource';

  // Mirrors net.microfalx.argus.api.Health: ERROR=4, WARNING=7 (same as argus-wallboard-score.js).
  var THRESHOLD_WARNING = 7;
  var THRESHOLD_ERROR = 4;

  function data() {
    return globalThis.ArgusInstanceData;
  }

  function instanceName(instance) {
    var url = instance.registration && instance.registration.serviceUrl;
    if (!url) return instance.id;
    return url.replace(/^https?:\/\//i, '').replace(/\/+$/, '') || instance.id;
  }

  function isNumber(value) {
    return typeof value === 'number' && isFinite(value);
  }

  function scoreOf(entry) {
    var score = entry && entry.health && entry.health.score;
    return isNumber(score) ? score : null;
  }

  function scoreClass(score) {
    if (score >= THRESHOLD_WARNING) return 'argus-health-green';
    if (score >= THRESHOLD_ERROR) return 'argus-health-yellow';
    return 'argus-health-red';
  }

  var UNITS = ['B', 'KB', 'MB', 'GB', 'TB', 'PB'];

  function formatBytes(bytes) {
    if (!isNumber(bytes) || bytes < 0) return '-';
    var index = 0;
    var value = bytes;
    while (value >= 1024 && index < UNITS.length - 1) {
      value /= 1024;
      index++;
    }
    return (index === 0 || value >= 100 ? value.toFixed(0) : value.toFixed(1)) + ' ' + UNITS[index];
  }

  function formatPercent(value) {
    return isNumber(value) ? value.toFixed(1) + '%' : '-';
  }

  // Server uptime is reported in seconds.
  function formatUptime(seconds) {
    if (!isNumber(seconds) || seconds <= 0) return '-';
    var days = Math.floor(seconds / 86400);
    var hours = Math.floor((seconds % 86400) / 3600);
    var minutes = Math.floor((seconds % 3600) / 60);
    if (days > 0) return days + 'd ' + hours + 'h';
    if (hours > 0) return hours + 'h ' + minutes + 'm';
    return minutes + 'm';
  }

  function serverKey(entry) {
    var data = entry.data || {};
    return data.hostHostname || data.hostname || entry.id || entry.name;
  }

  /*
   * Groups the servers reported by the instances by host, keeping per host the entry with the lowest score (an
   * entry without a score only wins over another without one) and the instances that reported it.
   */
  function collectServers(results) {
    var byKey = {};
    results.forEach(function (result) {
      var entry = result.server;
      var key = serverKey(entry);
      if (!key) return;
      var reporter = result.source.service + ' (' + instanceName(result.source.instance) + ')';
      var server = byKey[key];
      if (!server) server = byKey[key] = { key: key, entry: entry, reporter: reporter, instances: [] };
      else {
        var current = scoreOf(server.entry);
        var score = scoreOf(entry);
        if (score !== null && (current === null || score < current)) {
          server.entry = entry;
          server.reporter = reporter;
        }
      }
      server.instances.push(reporter);
    });
    return Object.keys(byKey)
      .map(function (key) {
        return byKey[key];
      })
      .sort(function (a, b) {
        return a.key.localeCompare(b.key);
      });
  }

  // The glyph of a trend (argus-trend.js) after a value (usage or load, so lower is better), preceded by a space; null for
  // an unknown or missing trend.
  function trendGlyph(h, name, trend) {
    var trends = globalThis.ArgusTrend;
    if (!trends.isKnown(trend)) return null;
    return [
      ' ',
      h(
        'span',
        { class: trends.toClass(trend), title: name + ': ' + trends.toDescription(trend, trends.LOWER_IS_BETTER) },
        trends.toText(trend, trends.LOWER_IS_BETTER),
      ),
    ];
  }

  // "used of total", with the trend of the usage, and a small usage bar below it.
  function usageCell(h, name, used, total, trend) {
    if (!isNumber(total) || total <= 0 || !isNumber(used)) return h('td', { class: 'argus-num' }, '-');
    var percent = Math.max(0, Math.min(100, (used / total) * 100));
    var level = percent >= 90 ? 'argus-usage--high' : percent >= 75 ? 'argus-usage--medium' : '';
    return h('td', { class: 'argus-num', title: formatPercent(percent) + ' used' }, [
      h('div', [formatBytes(used) + ' / ' + formatBytes(total), trendGlyph(h, name, trend)]),
      h('div', { class: 'argus-usage ' + level }, h('div', { class: 'argus-usage__bar', style: 'width:' + percent.toFixed(1) + '%' })),
    ]);
  }

  function cpuCell(h, data) {
    if (!isNumber(data.cpuTotal)) return h('td', { class: 'argus-num' }, '-');
    var title = ['User: ' + formatPercent(data.cpuUser), 'System: ' + formatPercent(data.cpuSystem), 'I/O Wait: ' + formatPercent(data.cpuIoWait)];
    var percent = Math.max(0, Math.min(100, data.cpuTotal));
    var level = percent >= 90 ? 'argus-usage--high' : percent >= 75 ? 'argus-usage--medium' : '';
    return h('td', { class: 'argus-num', title: title.join('\n') }, [
      h('div', [formatPercent(data.cpuTotal), trendGlyph(h, 'CPU', data.cpuTotalTrend)]),
      h('div', { class: 'argus-usage ' + level }, h('div', { class: 'argus-usage__bar', style: 'width:' + percent.toFixed(1) + '%' })),
    ]);
  }

  // Load averages are -1 where the OS does not provide them (Windows).
  function loadCell(h, data) {
    if (!isNumber(data.load1) || data.load1 < 0) return h('td', { class: 'argus-num' }, '-');
    var content = [];
    [
      { name: '1m', value: data.load1, trend: data.load1Trend },
      { name: '5m', value: data.load5, trend: data.load5Trend },
      { name: '15m', value: data.load15, trend: data.load15Trend },
    ].forEach(function (load, index) {
      var known = isNumber(load.value) && load.value >= 0;
      if (index > 0) content.push(' / ');
      content.push(known ? load.value.toFixed(2) : '-');
      if (known) content.push(trendGlyph(h, 'Load ' + load.name, load.trend));
    });
    return h('td', { class: 'argus-num', title: 'Load average over 1m / 5m / 15m' }, content);
  }

  function healthCell(h, entry) {
    var score = scoreOf(entry);
    if (score === null) return h('td', '-');
    var summary = entry.health.reportSummaryText;
    var trend = globalThis.ArgusTrend;
    var known = trend.isKnown(entry.health.trend);
    return h(
      'td',
      h('span', { class: 'argus-health-pill ' + scoreClass(score), title: summary && summary.trim() ? summary : 'No issues' }, [
        score.toFixed(1),
        known
          ? h(
              'span',
              { class: 'argus-health-trend', title: trend.toDescription(entry.health.trend, trend.HIGHER_IS_BETTER) },
              trend.toText(entry.health.trend, trend.HIGHER_IS_BETTER),
            )
          : null,
      ]),
    );
  }

  // Opens the health report dialog (argus-wallboard-score.js) for the entry kept for a server.
  function openReport(server) {
    var health = server.entry.health || {};
    globalThis.ArgusHealthDialog.open({
      title: 'Health Report - ' + server.key,
      name: server.key,
      subtitle: server.instances.length > 1 ? 'Lowest score, reported by ' + server.reporter : 'Reported by ' + server.reporter,
      score: scoreOf(server.entry),
      trend: health.trend,
      reportHtml: health.reportHtml,
      summaryHtml: health.reportSummaryHtml,
      emptyMessage: 'No health report available for this server.',
    });
  }

  // The icon (a Font Awesome icon definition) as an inline <svg>, sized to the text like SBA's action icons.
  function icon(h, definition) {
    return h(
      'svg',
      { class: 'argus-icon', viewBox: '0 0 ' + definition.icon[0] + ' ' + definition.icon[1], 'aria-hidden': 'true', focusable: 'false' },
      h('path', { fill: 'currentColor', d: definition.icon[4] }),
    );
  }

  function actionsCell(h, server) {
    var dialog = globalThis.ArgusHealthDialog;
    var health = server.entry.health;
    if (!dialog || !health || !health.reportHtml) return h('td');
    return h(
      'td',
      { class: 'argus-actions' },
      h(
        'button',
        {
          type: 'button',
          class: 'argus-btn argus-icon-btn',
          title: 'Health report',
          'aria-label': 'Health report',
          onClick: function () {
            openReport(server);
          },
        },
        icon(h, dialog.icon),
      ),
    );
  }

  var HEADERS = [
    { label: 'Server' },
    { label: 'OS' },
    { label: 'Cores', numeric: true },
    { label: 'CPU', numeric: true },
    { label: 'Memory', numeric: true },
    { label: 'Swap', numeric: true },
    { label: 'Disk', numeric: true },
    { label: 'Load', numeric: true },
    { label: 'Uptime', numeric: true },
    { label: 'Instances', numeric: true },
    { label: 'Health' },
    { label: 'Actions' },
  ];

  function cells(h, server) {
    var entry = server.entry;
    var data = entry.data || {};
    var os = data.os || {};
    var hostname = data.hostname || server.key;
    return [
      h('td', { title: entry.name && entry.name !== hostname ? entry.name : '' }, [
        h('div', { class: 'argus-title' }, server.key),
        hostname !== server.key ? h('div', { class: 'argus-sub' }, hostname) : null,
      ]),
      h('td', [h('div', os.name || '-'), os.version ? h('div', { class: 'argus-sub' }, os.version) : null]),
      h('td', { class: 'argus-num', title: isNumber(data.threads) ? data.threads + ' hardware threads' : '' }, isNumber(data.cores) ? String(data.cores) : '-'),
      cpuCell(h, data),
      usageCell(h, 'Memory', data.memoryActuallyUsed || data.memoryUsed, data.memoryTotal, data.memoryActuallyUsed ? data.memoryActuallyUsedTrend : data.memoryUsedTrend),
      usageCell(h, 'Swap', data.swapUsed, data.swapTotal),
      usageCell(h, 'Disk', data.diskUsed, data.diskTotal, data.diskUsedTrend),
      loadCell(h, data),
      h('td', { class: 'argus-num' }, formatUptime(data.uptime)),
      h('td', { class: 'argus-num', title: server.instances.join('\n') }, String(server.instances.length)),
      healthCell(h, entry),
      actionsCell(h, server),
    ];
  }

  // The online instances exposing the "resource" endpoint, each with its service name.
  function sourcesOf(applications) {
    var result = [];
    (applications || []).forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        if (data().isOffline(instance)) return;
        if (!data().hasEndpoint(instance, ENDPOINT)) return;
        result.push({ service: application.name, instance: instance });
      });
    });
    return result;
  }

  /*
   * The servers reported by the given sources, from the last data polled; resolves to { servers, errors, loading },
   * loading while some source has not answered yet (neither data nor error). A source whose last request failed is
   * listed in errors, but its last data (until stale) still counts.
   */
  function collect(sources) {
    var results = [];
    var errors = [];
    var loading = false;
    sources.forEach(function (source) {
      var server = data().server(source.instance);
      var error = data().error(source.instance, 'server');
      if (error) errors.push(source.service + ' (' + instanceName(source.instance) + '): ' + error);
      if (server) results.push({ source: source, server: server });
      else if (!data().isKnown(source.instance, 'server')) loading = true;
    });
    return { servers: collectServers(results), errors: errors, loading: loading };
  }

  function applicationList() {
    var useStore = globalThis.SBA && globalThis.SBA.useApplicationStore;
    if (typeof useStore !== 'function') return [];
    try {
      var applications = useStore().applications;
      return (applications && applications.value) || [];
    } catch (e) {
      return []; // store not created yet
    }
  }

  // Server count next to the "Servers" navbar label; null while unknown. Recomputed on every data update.
  var CountHandle = {
    computed: {
      count: function () {
        data().version(); // follow every data update
        var result = collect(sourcesOf(applicationList()));
        return result.loading && result.servers.length === 0 ? null : result.servers.length;
      },
    },
    render: function () {
      var h = globalThis.Vue.h;
      var count = this.count;
      // Same pill as the Issues/Alerts navbar labels (argus-issues.css).
      return h('span', { class: 'argus-nav-label' }, [
        'Servers',
        typeof count === 'number' ? h('sup', { class: 'argus-count argus-nav-count argus-navbar-count', title: count + ' servers' }, String(count)) : null,
      ]);
    },
  };

  var ServersView = {
    props: { applications: { type: Array, default: function () { return []; } } },
    inheritAttrs: false,
    computed: {
      result: function () {
        data().version(); // follow every data update
        return collect(sourcesOf(this.applications));
      },
    },
    render: function () {
      var h = globalThis.Vue.h;
      var vm = this;

      var servers = vm.result.servers;
      var errors = vm.result.errors;
      var table;
      if (vm.result.loading && servers.length === 0) {
        table = h('div', { class: 'argus-empty' }, 'Loading...');
      } else if (servers.length === 0) {
        table = h('div', { class: 'argus-empty' }, 'No servers reported');
      } else {
        table = h('table', { class: 'argus-table argus-servers' }, [
          h(
            'thead',
            h(
              'tr',
              HEADERS.map(function (header) {
                return h('th', header.numeric ? { class: 'argus-num' } : {}, header.label);
              }),
            ),
          ),
          h(
            'tbody',
            servers.map(function (server) {
              return h('tr', { key: server.key }, cells(h, server));
            }),
          ),
        ]);
      }

      var content = [];
      if (errors.length > 0) {
        content.push(
          h('div', { class: 'argus-alert argus-alert--error', role: 'alert', style: 'margin: 0 0 1rem;' }, [
            h(
              'div',
              { class: 'argus-alert__text' },
              [h('p', { class: 'argus-alert__title' }, errors.length === 1 ? 'Request failed' : 'Requests failed')].concat(
                errors.map(function (error) {
                  return h('p', { class: 'argus-alert__message' }, error);
                }),
              ),
            ),
          ]),
        );
      }
      content.push(
        h('div', { class: 'shadow-sm border rounded border-gray-200 break-inside-avoid mb-4' }, [
          h('header', { class: 'rounded-t flex justify-between px-4 py-2.5 border-b border-gray-200 items-center bg-white' }, [
            h('h3', { class: 'text-lg leading-6 font-medium text-gray-900 flex-1' }, [
              'Servers',
              h('sup', { class: 'argus-count' }, String(servers.length)),
            ]),
          ]),
          h('div', { class: 'rounded-b bg-white argus-table-wrapper' }, [table]),
        ]),
      );
      return h('section', { class: 'relative' }, [h('div', { class: 'flex-1 px-2 md:px-6 py-6' }, content)]);
    },
  };

  globalThis.SBA.use({
    install: function (context) {
      // After Alerts (order 11, see argus-issues.js). The path is listed in routes.txt so the server serves
      // the UI on a direct load of it. The name must not contain "instance": the navbar skips such views.
      context.viewRegistry.addView({
        name: 'argus-servers',
        path: '/servers',
        label: 'Servers',
        handle: CountHandle,
        order: 12,
        component: ServersView,
      });
    },
  });
})();
