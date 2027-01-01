/*
 * Spring Boot Admin UI extension: how a trend is shown, published as globalThis.ArgusTrend for every other extension
 * (the health scores of argus-wallboard-score.js and argus-servers.js, the log counts and the
 * memory usage of argus-wallboard-score.js, the metrics of argus-servers.js).
 *
 * Mirrors net.microfalx.metrics.statistics.Trend, which the actuator endpoints publish by name (e.g. "IMPROVING"):
 * toText returns the same glyphs as Trend.toText(), toDescription the same texts as the tooltips of Trend.toHtml().
 * Keep them in sync. A missing name (an application with an older Argus) or one not known here is handled as UNKNOWN.
 *
 * Read the global when rendering, not when a script loads: SBA does not guarantee the order of the extensions.
 */
(function () {
  'use strict';

  var UNKNOWN = 'UNKNOWN';

  var TRENDS = {
    SHARPLY_WORSENING: { text: '\u21CA', description: 'The trend is sharply worsening' }, // ⇊
    WORSENING: { text: '\u2193', description: 'The trend is worsening' }, // ↓
    SLIGHTLY_WORSENING: { text: '\u2198', description: 'The trend is slightly worsening' }, // ↘
    STABLE: { text: '\u2192', description: 'The trend is stable' }, // →
    FLUCTUATING: { text: '\u2195', description: 'The trend is fluctuating' }, // ↕
    SLIGHTLY_IMPROVING: { text: '\u2197', description: 'The trend is slightly improving' }, // ↗
    IMPROVING: { text: '\u2191', description: 'The trend is improving' }, // ↑
    SHARPLY_IMPROVING: { text: '\u21C8', description: 'The trend is sharply improving' }, // ⇈
    UNKNOWN: { text: '?', description: 'The trend is unknown' },
  };

  function resolve(trend) {
    return Object.prototype.hasOwnProperty.call(TRENDS, trend) ? TRENDS[trend] : TRENDS[UNKNOWN];
  }

  globalThis.ArgusTrend = {
    // Whether there is a trend to show; like the health report, the scores have no glyph while it is not known.
    isKnown: function (trend) {
      return resolve(trend) !== TRENDS[UNKNOWN];
    },
    // Mirror Trend.isWorsening() and Trend.isImproving(); neither for a stable, fluctuating or unknown trend.
    isWorsening: function (trend) {
      return /WORSENING$/.test(trend) && this.isKnown(trend);
    },
    isImproving: function (trend) {
      return /IMPROVING$/.test(trend) && this.isKnown(trend);
    },
    // The CSS classes (argus-wallboard-score.css) of the glyph shown after a metric, colored by where the trend is going.
    toClass: function (trend) {
      return 'argus-trend argus-trend--' + (this.isWorsening(trend) ? 'worsening' : this.isImproving(trend) ? 'improving' : 'neutral');
    },
    toText: function (trend) {
      return resolve(trend).text;
    },
    toDescription: function (trend) {
      return resolve(trend).description;
    },
  };
})();
