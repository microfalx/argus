/*
 * Spring Boot Admin UI extension: the one place where the Argus extensions get the live data of the monitored
 * instances, published as globalThis.ArgusInstanceData for every other extension (Applications list and
 * Wallboard badges, Health Report tab, Issues/Alerts counts, Servers view).
 *
 * Why not instance.statusInfo: SBA only replaces an instance's statusInfo when its overall status (UP, DOWN,
 * ...) changes - Instance.withStatusInfo() ignores detail-only changes - so statusInfo.details keeps whatever
 * the health looked like at the last status flip. An instance that registered before its Argus health existed
 * (the "health" indicator UNKNOWN at startup while the rest was UP) would never show a score, a report or
 * counts, and those that do would show stale ones. The status is no reason for the data to be there or not:
 * as long as the actuator endpoints answer, their data is shown.
 *
 * So every REFRESH_MS, for every registered instance that is not OFFLINE (SBA could not reach it at all), this
 * calls through SBA's own instance proxy (instance.axios, base URL "instances/{id}"), each only when the
 * instance exposes the endpoint:
 *
 *   GET actuator/health             health    - the components: "health" (score, trend, reports, reportPath, ...),
 *                                               and "logger" (log counts)
 *   GET actuator/info               info      - the "uptime" (startedAt, duration); SBA's own copy of the info
 *                                               has no duration (see ArgusInfoUpdater)
 *   GET actuator/issues             issues    - the active issues, most severe first
 *   GET actuator/alerts             alerts    - the pending alerts, most severe first
 *   GET actuator/resource/service   service   - the instance's own JVM (memory pools)
 *   GET actuator/resource/server    server    - the server (host) the instance runs on, with its metrics and
 *                                               health; 404 (no data, not an error) when it reports none
 *   GET actuator/workloads          workloads - the web requests, jobs, messages, etc processed by the instance
 *
 * DOWN/OUT_OF_SERVICE health answers with 503 and is used all the same. A failed request keeps the last data
 * until it is older than STALE_MS, so one slow answer does not make the badges flicker; then it is dropped.
 * OFFLINE or unregistered instances lose their data right away.
 *
 * Consumers:
 *   - Vue code (views, isEnabled, navbar handles) just reads through the accessors: the state is reactive.
 *   - DOM overlays listen to the "argus:instance-data" window event, dispatched after each update.
 * Both work whatever order SBA loads the extensions in: the global is defined when this script loads, the
 * polling starts in install, and nothing here is read before SBA renders.
 */
(function () {
  'use strict';

  var REFRESH_MS = 30000;
  var STALE_MS = 3 * REFRESH_MS;
  var EVENT = 'argus:instance-data';
  var ACCEPT = { Accept: 'application/vnd.spring-boot.actuator.v3+json,application/json' };

  function extractArray(body) {
    return Array.isArray(body) ? body : null;
  }

  var KINDS = {
    health: {
      endpoint: 'health',
      path: 'actuator/health',
      validateStatus: function (status) {
        return status === 200 || status === 503;
      },
      extract: function (body) {
        return (body && body.components) || null;
      },
    },
    info: {
      endpoint: 'info',
      path: 'actuator/info',
      extract: function (body) {
        return body && typeof body === 'object' ? body : null;
      },
    },
    issues: {
      endpoint: 'issues',
      path: 'actuator/issues',
      extract: extractArray,
    },
    alerts: {
      endpoint: 'alerts',
      path: 'actuator/alerts',
      extract: extractArray,
    },
    service: {
      endpoint: 'resource',
      path: 'actuator/resource/service',
      extract: function (body) {
        return (body && body.data) || null;
      },
    },
    server: {
      endpoint: 'resource',
      path: 'actuator/resource/server',
      // The endpoint answers 404 when the instance has no such resource (null from the read operation).
      validateStatus: function (status) {
        return status === 200 || status === 404;
      },
      extract: function (body) {
        return body && typeof body === 'object' && body.type ? body : null;
      },
    },
    workloads: {
      endpoint: 'workloads',
      path: 'actuator/workloads',
      extract: extractArray,
    },
  };
  var KIND_NAMES = Object.keys(KINDS);

  // { <instanceId>: { <kind>: Entry } } with a kind per key of KINDS, Entry = { at, data, error } where "at"
  // is when data was last received and error the message of the last request when it failed. Shallow-reactive:
  // entries are replaced (frozen, so Vue does not deep-proxy large health trees), never changed in place.
  var state = null;
  var applications = [];
  var inFlight = {};
  var timer = null;

  // byInstance gets its own shallowReactive (a shallow one only tracks its own keys, not those of nested objects).
  function getState() {
    if (!state) {
      var Vue = globalThis.Vue;
      state = { byInstance: Vue.shallowReactive({}), counter: Vue.shallowReactive({ version: 0 }) };
    }
    return state;
  }

  function instanceId(instanceOrId) {
    return typeof instanceOrId === 'string' ? instanceOrId : instanceOrId && instanceOrId.id;
  }

  function hasEndpoint(instance, id) {
    if (!instance) return false;
    if (typeof instance.hasEndpoint === 'function') return instance.hasEndpoint(id);
    return (instance.endpoints || []).some(function (endpoint) {
      return endpoint && endpoint.id === id;
    });
  }

  function isOffline(instance) {
    return !!(instance && instance.statusInfo && instance.statusInfo.status === 'OFFLINE');
  }

  function errorMessage(error) {
    var response = error && error.response;
    if (response && response.data && response.data.message) return response.data.message;
    if (response && response.status) return 'Request failed with status ' + response.status;
    return (error && error.message) || String(error);
  }

  function entryOf(instanceOrId, kind) {
    var id = instanceId(instanceOrId);
    if (!id) return null;
    var entries = getState().byInstance[id];
    return (entries && entries[kind]) || null;
  }

  // The data of one kind, null when never received, dropped or older than STALE_MS.
  function dataOf(instanceOrId, kind) {
    var entry = entryOf(instanceOrId, kind);
    if (!entry || entry.data === null || Date.now() - entry.at > STALE_MS) return null;
    return entry.data;
  }

  function setEntry(id, kind, entry) {
    var byInstance = getState().byInstance;
    var entries = Object.assign({}, byInstance[id]);
    entries[kind] = Object.freeze(entry);
    byInstance[id] = Object.freeze(entries);
  }

  function fetchKind(instance, kind) {
    var definition = KINDS[kind];
    var key = instance.id + '/' + kind;
    if (inFlight[key]) return inFlight[key];
    var request = instance.axios
      ? instance.axios.get(definition.path, { headers: ACCEPT, validateStatus: definition.validateStatus })
      : Promise.reject(new Error('No client for instance ' + instance.id));
    inFlight[key] = request
      .then(function (response) {
        setEntry(instance.id, kind, { at: Date.now(), data: definition.extract(response.data), error: null });
      })
      .catch(function (error) {
        var previous = entryOf(instance.id, kind);
        setEntry(instance.id, kind, {
          at: previous ? previous.at : 0,
          data: previous ? previous.data : null,
          error: errorMessage(error),
        });
      })
      .finally(function () {
        delete inFlight[key];
      });
    return inFlight[key];
  }

  function allInstances() {
    var result = [];
    applications.forEach(function (application) {
      (application.instances || []).forEach(function (instance) {
        result.push(instance);
      });
    });
    return result;
  }

  var notifyScheduled = false;

  function notify() {
    if (notifyScheduled) return;
    notifyScheduled = true;
    Promise.resolve().then(function () {
      notifyScheduled = false;
      getState().counter.version++;
      window.dispatchEvent(new CustomEvent(EVENT));
    });
  }

  // Drops the data of unregistered and OFFLINE instances.
  function prune(instances) {
    var keep = {};
    instances.forEach(function (instance) {
      if (!isOffline(instance)) keep[instance.id] = true;
    });
    var byInstance = getState().byInstance;
    var changed = false;
    Object.keys(byInstance).forEach(function (id) {
      if (!keep[id]) {
        delete byInstance[id];
        changed = true;
      }
    });
    return changed;
  }

  // Refreshes the given instance (all of them when omitted); resolves once every request has settled.
  function refresh(instance) {
    var instances = instance ? [instance] : allInstances();
    if (!instance && prune(instances)) notify();
    var requests = [];
    instances.forEach(function (target) {
      if (isOffline(target)) return;
      KIND_NAMES.forEach(function (kind) {
        if (hasEndpoint(target, KINDS[kind].endpoint)) requests.push(fetchKind(target, kind));
      });
    });
    if (requests.length === 0) return Promise.resolve();
    return Promise.all(requests).then(notify);
  }

  function findInstance(id) {
    var instances = allInstances();
    for (var i = 0; i < instances.length; i++) {
      if (instances[i].id === id) return instances[i];
    }
    return null;
  }

  // ---- accessors on the health components ----

  function healthDetails(instanceOrId, component) {
    var components = dataOf(instanceOrId, 'health');
    var indicator = components && components[component];
    return (indicator && indicator.details) || null;
  }

  function nonBlank(value) {
    return typeof value === 'string' && value.trim().length > 0 ? value : null;
  }

  function argusHealth(instanceOrId) {
    return healthDetails(instanceOrId, 'health');
  }

  function score(instanceOrId) {
    var details = argusHealth(instanceOrId);
    var value = details && details.score;
    return typeof value === 'number' && isFinite(value) ? value : null;
  }

  function reportField(instanceOrId, field) {
    var details = argusHealth(instanceOrId);
    return details ? nonBlank(details[field]) : null;
  }

  // An error with a message the views can show next to an instance, null when the last request succeeded.
  function errorOf(instanceOrId, kind) {
    var entry = entryOf(instanceOrId, kind);
    return entry ? entry.error : null;
  }

  // Whether data of this kind was received, or failed, at least once for the instance (versus not polled yet).
  function isKnown(instanceOrId, kind) {
    return !!entryOf(instanceOrId, kind);
  }

  globalThis.ArgusInstanceData = {
    REFRESH_MS: REFRESH_MS,
    EVENT: EVENT,
    hasEndpoint: hasEndpoint,
    isOffline: isOffline,
    errorMessage: errorMessage,
    refresh: function (instanceOrId) {
      var instance = instanceOrId && typeof instanceOrId === 'object' ? instanceOrId : instanceOrId ? findInstance(instanceOrId) : null;
      if (instanceOrId && !instance) return Promise.resolve();
      return refresh(instance);
    },
    // Raw data: the health components, the instance's JVM (resource/service data) and its server (the whole
    // resource/server entry: id, name, type, data with the host metrics, health) and its workloads (an array).
    health: function (instanceOrId) {
      return dataOf(instanceOrId, 'health');
    },
    healthDetails: healthDetails,
    // How long the instance has been running, { startedAt, duration }; null while unknown or not published.
    uptime: function (instanceOrId) {
      var info = dataOf(instanceOrId, 'info');
      var uptime = info && info.uptime;
      return uptime && nonBlank(uptime.duration) ? uptime : null;
    },
    service: function (instanceOrId) {
      return dataOf(instanceOrId, 'service');
    },
    server: function (instanceOrId) {
      return dataOf(instanceOrId, 'server');
    },
    workloads: function (instanceOrId) {
      return dataOf(instanceOrId, 'workloads');
    },
    error: errorOf,
    isKnown: isKnown,
    // Argus "health" indicator.
    score: score,
    // Where the score is heading, a Trend name (see argus-trend.js); null when not published (older applications).
    trend: function (instanceOrId) {
      return reportField(instanceOrId, 'trend');
    },
    reportText: function (instanceOrId) {
      return reportField(instanceOrId, 'reportSummaryText');
    },
    reportHtml: function (instanceOrId) {
      return reportField(instanceOrId, 'reportHtml');
    },
    summaryHtml: function (instanceOrId) {
      return reportField(instanceOrId, 'reportSummaryHtml');
    },
    reportPath: function (instanceOrId) {
      return reportField(instanceOrId, 'reportPath');
    },
    reportToken: function (instanceOrId) {
      return reportField(instanceOrId, 'reportToken');
    },
    // Pending entries ("issues" or "alerts"), most severe first; null while unknown (not polled yet, endpoint
    // not exposed, stale).
    pending: function (instanceOrId, key) {
      return dataOf(instanceOrId, key);
    },
    // Bumped after each update; reading it makes a Vue computed/render follow every update.
    version: function () {
      return getState().counter.version;
    },
  };

  globalThis.SBA.use({
    install: function (context) {
      var store;
      try {
        store = context.applicationStore();
      } catch (e) {
        console.warn('[argus] instance data: application store not ready yet', e);
        return;
      }
      getState();
      applications = (store.applications && store.applications.value) || [];
      var knownIds = '';

      function onApplications(list) {
        applications = list || [];
        // Fetch new instances (or ones back from OFFLINE) right away instead of on the next tick; also those
        // whose endpoints were just detected, which SBA does only after the registration.
        var ids = allInstances()
          .filter(function (instance) {
            return !isOffline(instance);
          })
          .map(function (instance) {
            var kinds = KIND_NAMES.filter(function (kind) {
              return hasEndpoint(instance, KINDS[kind].endpoint);
            });
            return instance.id + ':' + kinds.join('+');
          })
          .sort()
          .join(',');
        if (ids !== knownIds) {
          knownIds = ids;
          refresh();
        }
      }

      if (store.applicationStore) {
        store.applicationStore.addEventListener('changed', onApplications);
        store.applicationStore.addEventListener('removed', function () {
          onApplications((store.applications && store.applications.value) || applications);
        });
      }
      if (!timer) {
        timer = setInterval(function () {
          refresh();
        }, REFRESH_MS);
      }
      onApplications(applications);
    },
  });
})();
