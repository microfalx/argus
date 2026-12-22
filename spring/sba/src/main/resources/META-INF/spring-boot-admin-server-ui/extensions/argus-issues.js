/*
 * Spring Boot Admin UI extension: adds two tabs to the instance details page ("Health" sidebar section,
 * after "Report", Alerts first; the group and its icon are set up in argus-health-report.js):
 *
 *   "Issues" (route instances/argus-issues) - active Argus issues
 *   "Alerts" (route instances/argus-alerts) - pending Argus alerts
 *
 * and the same two as top-level views (navbar, after Applications) listing the entries of all instances,
 * with leading Service and Instance columns (routes /issues and /alerts, also listed in routes.txt), their
 * navbar labels carrying a count of the pending entries (as do the instance tabs; see createCountHandle);
 * each with commands to acknowledge one entry or all of them. The Applications list links to these tabs
 * from its pending Issues/Alerts counts (see argus-wallboard-score.js), so keep the route names in sync.
 *
 * Data comes from the "issues" and "alerts" actuator endpoints exposed by argus-spring-actuator
 * (IssuesEndpoint / AlertsEndpoint), called through SBA's own instance proxy (instance.axios, whose base
 * URL is "instances/{id}") - the same way SBA's built-in tabs call actuator endpoints, so the browser
 * never needs direct access to the monitored application:
 *
 *   GET  actuator/{issues|alerts}        list             POST actuator/{issues|alerts}        acknowledge all
 *   GET  actuator/{issues|alerts}/{id}   one entry        POST actuator/{issues|alerts}/{id}   acknowledge one
 *
 * The "issues" and "alerts" health indicators carry the same information (summarized) in the health
 * details, which SBA polls anyway; after an acknowledgement the tab reloads its list right away, while
 * the health status (and the counts in the Applications list) catch up on SBA's next status poll.
 */
(function () {
  'use strict';

  var HEALTH_GROUP = 'Health'; // keep in sync with argus-health-report.js
  var REFRESH_INTERVAL = 10000;
  var JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

  function hasEndpoint(instance, id) {
    if (!instance) return false;
    if (typeof instance.hasEndpoint === 'function') return instance.hasEndpoint(id);
    var endpoints = instance.endpoints || [];
    return endpoints.some(function (endpoint) {
      return endpoint && endpoint.id === id;
    });
  }

  function severityClass(severity) {
    switch (severity) {
      case 'CRITICAL':
      case 'ERROR':
        return 'argus-sev-critical';
      case 'HIGH':
        return 'argus-sev-high';
      case 'MEDIUM':
      case 'WARN':
        return 'argus-sev-medium';
      case 'LOW':
        return 'argus-sev-low';
      default:
        return 'argus-sev-notice';
    }
  }

  function label(value) {
    if (typeof value !== 'string' || value.length === 0) return '-';
    return value
      .toLowerCase()
      .split('_')
      .map(function (word) {
        return word.charAt(0).toUpperCase() + word.slice(1);
      })
      .join(' ');
  }

  function errorMessage(error) {
    var response = error && error.response;
    if (response && response.data && response.data.message) return response.data.message;
    if (response && response.status) return 'Request failed with status ' + response.status;
    return (error && error.message) || String(error);
  }

  function badge(h, severity) {
    return h('span', { class: 'argus-badge ' + severityClass(severity) }, label(severity));
  }

  // A header group: one cell spanning its columns in the first header row, its columns in the second.
  var OCCURRENCES_HEADER = { label: 'Occurrences', columns: ['Pending', 'Total'], numeric: true };
  var DETECTED_HEADER = { label: 'Detected', columns: ['First', 'Last'] };

  function occurrenceCells(h, item) {
    return [
      h('td', { class: 'argus-num' }, String(item.pendingOccurrences)),
      h('td', { class: 'argus-num' }, String(item.totalOccurrences)),
    ];
  }

  // When the entry was first/last detected (how long ago), the exact time as a tooltip.
  function detectedCells(h, item) {
    return [
      h('td', { title: item.createdAt || '' }, item.createdAge || '-'),
      h('td', { title: item.modifiedAt || '' }, item.modifiedAge || '-'),
    ];
  }

  // When the entry was last acknowledged ("Never" until the first acknowledgement), the exact time as a tooltip.
  function acknowledgedCell(h, item) {
    return h('td', { title: item.acknowledgedAt || '' }, item.acknowledgedAge || 'Never');
  }

  // Per-type configuration: endpoint, titles and how one entry is rendered as a table row.
  // A header is either a column label or a group (see OCCURRENCES_HEADER).
  var TYPES = {
    issues: {
      endpoint: 'issues',
      title: 'Issues',
      singular: 'issue',
      empty: 'No active issues',
      headers: ['Type', 'Severity', 'Module', 'Issue', OCCURRENCES_HEADER, DETECTED_HEADER, 'Last Ack.', ''],
      cells: function (h, issue) {
        return [
          h('td', label(issue.type)),
          h('td', badge(h, issue.severity)),
          h('td', issue.module || '-'),
          h('td', { class: 'argus-wrap' }, [
            h('div', { class: 'argus-title' }, issue.name),
            issue.description ? h('div', { class: 'argus-sub argus-desc' }, issue.description) : null,
            issue.attributesDescription ? h('div', { class: 'argus-sub argus-attrs' }, issue.attributesDescription) : null,
          ]),
        ].concat(occurrenceCells(h, issue), detectedCells(h, issue), [acknowledgedCell(h, issue)]);
      },
    },
    alerts: {
      endpoint: 'alerts',
      title: 'Alerts',
      singular: 'alert',
      empty: 'No pending alerts',
      headers: ['Failure Type', 'Severity', 'Message', OCCURRENCES_HEADER, DETECTED_HEADER, 'Last Ack.', ''],
      cells: function (h, alert) {
        return [
          h('td', { title: alert.failureClass }, alert.failureType || '-'),
          h('td', badge(h, alert.severity)),
          h('td', { class: 'argus-wrap' }, h('div', { class: 'argus-message' }, alert.message || '-')),
        ].concat(occurrenceCells(h, alert), detectedCells(h, alert), [acknowledgedCell(h, alert)]);
      },
    },
  };

  // Display name of an instance: its service URL (as the Applications list shows it) without the
  // http(s):// prefix and any trailing slash, so just the host[:port][/path] remains.
  function instanceName(instance) {
    var url = instance.registration && instance.registration.serviceUrl;
    if (!url) return instance.id;
    return url.replace(/^https?:\/\//i, '').replace(/\/+$/, '') || instance.id;
  }

  /*
   * Counts shown next to the "Issues"/"Alerts" labels, in the navbar (totals across all instances, as
   * the top-level views show them in their titles) and in an instance's "Health" side menu (that
   * instance's own, as its tabs show them). Taken from the "issues"/"alerts" health indicators (their
   * "count" detail is the size of the same list the endpoints return), with one health request per
   * instance every REFRESH_INTERVAL while any of these labels is shown. The views also publish their
   * own row count on every reload, so a label matches the title next to it right away.
   *
   * Shape: { issues, alerts, byInstance: { <instanceId>: { issues, alerts } } }, null while unknown.
   */
  var counts = null;
  var countsTimer = null;
  var countsUsers = 0;
  var countsSequence = 0;
  var COUNT_KEYS = ['issues', 'alerts'];

  function getCounts() {
    if (!counts) counts = globalThis.Vue.reactive({ issues: null, alerts: null, byInstance: {} });
    return counts;
  }

  function setInstanceCount(instanceId, key, value) {
    var byInstance = getCounts().byInstance;
    if (!byInstance[instanceId]) byInstance[instanceId] = { issues: null, alerts: null };
    byInstance[instanceId][key] = value;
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

  function refreshCounts() {
    var sequence = ++countsSequence;
    var requests = [];
    applicationList().forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        if (instance.statusInfo && instance.statusInfo.status === 'OFFLINE') return;
        if (!instance.axios || !hasEndpoint(instance, 'health')) return;
        requests.push(
          instance.axios
            .get('actuator/health', {
              headers: { Accept: 'application/vnd.spring-boot.actuator.v3+json,application/json' },
              // DOWN/OUT_OF_SERVICE answer with 503 but still carry the components.
              validateStatus: function (status) {
                return status === 200 || status === 503;
              },
            })
            .then(function (response) {
              return { id: instance.id, components: (response.data && response.data.components) || {} };
            })
            .catch(function () {
              return { id: instance.id, components: null };
            }),
        );
      });
    });
    return Promise.all(requests).then(function (results) {
      if (sequence !== countsSequence) return; // a newer refresh is under way
      var state = getCounts();
      COUNT_KEYS.forEach(function (key) {
        var total = 0;
        results.forEach(function (result) {
          var indicator = result.components && result.components[key];
          var count = indicator && indicator.details && indicator.details.count;
          // An instance that did not answer keeps its last known count.
          if (result.components) setInstanceCount(result.id, key, typeof count === 'number' ? count : 0);
          var known = state.byInstance[result.id] && state.byInstance[result.id][key];
          total += typeof known === 'number' ? known : 0;
        });
        state[key] = total;
      });
    });
  }

  /*
   * Label with a superscript count pill (hidden only while the count is still unknown). In the navbar (perInstance false)
   * it shows the total; in the instance side menu, the count of the instance in the current route.
   */
  function createCountHandle(type, perInstance) {
    return {
      computed: {
        count: function () {
          var state = getCounts();
          if (!perInstance) return state[type.endpoint];
          var instanceId = this.$route && this.$route.params && this.$route.params.instanceId;
          var entry = instanceId && state.byInstance[instanceId];
          return entry ? entry[type.endpoint] : null;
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
          refreshCounts();
        },
      },
      mounted: function () {
        if (countsUsers++ === 0) {
          refreshCounts();
          countsTimer = setInterval(refreshCounts, REFRESH_INTERVAL);
        }
      },
      beforeUnmount: function () {
        if (--countsUsers === 0) {
          clearInterval(countsTimer);
          countsTimer = null;
        }
      },
      render: function () {
        var h = globalThis.Vue.h;
        var count = this.count;
        return h('span', { class: 'argus-nav-label' }, [
          type.title,
          typeof count === 'number'
            ? h('sup', { class: 'argus-count argus-nav-count' + (perInstance ? '' : ' argus-navbar-count'), title: count + ' pending ' + type.endpoint }, String(count))
            : null,
        ]);
      },
    };
  }

  /*
   * Creates the view of one type, either for one instance (an instance tab, which gets the `instance`
   * prop) or across all instances (a top-level view, which gets the `applications` prop from SBA's
   * shell). The cross-instance view lists the entries of every instance exposing the endpoint (offline
   * ones skipped), sorted by service then instance, with two extra leading columns: Service and Instance
   * (a link to the instance's own tab). Acknowledgements go to the instance owning the entry;
   * "Acknowledge all" goes to every instance listed.
   */
  function createView(type, global) {
    return {
      props: global
        ? { applications: { type: Array, default: function () { return []; } } }
        : { instance: { type: Object, required: true } },
      inheritAttrs: false,
      data: function () {
        return {
          items: null,
          errors: [],
          busy: false,
        };
      },
      computed: {
        // Identity of the instances queried; reloads when it changes (e.g. the first application
        // list arrives, an instance registers or goes offline). Status-only changes are ignored.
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
        // The instances to query, each with its service name, sorted by service then instance.
        sources: function () {
          if (!global) return [{ service: null, instance: this.instance }];
          var result = [];
          (this.applications || []).forEach(function (application) {
            (application.instances || []).forEach(function (instance) {
              if (instance.statusInfo && instance.statusInfo.status === 'OFFLINE') return;
              if (!hasEndpoint(instance, type.endpoint)) return;
              result.push({ service: application.name, instance: instance });
            });
          });
          return result.sort(function (a, b) {
            return a.service.localeCompare(b.service) || instanceName(a.instance).localeCompare(instanceName(b.instance));
          });
        },
        // Not reactive on purpose (not in data): the instances keep their own axios clients.
        instanceOf: function (instanceId) {
          return (this.instancesById && this.instancesById[instanceId]) || null;
        },
        sourceError: function (source, error) {
          var message = errorMessage(error);
          return global ? source.service + ' (' + instanceName(source.instance) + '): ' + message : message;
        },
        reload: function () {
          var vm = this;
          var sources = vm.sources();
          var sequence = (vm.sequence = (vm.sequence || 0) + 1);
          return Promise.all(
            sources.map(function (source) {
              return source.instance.axios
                .get('actuator/' + type.endpoint)
                .then(function (response) {
                  return { source: source, items: response.data || [] };
                })
                .catch(function (error) {
                  return { source: source, error: vm.sourceError(source, error) };
                });
            }),
          ).then(function (results) {
            if (sequence !== vm.sequence) return; // a newer reload is under way
            var items = [];
            var errors = [];
            var instancesById = {};
            results.forEach(function (result) {
              var instance = result.source.instance;
              instancesById[instance.id] = instance;
              if (result.error) {
                errors.push(result.error);
                return;
              }
              result.items.forEach(function (item) {
                items.push({
                  key: instance.id + '/' + item.id,
                  service: result.source.service,
                  instanceId: instance.id,
                  instanceName: instanceName(instance),
                  item: item,
                });
              });
            });
            vm.instancesById = instancesById;
            vm.items = items;
            vm.errors = errors;
            // Keep the navbar / side menu count in step with this title (only when every instance answered).
            if (errors.length === 0) {
              if (global) getCounts()[type.endpoint] = items.length;
              else setInstanceCount(vm.instance.id, type.endpoint, items.length);
            }
          });
        },
        // Acknowledges one entry of one instance (id given) or all entries of the given instances.
        acknowledge: function (instanceIds, id) {
          var vm = this;
          if (vm.busy) return;
          vm.busy = true;
          var path = 'actuator/' + type.endpoint + (id ? '/' + encodeURIComponent(id) : '');
          var failures = [];
          Promise.all(
            instanceIds.map(function (instanceId) {
              var instance = vm.instanceOf(instanceId);
              if (!instance) return null;
              return instance.axios.post(path, {}, JSON_HEADERS).catch(function (error) {
                failures.push(vm.sourceError({ service: vm.serviceOf(instanceId), instance: instance }, error));
              });
            }),
          )
            .then(function () {
              if (!global) refreshCounts();
              return vm.reload();
            })
            .finally(function () {
              vm.errors = failures.concat(vm.errors);
              vm.busy = false;
            });
        },
        serviceOf: function (instanceId) {
          var row = (this.items || []).find(function (row) {
            return row.instanceId === instanceId;
          });
          return row ? row.service : '';
        },
        openInstance: function (event, instanceId) {
          event.preventDefault();
          this.$router.push({ name: 'instances/argus-' + type.endpoint, params: { instanceId: instanceId } });
        },
      },
      render: function () {
        var h = globalThis.Vue.h;
        var vm = this;

        function button(text, title, onClick, primary) {
          return h(
            'button',
            {
              class: 'argus-btn' + (primary ? ' argus-btn-primary' : ''),
              title: title,
              disabled: vm.busy,
              onClick: onClick,
            },
            text,
          );
        }

        function instanceCell(row) {
          var route = { name: 'instances/argus-' + type.endpoint, params: { instanceId: row.instanceId } };
          return h(
            'td',
            h(
              'a',
              {
                href: vm.$router.resolve(route).href,
                title: 'Show the ' + type.endpoint + ' of this instance',
                onClick: function (event) {
                  vm.openInstance(event, row.instanceId);
                },
              },
              row.instanceName,
            ),
          );
        }

        var headers = (global ? ['Service', 'Instance'] : []).concat(type.headers);

        var table;
        if (vm.items === null) {
          table = h('div', { class: 'argus-empty' }, 'Loading...');
        } else if (vm.items.length === 0) {
          table = h('div', { class: 'argus-empty' }, type.empty);
        } else {
          // Two header rows: plain columns span both rows, a group spans its columns in the first row
          // and lists them in the second.
          var topRow = [];
          var subRow = [];
          headers.forEach(function (header) {
            if (typeof header === 'string') {
              topRow.push(h('th', { rowspan: 2 }, header));
            } else {
              topRow.push(h('th', { colspan: header.columns.length, class: 'argus-group' }, header.label));
              header.columns.forEach(function (column) {
                subRow.push(h('th', header.numeric ? { class: 'argus-num' } : {}, column));
              });
            }
          });
          table = h('table', { class: 'argus-table' }, [
            h('thead', [h('tr', topRow), h('tr', subRow)]),
            h(
              'tbody',
              vm.items.map(function (row) {
                var cells = global ? [h('td', row.service), instanceCell(row)] : [];
                cells = cells.concat(type.cells(h, row.item));
                cells.push(
                  h(
                    'td',
                    button('Ack', 'Acknowledge this ' + type.singular, function () {
                      vm.acknowledge([row.instanceId], row.item.id);
                    }),
                  ),
                );
                return h('tr', { key: row.key }, cells);
              }),
            ),
          ]);
        }

        var count = vm.items ? vm.items.length : 0;
        var actions = [];
        if (count > 0) {
          actions.push(
            button('Acknowledge all', 'Acknowledge all ' + type.endpoint, function () {
              var instanceIds = [];
              vm.items.forEach(function (row) {
                if (instanceIds.indexOf(row.instanceId) < 0) instanceIds.push(row.instanceId);
              });
              vm.acknowledge(instanceIds, null);
            }, true),
          );
        }

        var content = [];
        if (vm.errors.length > 0) {
          content.push(
            // Styled like SBA's sba-alert (see argus-alert.css).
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
        // Same "white card with a titled header" look sba-panel gives Metrics/Beans/etc, reproduced
        // by hand since sba-panel isn't resolvable by tag name from a plain extension.
        content.push(
          h('div', { class: 'shadow-sm border rounded break-inside-avoid mb-4' }, [
            h(
              'header',
              { class: 'rounded-t flex justify-between px-4 pt-5 pb-5 border-b sm:px-6 items-center bg-white' },
              [
                h('h3', { class: 'text-lg leading-6 font-medium text-gray-900 flex-1' }, [
                  type.title,
                  h('sup', { class: 'argus-count' }, String(count)),
                ]),
              ].concat(actions),
            ),
            h('div', { class: 'rounded-b bg-white argus-table-wrapper' }, [table]),
          ]),
        );

        return h('section', { class: 'relative' }, [h('div', { class: 'flex-1 px-2 md:px-6 py-6' }, content)]);
      },
    };
  }

  globalThis.SBA.use({
    install: function (context) {
      context.viewRegistry.addView({
        name: 'instances/argus-issues',
        parent: 'instances',
        path: 'argus-issues',
        label: 'Issues',
        handle: createCountHandle(TYPES.issues, true),
        group: HEALTH_GROUP,
        order: 953,
        component: createView(TYPES.issues),
        isEnabled: function (context) {
          return hasEndpoint(context.instance, 'issues');
        },
      });
      // Top-level views, across all instances, right after Applications (order 0) and before Journal (100).
      // Their paths are listed in routes.txt so the server serves the UI on a direct load of them.
      // Names must not contain "instance": the navbar skips such views.
      context.viewRegistry.addView({
        name: 'argus-all-issues',
        path: '/issues',
        label: 'Issues',
        handle: createCountHandle(TYPES.issues, false),
        order: 10,
        component: createView(TYPES.issues, true),
      });
      context.viewRegistry.addView({
        name: 'argus-all-alerts',
        path: '/alerts',
        label: 'Alerts',
        handle: createCountHandle(TYPES.alerts, false),
        order: 11,
        component: createView(TYPES.alerts, true),
      });
      context.viewRegistry.addView({
        name: 'instances/argus-alerts',
        parent: 'instances',
        path: 'argus-alerts',
        label: 'Alerts',
        handle: createCountHandle(TYPES.alerts, true),
        group: HEALTH_GROUP,
        order: 952,
        component: createView(TYPES.alerts),
        isEnabled: function (context) {
          return hasEndpoint(context.instance, 'alerts');
        },
      });
    },
  });
})();
