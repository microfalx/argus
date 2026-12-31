/*
 * Spring Boot Admin UI extension: adds a "Report" tab to the instance details page (in the
 * "Health" sidebar section, last, after the tabs of argus-issues.js and argus-diagnostics.js) that embeds the application-specific dashboard from
 * HealthHealthIndicator's "reportPath" detail in an iframe. The report is never loaded from the
 * instance itself: SBA pulls it and streams it back (InstanceReportProxy), so the browser needs
 * no access to the instance, and an SBA served over HTTPS can show the report of an HTTP one (which
 * the browser would otherwise block as mixed content).
 *
 * Unlike the wallboard/applications badge overlay, this uses SBA's official extension point
 * (viewRegistry.addView) to register a real nested route under "instances", exactly like the
 * built-in beans/caches/scheduledtasks tabs do - no DOM patching involved.
 *
 * "Health" is a custom sidebar group: SBA groups views by their raw "group" string, places the
 * group by the lowest view order in it, labels it with the "sidebar.<group>.title" translation
 * or - when there is none, as here - the group string itself (hence the capital H), and looks
 * its icon up in a map filled through viewRegistry.setGroupIcon. Keep HEALTH_GROUP in sync with
 * argus-issues.js.
 *
 * It also publishes globalThis.ArgusHealthReport, used by argus-wallboard-score.js for the Report action of each
 * instance in the Applications list, which shows the same iframe in a dialog.
 */
(function () {
  'use strict';

  var HEALTH_GROUP = 'Health';

  // Heart with a pulse line, sized/spaced like SBA's built-in group icons.
  var HEALTH_GROUP_ICON =
    '<svg xmlns="http://www.w3.org/2000/svg" class="h-5 w-5 mr-3" fill="none" viewBox="0 0 24 24" ' +
    'stroke="currentColor" stroke-width="2"><path stroke-linecap="round" stroke-linejoin="round" ' +
    'd="M4.318 6.318a4.5 4.5 0 000 6.364L12 20.364l7.682-7.682a4.5 4.5 0 00-6.364-6.364L12 7.636' +
    'l-1.318-1.318a4.5 4.5 0 00-6.364 0z"></path><path stroke-linecap="round" stroke-linejoin="round" ' +
    'd="M3 12h4l1.5-2.5 2.5 5 2-3.5h8"></path></svg>';

  // From the live health polled by argus-instance-data.js, not instance.statusInfo (only replaced when the
  // overall status flips). Its state is reactive, so the tab is enabled as soon as the report shows up.
  function reportPath(instance) {
    return globalThis.ArgusInstanceData.reportPath(instance);
  }

  function healthReport(instance) {
    return globalThis.ArgusInstanceData.reportText(instance);
  }

  // Relative to the <base> of the SBA page, like the calls to the instances, so it works under any context
  // path or public URL. The server finds the location and the token of the report on its own.
  function buildReportUrl(instance) {
    if (!instance || !reportPath(instance)) return null;
    return 'argus/instances/' + encodeURIComponent(instance.id) + '/report?navTheme=light&navCollapsed=true';
  }

  // Spinner (SMIL-animated, so it needs no CSS that SBA's purged Tailwind build may lack)
  // plus a message, centered over the iframe until its document fires "load".
  function loadingOverlay(h) {
    var spinner = h(
      'svg',
      { xmlns: 'http://www.w3.org/2000/svg', width: 24, height: 24, viewBox: '0 0 24 24', style: 'margin-right: 0.5rem;' },
      [
        h('circle', { cx: 12, cy: 12, r: 10, fill: 'none', stroke: '#d1d5db', 'stroke-width': 3 }),
        h('path', { d: 'M12 2a10 10 0 0 1 10 10', fill: 'none', stroke: '#4b5563', 'stroke-width': 3, 'stroke-linecap': 'round' }, [
          h('animateTransform', {
            attributeName: 'transform',
            type: 'rotate',
            from: '0 12 12',
            to: '360 12 12',
            dur: '0.8s',
            repeatCount: 'indefinite',
          }),
        ]),
      ],
    );
    return h(
      'div',
      {
        style:
          'position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; ' +
          'background: rgba(255, 255, 255, 0.85); pointer-events: none;',
      },
      [
        h('div', { class: 'text-gray-600', style: 'display: flex; align-items: center; font-size: 1rem;' }, [
          spinner,
          'Loading…',
        ]),
      ],
    );
  }

  // The iframe with the report, shared by the instance tab and the dialog of the Applications list.
  var ReportFrame = {
    props: {
      url: { type: String, required: true },
      height: { type: String, required: true },
    },
    data: function () {
      // URL whose document finished loading in the iframe; while it differs from the current
      // URL (first render, or the URL changed and the iframe is navigating) a loading overlay
      // is shown on top of the iframe.
      return { loadedUrl: null };
    },
    render: function () {
      var h = globalThis.Vue.h;
      var self = this;
      var url = this.url;
      return h('div', { class: 'external-view', style: 'height: ' + this.height + '; position: relative;' }, [
        h('iframe', {
          src: url,
          title: 'Health Report',
          // Content of another application in the origin of the SBA: scripts only, no access to the SBA
          // (also enforced by the response, see InstanceReportProxy).
          sandbox: 'allow-scripts allow-popups allow-downloads',
          onLoad: function () {
            self.loadedUrl = url;
          },
        }),
        url !== this.loadedUrl ? loadingOverlay(h) : null,
      ]);
    },
  };

  var HealthReportView = {
    props: {
      instance: {
        type: Object,
        required: true,
      },
    },
    inheritAttrs: false,
    render: function () {
      var h = globalThis.Vue.h;
      var url = buildReportUrl(this.instance);

      // Same outer <section><div class="flex-1 px-2 md:px-6 py-6"> every instance tab is
      // wrapped in (see sba-instance-section.vue) - reproduced by hand since it isn't
      // globally registered and so isn't resolvable by tag name from a plain extension.
      var content;
      if (!url) {
        // Styled like SBA's sba-alert (see argus-alert.css).
        content = h('div', { class: 'argus-alert argus-alert--warning', role: 'alert', style: 'margin-top: 0;' }, [
          h('div', { class: 'argus-alert__text' }, [
            h('p', { class: 'argus-alert__title' }, 'No health report available for this instance.'),
          ]),
        ]);
      } else {
        // Same "white card with a titled header" look sba-panel gives Metrics/Beans/etc,
        // reproduced by hand for the same reason.
        content = h('div', { class: 'shadow-sm border rounded border-gray-200 break-inside-avoid mb-4' }, [
          h(
            'header',
            { class: 'rounded-t flex justify-between px-4 py-2.5 border-b border-gray-200 items-center bg-white' },
            [
              h(
                'h3',
                { class: 'text-lg leading-6 font-medium text-gray-900 flex-1', title: healthReport(this.instance) },
                'Health Report',
              ),
            ],
          ),
          h('div', { class: 'rounded-b bg-white' }, [h(ReportFrame, { url: url, height: '75vh' })]),
        ]);
      }

      return h('section', { class: 'relative' }, [h('div', { class: 'flex-1 px-2 md:px-6 py-6' }, [content])]);
    },
  };

  // Font Awesome Free 6.7.2 "file-lines" (solid, https://fontawesome.com, icons licensed CC BY 4.0), as an
  // icon definition like the diagnostics icons of argus-diagnostics.js.
  var REPORT_ICON = {
    prefix: 'fas',
    iconName: 'file-lines',
    icon: [384, 512, [], 'f15c',
      'M64 0C28.7 0 0 28.7 0 64L0 448c0 35.3 28.7 64 64 64l256 0c35.3 0 64-28.7 64-64l0-288-128 0c-17.7 0-32-14.3-32-32L224 0 64 0zM256 0l0 128 128 0L256 0zM112 256l160 0c8.8 0 16 7.2 16 16s-7.2 16-16 16l-160 0c-8.8 0-16-7.2-16-16s7.2-16 16-16zm0 64l160 0c8.8 0 16 7.2 16 16s-7.2 16-16 16l-160 0c-8.8 0-16-7.2-16-16s7.2-16 16-16zm0 64l160 0c8.8 0 16 7.2 16 16s-7.2 16-16 16l-160 0c-8.8 0-16-7.2-16-16s7.2-16 16-16z'],
  };

  globalThis.ArgusHealthReport = {
    icon: REPORT_ICON,
    isAvailable: function (instance) {
      return buildReportUrl(instance) !== null;
    },
    // Renders the iframe with the report of the instance (which must be available) into a DOM element.
    render: function (instance, container, height) {
      var Vue = globalThis.Vue;
      Vue.render(Vue.h(ReportFrame, { url: buildReportUrl(instance), height: height }), container);
    },
  };

  globalThis.SBA.use({
    install: function (context) {
      context.viewRegistry.setGroupIcon(HEALTH_GROUP, HEALTH_GROUP_ICON);
      context.viewRegistry.addView({
        name: 'instances/health-report',
        parent: 'instances',
        path: 'health-report',
        label: 'Report',
        group: HEALTH_GROUP,
        // Last in the group (after the diagnostics in argus-diagnostics.js), so opening the section does not load it.
        order: 960,
        component: HealthReportView,
        isEnabled: function (context) {
          return buildReportUrl(context.instance) !== null;
        },
      });
    },
  });
})();
