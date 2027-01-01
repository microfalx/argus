/*
 * Spring Boot Admin UI extension: how a trend is shown, published as globalThis.ArgusTrend for every other extension
 * (the health scores of argus-wallboard-score.js and argus-servers.js, the log counts and the
 * memory usage of argus-wallboard-score.js, the metrics of argus-servers.js).
 *
 * The arrow shows where the value is going (rising or falling), the color whether that is good or bad. The endpoints
 * publish only the name of the trend (e.g. "IMPROVING"), so the caller has to tell which direction is desirable:
 * HIGHER_IS_BETTER for the health scores, LOWER_IS_BETTER for usages and log counts.
 *
 * Mirrors net.microfalx.metrics.statistics.TrendIndicator: toText and toDescription return the same texts. Keep them in
 * sync. A missing name (an application with an older Argus) or one not known here is handled as UNKNOWN.
 *
 * Read the global when rendering, not when a script loads: SBA does not guarantee the order of the extensions.
 */
(function () {
  'use strict';

  var UNKNOWN = 'UNKNOWN';

  var HIGHER_IS_BETTER = 'HIGHER_IS_BETTER';
  var LOWER_IS_BETTER = 'LOWER_IS_BETTER';

  // The trends with a movement have a text and a description for each way the value can go.
  var SHARPLY = { rising: ['\u21C8', 'Sharply rising'], falling: ['\u21CA', 'Sharply falling'] }; // ⇈ ⇊
  var MODERATELY = { rising: ['\u2191', 'Rising'], falling: ['\u2193', 'Falling'] }; // ↑ ↓
  var SLIGHTLY = { rising: ['\u2197', 'Slightly rising'], falling: ['\u2198', 'Slightly falling'] }; // ↗ ↘

  var TRENDS = {
    SHARPLY_WORSENING: { movement: SHARPLY, outcome: 'worsening' },
    WORSENING: { movement: MODERATELY, outcome: 'worsening' },
    SLIGHTLY_WORSENING: { movement: SLIGHTLY, outcome: 'worsening' },
    STABLE: { text: '\u2192', description: 'Stable' }, // →
    FLUCTUATING: { text: '\u2195', description: 'Fluctuating' }, // ↕
    SLIGHTLY_IMPROVING: { movement: SLIGHTLY, outcome: 'improving' },
    IMPROVING: { movement: MODERATELY, outcome: 'improving' },
    SHARPLY_IMPROVING: { movement: SHARPLY, outcome: 'improving' },
    UNKNOWN: { text: '?', description: 'Unknown' },
  };

  function resolve(trend) {
    return Object.prototype.hasOwnProperty.call(TRENDS, trend) ? TRENDS[trend] : TRENDS[UNKNOWN];
  }

  // The [text, description] of a trend with a movement, for the way the value is going.
  function movementOf(resolved, direction) {
    var rising = (resolved.outcome === 'improving') === (direction === HIGHER_IS_BETTER);
    return rising ? resolved.movement.rising : resolved.movement.falling;
  }

  globalThis.ArgusTrend = {
    // Which direction of change is desirable, mirrors net.microfalx.metrics.statistics.Direction.
    HIGHER_IS_BETTER: HIGHER_IS_BETTER,
    LOWER_IS_BETTER: LOWER_IS_BETTER,
    // Whether there is a trend to show; like the health report, the scores have no glyph while it is not known.
    isKnown: function (trend) {
      return resolve(trend) !== TRENDS[UNKNOWN];
    },
    // Mirror Trend.isWorsening() and Trend.isImproving(); neither for a stable, fluctuating or unknown trend.
    isWorsening: function (trend) {
      return resolve(trend).outcome === 'worsening';
    },
    isImproving: function (trend) {
      return resolve(trend).outcome === 'improving';
    },
    // The CSS classes (argus-wallboard-score.css) of the glyph shown after a metric, colored by whether the trend is good or bad.
    toClass: function (trend) {
      return 'argus-trend argus-trend--' + (this.isWorsening(trend) ? 'worsening' : this.isImproving(trend) ? 'improving' : 'neutral');
    },
    toText: function (trend, direction) {
      var resolved = resolve(trend);
      return resolved.movement ? movementOf(resolved, direction)[0] : resolved.text;
    },
    toDescription: function (trend, direction) {
      var resolved = resolve(trend);
      return resolved.movement ? movementOf(resolved, direction)[1] + ' (' + resolved.outcome + ')' : resolved.description;
    },
  };
})();
