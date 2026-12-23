/*
 * Spring Boot Admin UI extension: a top-level "Servers" view (navbar, after Alerts; route /servers, also
 * listed in routes.txt) with one row per server (host) the monitored instances run on, its navbar label
 * carrying the number of servers (see CountHandle).
 *
 * Data comes from the "resource" actuator endpoint exposed by argus-spring-actuator (ResourceEndpoint),
 * called through SBA's instance proxy (instance.axios) like the Issues/Alerts views do. It answers the
 * resources known to the instance, grouped by type; each "SERVER" entry carries the host metrics in its
 * "data" (cores, CPU, memory, swap, disk, load, uptime, ...) and its health (score, reportSummaryText).
 *
 * Several instances usually run on the same server, each reporting it on its own: entries are grouped by
 * data.hostHostname (hostname or id as a fallback) and, per server, the entry with the lowest health score
 * is kept (the most pessimistic view of the host). The Instances column counts the instances that reported
 * the server, their names in its tooltip.
 */
(function () {
  'use strict';

  var REFRESH_INTERVAL = 10000;
  var ENDPOINT = 'resource';

  // Mirrors net.microfalx.argus.api.Health: ERROR=4, WARNING=7 (same as argus-wallboard-score.js).
  var THRESHOLD_WARNING = 7;
  var THRESHOLD_ERROR = 4;

  function hasEndpoint(instance, id) {
    if (!instance) return false;
    if (typeof instance.hasEndpoint === 'function') return instance.hasEndpoint(id);
    return (instance.endpoints || []).some(function (endpoint) {
      return endpoint && endpoint.id === id;
    });
  }

  function instanceName(instance) {
    var url = instance.registration && instance.registration.serviceUrl;
    if (!url) return instance.id;
    return url.replace(/^https?:\/\//i, '').replace(/\/+$/, '') || instance.id;
  }

  function errorMessage(error) {
    var response = error && error.response;
    if (response && response.data && response.data.message) return response.data.message;
    if (response && response.status) return 'Request failed with status ' + response.status;
    return (error && error.message) || String(error);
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
   * Groups the SERVER entries reported by the instances by host, keeping per host the entry with the lowest
   * score (an entry without a score only wins over another without one) and the instances that reported it.
   */
  function collectServers(results) {
    var byKey = {};
    results.forEach(function (result) {
      var entries = (result.resources && result.resources.SERVER) || [];
      var seen = {};
      entries.forEach(function (entry) {
        if (!entry) return;
        var key = serverKey(entry);
        if (!key) return;
        var server = byKey[key];
        if (!server) server = byKey[key] = { key: key, entry: entry, instances: [] };
        else {
          var current = scoreOf(server.entry);
          var score = scoreOf(entry);
          if (score !== null && (current === null || score < current)) server.entry = entry;
        }
        if (!seen[key]) {
          seen[key] = true;
          server.instances.push(result.source.service + ' (' + instanceName(result.source.instance) + ')');
        }
      });
    });
    return Object.keys(byKey)
      .map(function (key) {
        return byKey[key];
      })
      .sort(function (a, b) {
        return a.key.localeCompare(b.key);
      });
  }

  // "used of total" with a small usage bar below it.
  function usageCell(h, used, total) {
    if (!isNumber(total) || total <= 0 || !isNumber(used)) return h('td', { class: 'argus-num' }, '-');
    var percent = Math.max(0, Math.min(100, (used / total) * 100));
    var level = percent >= 90 ? 'argus-usage--high' : percent >= 75 ? 'argus-usage--medium' : '';
    return h('td', { class: 'argus-num', title: formatPercent(percent) + ' used' }, [
      h('div', formatBytes(used) + ' / ' + formatBytes(total)),
      h('div', { class: 'argus-usage ' + level }, h('div', { class: 'argus-usage__bar', style: 'width:' + percent.toFixed(1) + '%' })),
    ]);
  }

  function cpuCell(h, data) {
    if (!isNumber(data.cpuTotal)) return h('td', { class: 'argus-num' }, '-');
    var title = ['User: ' + formatPercent(data.cpuUser), 'System: ' + formatPercent(data.cpuSystem), 'I/O Wait: ' + formatPercent(data.cpuIoWait)];
    var percent = Math.max(0, Math.min(100, data.cpuTotal));
    var level = percent >= 90 ? 'argus-usage--high' : percent >= 75 ? 'argus-usage--medium' : '';
    return h('td', { class: 'argus-num', title: title.join('\n') }, [
      h('div', formatPercent(data.cpuTotal)),
      h('div', { class: 'argus-usage ' + level }, h('div', { class: 'argus-usage__bar', style: 'width:' + percent.toFixed(1) + '%' })),
    ]);
  }

  // Load averages are -1 where the OS does not provide them (Windows).
  function loadCell(h, data) {
    if (!isNumber(data.load1) || data.load1 < 0) return h('td', { class: 'argus-num' }, '-');
    var values = [data.load1, data.load5, data.load15].map(function (value) {
      return isNumber(value) && value >= 0 ? value.toFixed(2) : '-';
    });
    return h('td', { class: 'argus-num', title: 'Load average over 1m / 5m / 15m' }, values.join(' / '));
  }

  function healthCell(h, entry) {
    var score = scoreOf(entry);
    if (score === null) return h('td', '-');
    var summary = entry.health && entry.health.reportSummaryText;
    return h(
      'td',
      h('span', { class: 'argus-health-pill ' + scoreClass(score), title: summary && summary.trim() ? summary : 'No issues' }, score.toFixed(1)),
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
      usageCell(h, data.memoryActuallyUsed || data.memoryUsed, data.memoryTotal),
      usageCell(h, data.swapUsed, data.swapTotal),
      usageCell(h, data.diskUsed, data.diskTotal),
      loadCell(h, data),
      h('td', { class: 'argus-num' }, formatUptime(data.uptime)),
      h('td', { class: 'argus-num', title: server.instances.join('\n') }, String(server.instances.length)),
      healthCell(h, entry),
    ];
  }

  // The online instances exposing the "resource" endpoint, each with its service name.
  function sourcesOf(applications) {
    var result = [];
    (applications || []).forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        if (instance.statusInfo && instance.statusInfo.status === 'OFFLINE') return;
        if (!instance.axios || !hasEndpoint(instance, ENDPOINT)) return;
        result.push({ service: application.name, instance: instance });
      });
    });
    return result;
  }

  // Queries the given sources; resolves to { servers, errors }.
  function fetchServers(sources) {
    return Promise.all(
      sources.map(function (source) {
        return source.instance.axios
          .get('actuator/' + ENDPOINT)
          .then(function (response) {
            return { source: source, resources: response.data || {} };
          })
          .catch(function (error) {
            return { source: source, error: source.service + ' (' + instanceName(source.instance) + '): ' + errorMessage(error) };
          });
      }),
    ).then(function (results) {
      return {
        errors: results
          .filter(function (result) {
            return result.error;
          })
          .map(function (result) {
            return result.error;
          }),
        servers: collectServers(
          results.filter(function (result) {
            return !result.error;
          }),
        ),
      };
    });
  }

  /*
   * Server count shown next to the "Servers" navbar label: refreshed every REFRESH_INTERVAL while the label
   * is shown (it always is, in the navbar), and published by the view on every reload so the label matches
   * the view title right away. Null while unknown.
   */
  var countState = null;
  var countTimer = null;
  var countUsers = 0;
  var countSequence = 0;

  function getCountState() {
    if (!countState) countState = globalThis.Vue.reactive({ count: null });
    return countState;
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

  function refreshCount() {
    var sequence = ++countSequence;
    return fetchServers(sourcesOf(applicationList())).then(function (result) {
      if (sequence !== countSequence) return; // a newer refresh is under way
      // Keep the last known count when some instance did not answer and nothing was collected.
      if (result.errors.length === 0 || result.servers.length > 0) getCountState().count = result.servers.length;
    });
  }

  var CountHandle = {
    computed: {
      count: function () {
        return getCountState().count;
      },
      // Identity of the registered instances: refreshes as soon as they are known or change.
      instancesKey: function () {
        return applicationList()
          .map(function (application) {
            return (application.instances || [])
              .map(function (instance) {
                return instance.id;
              })
              .join(',');
          })
          .join(';');
      },
    },
    watch: {
      instancesKey: function () {
        refreshCount();
      },
    },
    mounted: function () {
      if (countUsers++ === 0) {
        refreshCount();
        countTimer = setInterval(refreshCount, REFRESH_INTERVAL);
      }
    },
    beforeUnmount: function () {
      if (--countUsers === 0) {
        clearInterval(countTimer);
        countTimer = null;
      }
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
    data: function () {
      return { servers: null, errors: [] };
    },
    computed: {
      sourcesKey: function () {
        return this.sources()
          .map(function (source) {
            return source.instance.id;
          })
          .join(',');
      },
    },
    watch: {
      sourcesKey: function () {
        this.reload();
      },
    },
    mounted: function () {
      this.reload();
      this.timer = setInterval(this.reload, REFRESH_INTERVAL);
    },
    beforeUnmount: function () {
      clearInterval(this.timer);
    },
    methods: {
      sources: function () {
        return sourcesOf(this.applications);
      },
      reload: function () {
        var vm = this;
        var sequence = (vm.sequence = (vm.sequence || 0) + 1);
        return fetchServers(vm.sources()).then(function (result) {
          if (sequence !== vm.sequence) return; // a newer reload is under way
          vm.errors = result.errors;
          vm.servers = result.servers;
          // Keep the navbar count in step with this title (only when every instance answered).
          if (result.errors.length === 0) getCountState().count = result.servers.length;
        });
      },
    },
    render: function () {
      var h = globalThis.Vue.h;
      var vm = this;

      var table;
      if (vm.servers === null) {
        table = h('div', { class: 'argus-empty' }, 'Loading...');
      } else if (vm.servers.length === 0) {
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
            vm.servers.map(function (server) {
              return h('tr', { key: server.key }, cells(h, server));
            }),
          ),
        ]);
      }

      var content = [];
      if (vm.errors.length > 0) {
        content.push(
          h('div', { class: 'argus-alert argus-alert--error', role: 'alert', style: 'margin: 0 0 1rem;' }, [
            h(
              'div',
              { class: 'argus-alert__text' },
              [h('p', { class: 'argus-alert__title' }, vm.errors.length === 1 ? 'Request failed' : 'Requests failed')].concat(
                vm.errors.map(function (error) {
                  return h('p', { class: 'argus-alert__message' }, error);
                }),
              ),
            ),
          ]),
        );
      }
      content.push(
        h('div', { class: 'shadow-sm border rounded break-inside-avoid mb-4' }, [
          h('header', { class: 'rounded-t flex justify-between px-4 pt-5 pb-5 border-b sm:px-6 items-center bg-white' }, [
            h('h3', { class: 'text-lg leading-6 font-medium text-gray-900 flex-1' }, [
              'Servers',
              h('sup', { class: 'argus-count' }, String(vm.servers ? vm.servers.length : 0)),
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
