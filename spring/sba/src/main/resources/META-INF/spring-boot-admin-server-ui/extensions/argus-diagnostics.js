/*
 * Spring Boot Admin UI extension: on-demand diagnostics, collected through the "diagnostics" actuator endpoint
 * exposed by argus-spring-actuator (DiagnosticsEndpoint), called through SBA's own instance proxy
 * (instance.axios, base URL "instances/{id}"), like the built-in tabs call actuator endpoints:
 *
 *   GET  actuator/diagnostics          the types which can be collected
 *   POST actuator/diagnostics/{type}   collects one (synchronously) and returns it, with its content
 *
 * Adds two tabs to the instance details page ("Health" sidebar section, after Issues/Alerts, before Report; the group
 * and its icon are set up in argus-health-report.js):
 *
 *   "Thread Dump"      (route instances/argus-thread-dump) - collected when the tab opens
 *   "Memory Histogram" (route instances/argus-histogram)   - collected on demand only, since a histogram of
 *                                                            live objects triggers a full GC
 *   "VM Report"        (route instances/argus-vm-report)   - VM info and native memory, collected when the tab opens
 *
 * It also publishes globalThis.ArgusDiagnostics, used by argus-wallboard-score.js for the Thread Dump /
 * Memory Histogram / VM Report actions of each instance in the Applications list, which show the same content in a dialog.
 * The last result of each instance and type is kept (in memory, for the page's lifetime) so it is still there
 * when the tab or the dialog is opened again.
 */
(function () {
  'use strict';

  var HEALTH_GROUP = 'Health'; // keep in sync with argus-health-report.js
  var ENDPOINT = 'diagnostics';
  var JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

  // Icons: Font Awesome Free 6.7.2 solid icons (https://fontawesome.com, icons licensed CC BY 4.0,
  // https://fontawesome.com/license/free), as icon definitions - the format of the @fortawesome icon packs
  // SBA's own (SVG) icons come from: { prefix, iconName, icon: [width, height, ligatures, unicode, path] }.
  var TYPES = [
    {
      key: 'thread-dump',
      view: 'argus-thread-dump',
      label: 'Thread Dump',
      collectOnOpen: true,
      hint: 'Collects the stack traces of all (platform) threads, with their locks.',
      icon: {
        prefix: 'fas',
        iconName: 'bars-staggered',
        icon: [512, 512, [], 'f550',
          'M0 96C0 78.3 14.3 64 32 64l384 0c17.7 0 32 14.3 32 32s-14.3 32-32 32L32 128C14.3 128 0 113.7 0 96zM64 256c0-17.7 14.3-32 32-32l384 0c17.7 0 32 14.3 32 32s-14.3 32-32 32L96 288c-17.7 0-32-14.3-32-32zM448 416c0 17.7-14.3 32-32 32L32 448c-17.7 0-32-14.3-32-32s14.3-32 32-32l384 0c17.7 0 32 14.3 32 32z'],
      },
    },
    {
      key: 'histogram',
      view: 'argus-histogram',
      label: 'Memory Histogram',
      collectOnOpen: false,
      hint: 'Collects the number of instances and bytes of each class, for live objects only. ' +
        'This triggers a full GC, which pauses the application.',
      icon: {
        prefix: 'fas',
        iconName: 'chart-column',
        icon: [512, 512, [], 'e0e3',
          'M32 32c17.7 0 32 14.3 32 32l0 336c0 8.8 7.2 16 16 16l400 0c17.7 0 32 14.3 32 32s-14.3 32-32 32L80 480c-44.2 0-80-35.8-80-80L0 64C0 46.3 14.3 32 32 32zM160 224c17.7 0 32 14.3 32 32l0 64c0 17.7-14.3 32-32 32s-32-14.3-32-32l0-64c0-17.7 14.3-32 32-32zm128-64l0 160c0 17.7-14.3 32-32 32s-32-14.3-32-32l0-160c0-17.7 14.3-32 32-32s32 14.3 32 32zm64 32c17.7 0 32 14.3 32 32l0 96c0 17.7-14.3 32-32 32s-32-14.3-32-32l0-96c0-17.7 14.3-32 32-32zM480 96l0 224c0 17.7-14.3 32-32 32s-32-14.3-32-32l0-224c0-17.7 14.3-32 32-32s32 14.3 32 32z'],
      },
    },
    {
      key: 'vm-report',
      view: 'argus-vm-report',
      label: 'VM Report',
      collectOnOpen: true,
      hint: 'Collects the JVM internals (VM.info: version, flags, GC, heap, metaspace, code cache, OS) and the ' +
        'native memory used by the JVM (requires -XX:NativeMemoryTracking).',
      icon: {
        prefix: 'fas',
        iconName: 'microchip',
        icon: [512, 512, [], 'f2db',
          'M176 24c0-13.3-10.7-24-24-24s-24 10.7-24 24l0 40c-35.3 0-64 28.7-64 64l-40 0c-13.3 0-24 10.7-24 24s10.7 24 24 24l40 0 0 56-40 0c-13.3 0-24 10.7-24 24s10.7 24 24 24l40 0 0 56-40 0c-13.3 0-24 10.7-24 24s10.7 24 24 24l40 0c0 35.3 28.7 64 64 64l0 40c0 13.3 10.7 24 24 24s24-10.7 24-24l0-40 56 0 0 40c0 13.3 10.7 24 24 24s24-10.7 24-24l0-40 56 0 0 40c0 13.3 10.7 24 24 24s24-10.7 24-24l0-40c35.3 0 64-28.7 64-64l40 0c13.3 0 24-10.7 24-24s-10.7-24-24-24l-40 0 0-56 40 0c13.3 0 24-10.7 24-24s-10.7-24-24-24l-40 0 0-56 40 0c13.3 0 24-10.7 24-24s-10.7-24-24-24l-40 0c0-35.3-28.7-64-64-64l0-40c0-13.3-10.7-24-24-24s-24 10.7-24 24l0 40-56 0 0-40c0-13.3-10.7-24-24-24s-24 10.7-24 24l0 40-56 0 0-40zM160 128l192 0c17.7 0 32 14.3 32 32l0 192c0 17.7-14.3 32-32 32l-192 0c-17.7 0-32-14.3-32-32l0-192c0-17.7 14.3-32 32-32zm192 32l-192 0 0 192 192 0 0-192z'],
      },
    },
  ];

  // Last result per instance and type: { data, collectedAt }.
  var results = {};

  function typeOf(key) {
    for (var i = 0; i < TYPES.length; i++) {
      if (TYPES[i].key === key) return TYPES[i];
    }
    throw new Error('Unknown diagnostics type: ' + key);
  }

  function hasEndpoint(instance) {
    if (!instance) return false;
    if (typeof instance.hasEndpoint === 'function') return instance.hasEndpoint(ENDPOINT);
    return (instance.endpoints || []).some(function (endpoint) {
      return endpoint && endpoint.id === ENDPOINT;
    });
  }

  function errorMessage(error) {
    var response = error && error.response;
    if (response && response.data && response.data.message) return response.data.message;
    if (response && response.status) return 'Request failed with status ' + response.status;
    return (error && error.message) || String(error);
  }

  // An error box styled like SBA's sba-alert (see argus-alert.css), as plain DOM.
  function alertElement(title, message) {
    var alert = document.createElement('div');
    alert.className = 'argus-alert argus-alert--error';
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

  function failureTitle(key) {
    return 'Failed to collect the ' + typeOf(key).label.toLowerCase();
  }

  function cookie(name) {
    var match = document.cookie.match(new RegExp('(?:^|; )' + name + '=([^;]*)'));
    return match ? decodeURIComponent(match[1]) : null;
  }

  // POST through the instance proxy: the instance's own axios client when there is one (it carries SBA's
  // CSRF handling), plain fetch otherwise.
  function post(instance, path) {
    if (instance.axios) {
      return instance.axios.post(path, {}, JSON_HEADERS).then(function (response) {
        return response.data;
      });
    }
    var headers = { 'Content-Type': 'application/json', Accept: 'application/json' };
    var xsrf = cookie('XSRF-TOKEN');
    if (xsrf) headers['X-XSRF-TOKEN'] = xsrf;
    var url = new URL('instances/' + encodeURIComponent(instance.id) + '/' + path, document.baseURI);
    return fetch(url, { method: 'POST', headers: headers, body: '{}', credentials: 'same-origin' }).then(function (response) {
      if (!response.ok) throw new Error('Request failed with status ' + response.status);
      return response.json();
    });
  }

  /**
   * Collects a diagnostics of the given type on the instance; resolves to { data, collectedAt }, rejects with an
   * error message. A collection which ran but failed resolves too, with data.failure set.
   */
  function collect(instance, key) {
    return post(instance, 'actuator/' + ENDPOINT + '/' + encodeURIComponent(key)).then(
      function (data) {
        var result = { data: data || {}, collectedAt: new Date() };
        results[instance.id + '/' + key] = result;
        return result;
      },
      function (error) {
        throw errorMessage(error);
      },
    );
  }

  function lastResult(instance, key) {
    return (instance && results[instance.id + '/' + key]) || null;
  }

  function formatSize(bytes) {
    if (typeof bytes !== 'number' || bytes < 0) return null;
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    return (bytes / 1024 / 1024).toFixed(1) + ' MB';
  }

  function formatDuration(millis) {
    if (typeof millis !== 'number' || millis < 0) return null;
    return millis < 1000 ? millis + ' ms' : (millis / 1000).toFixed(1) + ' s';
  }

  function fileName(prefix, key, date) {
    var pad = function (value) {
      return String(value).padStart(2, '0');
    };
    var stamp =
      date.getFullYear() + pad(date.getMonth() + 1) + pad(date.getDate()) + '_' +
      pad(date.getHours()) + pad(date.getMinutes()) + pad(date.getSeconds());
    var safePrefix = (prefix || 'instance').replace(/[^\w.-]+/g, '_');
    return safePrefix + '_' + key.replace(/-/g, '_') + '_' + stamp + '.txt';
  }

  function download(text, name) {
    var url = URL.createObjectURL(new Blob([text], { type: 'text/plain;charset=utf-8' }));
    var link = document.createElement('a');
    link.href = url;
    link.download = name;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(function () {
      URL.revokeObjectURL(url);
    }, 0);
  }

  function smallButton(text, title, onClick) {
    var button = document.createElement('button');
    button.type = 'button';
    button.className = 'argus-btn';
    button.textContent = text;
    button.title = title;
    button.addEventListener('click', function (event) {
      event.preventDefault();
      event.stopPropagation();
      onClick(button);
    });
    return button;
  }

  /**
   * Renders a result (see collect) as plain DOM: a line with when it was collected, how long it took and its
   * size, Copy/Download commands, then the content; or the failure. Plain DOM so it can be shown both in the
   * instance tab and in the dialog of the Applications list.
   */
  function renderResult(result, key, namePrefix) {
    var data = result.data;
    var container = document.createElement('div');
    container.className = 'argus-diag';

    if (data.failure) {
      container.appendChild(alertElement(failureTitle(key), data.failure));
      return container;
    }

    var content = typeof data.content === 'string' ? data.content : '';
    var meta = document.createElement('div');
    meta.className = 'argus-diag__meta';
    var info = document.createElement('span');
    info.className = 'argus-diag__info';
    info.textContent = ['Collected at ' + result.collectedAt.toLocaleTimeString(),
      formatDuration(data.durationMillis) && 'in ' + formatDuration(data.durationMillis),
      formatSize(data.size)]
      .filter(Boolean)
      .join(' · ');
    info.title = data.description || '';
    meta.appendChild(info);
    if (content) {
      meta.appendChild(
        smallButton('Copy', 'Copy to the clipboard', function (button) {
          navigator.clipboard.writeText(content).then(function () {
            button.textContent = 'Copied';
            setTimeout(function () {
              button.textContent = 'Copy';
            }, 1500);
          });
        }),
      );
      meta.appendChild(
        smallButton('Download', 'Download as a text file', function () {
          download(content, fileName(namePrefix, key, result.collectedAt));
        }),
      );
    }
    container.appendChild(meta);

    var pre = document.createElement('pre');
    pre.className = 'argus-diag__content';
    pre.textContent = content || 'No content';
    container.appendChild(pre);
    return container;
  }

  function applicationName(instance) {
    return (instance && instance.registration && instance.registration.name) || (instance && instance.id);
  }

  function createView(type) {
    return {
      props: {
        instance: { type: Object, required: true },
      },
      inheritAttrs: false,
      data: function () {
        return { result: lastResult(this.instance, type.key), error: null, busy: false };
      },
      mounted: function () {
        this.renderOutput();
        if (type.collectOnOpen && !this.result) this.collect();
      },
      updated: function () {
        this.renderOutput();
      },
      methods: {
        collect: function () {
          var vm = this;
          if (vm.busy) return;
          vm.busy = true;
          vm.error = null;
          collect(vm.instance, type.key)
            .then(function (result) {
              vm.result = result;
            })
            .catch(function (message) {
              vm.error = message;
            })
            .finally(function () {
              vm.busy = false;
            });
        },
        // The output is plain DOM (shared with the dialog), so it is (re)built outside Vue's patching: the
        // container has no virtual children, which leaves its content alone on re-render.
        renderOutput: function () {
          var output = this.$refs.output;
          if (!output || output.argusResult === this.result) return;
          output.argusResult = this.result;
          output.replaceChildren();
          if (this.result) output.appendChild(renderResult(this.result, type.key, applicationName(this.instance)));
        },
      },
      render: function () {
        var h = globalThis.Vue.h;
        var vm = this;

        var status = null;
        if (vm.error) {
          status = h('div', { class: 'argus-alert argus-alert--error', role: 'alert' }, [
            h('div', { class: 'argus-alert__text' }, [
              h('p', { class: 'argus-alert__title' }, failureTitle(type.key)),
              h('p', { class: 'argus-alert__message' }, vm.error),
            ]),
          ]);
        } else if (vm.busy) {
          status = h('div', { class: 'argus-empty' }, 'Collecting…');
        } else if (!vm.result) {
          status = h('div', { class: 'argus-empty' }, type.hint);
        }

        // Same "white card with a titled header" look sba-panel gives Metrics/Beans/etc, reproduced by hand
        // since sba-panel isn't resolvable by tag name from a plain extension.
        var card = h('div', { class: 'shadow-sm border rounded border-gray-200 break-inside-avoid mb-4' }, [
          h('header', { class: 'rounded-t flex justify-between px-4 py-2.5 border-b border-gray-200 items-center bg-white' }, [
            h('h3', { class: 'text-lg leading-6 font-medium text-gray-900 flex-1', title: type.hint }, type.label),
            h(
              'button',
              {
                class: 'argus-btn argus-btn-primary',
                disabled: vm.busy,
                title: type.hint,
                onClick: function () {
                  vm.collect();
                },
              },
              vm.busy ? 'Collecting…' : vm.result ? 'Collect again' : 'Collect',
            ),
          ]),
          h('div', { class: 'rounded-b bg-white argus-diag__body' }, [status, h('div', { ref: 'output' })]),
        ]);

        return h('section', { class: 'relative' }, [h('div', { class: 'flex-1 px-2 md:px-6 py-6' }, [card])]);
      },
    };
  }

  globalThis.ArgusDiagnostics = {
    types: TYPES,
    isAvailable: hasEndpoint,
    collect: collect,
    lastResult: lastResult,
    renderResult: renderResult,
    alertElement: alertElement,
    failureTitle: failureTitle,
  };

  globalThis.SBA.use({
    install: function (context) {
      TYPES.forEach(function (type, index) {
        context.viewRegistry.addView({
          name: 'instances/' + type.view,
          parent: 'instances',
          path: type.view,
          label: type.label,
          group: HEALTH_GROUP,
          order: 954 + index,
          component: createView(type),
          isEnabled: function (context) {
            return hasEndpoint(context.instance);
          },
        });
      });
    },
  });
})();
