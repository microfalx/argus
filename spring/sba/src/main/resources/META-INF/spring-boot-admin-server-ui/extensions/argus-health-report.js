/*
 * Spring Boot Admin UI extension: adds a "Report" tab to the instance details page (in the
 * "Health" sidebar section, followed by Issues and Alerts from argus-issues.js) that embeds the application-specific dashboard from
 * HealthHealthIndicator's "reportPath" detail in an iframe, resolved against the instance's
 * own registration.serviceUrl (the base URL SBA's client told SBA to use for this app) rather
 * than the absolute "reportUrl" the monitored app computed for itself from the inbound health
 * check request - that can reflect an internal/proxy-side address instead of what a browser
 * should actually use.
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

  function reportPath(instance) {
    var details = instance && instance.statusInfo && instance.statusInfo.details;
    var health = details && details.health;
    var path = health && health.details && health.details.reportPath;
    return typeof path === 'string' && path.length > 0 ? path : null;
  }

  function reportToken(instance) {
    var details = instance && instance.statusInfo && instance.statusInfo.details;
    var health = details && details.health;
    var token = health && health.details && health.details.reportToken;
    return typeof token === 'string' && token.length > 0 ? token : null;
  }

  function healthReport(instance) {
    var details = instance && instance.statusInfo && instance.statusInfo.details;
    var health = details && details.health;
    var report = health && health.details && health.details.reportSummaryText;
    return typeof report === 'string' && report.trim().length > 0 ? report : null;
  }

  function buildReportUrl(instance) {
    var path = reportPath(instance);
    var base = instance && instance.registration && instance.registration.serviceUrl;
    if (!path || !base) return null;
    var url = base.replace(/\/+$/, '') + '/' + path.replace(/^\/+/, '');
    var token = reportToken(instance);
    if (token) {
      url += (url.indexOf('?') > -1 ? '&' : '?') + 'token=' + encodeURIComponent(token);
    }
    url += (url.indexOf('?') > -1 ? '&' : '?') + 'navTheme=light&navCollapsed=true';
    return url;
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

  var HealthReportView = {
    props: {
      instance: {
        type: Object,
        required: true,
      },
    },
    inheritAttrs: false,
    data: function () {
      // URL whose document finished loading in the iframe; while it differs from the current
      // URL (first render, or the URL changed and the iframe is navigating) a loading overlay
      // is shown on top of the iframe.
      return { loadedUrl: null };
    },
    render: function () {
      var h = globalThis.Vue.h;
      var self = this;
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
        content = h('div', { class: 'shadow-sm border rounded break-inside-avoid mb-4' }, [
          h(
            'header',
            { class: 'rounded-t flex justify-between px-4 pt-5 pb-5 border-b sm:px-6 items-center bg-white' },
            [
              h(
                'h3',
                { class: 'text-lg leading-6 font-medium text-gray-900 flex-1', title: healthReport(this.instance) },
                'Health Report',
              ),
            ],
          ),
          h('div', { class: 'rounded-b bg-white' }, [
            h('div', { class: 'external-view', style: 'height: 75vh; position: relative;' }, [
              h('iframe', {
                src: url,
                onLoad: function () {
                  self.loadedUrl = url;
                },
              }),
              url !== this.loadedUrl ? loadingOverlay(h) : null,
            ]),
          ]),
        ]);
      }

      return h('section', { class: 'relative' }, [h('div', { class: 'flex-1 px-2 md:px-6 py-6' }, [content])]);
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
        order: 951,
        component: HealthReportView,
        isEnabled: function (context) {
          return buildReportUrl(context.instance) !== null;
        },
      });
    },
  });
})();
