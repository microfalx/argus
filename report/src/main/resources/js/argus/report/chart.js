/**
 * Renders a pie chart using ApexCharts for the given element ID.
 *
 * @param {Object} options options to configure the chart.
 * @see #renderChart
 */
function renderPieChart(options) {
    options = applyProperties({
        title: {
            align: 'left',
            margin: 10
        },
        legend: {},
        noData: {
            text: "No data available",
            align: 'center',
            verticalAlign: 'middle',
            style: {
                fontSize: '14px',
            },
        },
        chart: {
            type: 'pie',
            animations: {
                enabled: false
            },
            toolbar: {
                show: false
            },
            zoom: {
                enabled: false,
            }
        }
    }, options);
    renderChart(options);
}

/**
 * Renders a bar chart using ApexCharts for the given element ID.
 *
 * @param {Object} options options to configure the chart.
 * @see #renderChart
 */
function renderBarChart(options) {
    options = applyProperties({
        chart: {
            type: 'bar',
            animations: {
                enabled: false
            },
            toolbar: {
                show: false
            },
            zoom: {
                enabled: false,
            }
        },
        title: {
            align: 'left',
            margin: 10
        },
        plotOptions: {
            bar: {
                borderRadius: 4,
                borderRadiusApplication: 'end',
                horizontal: true,
            }
        },
        dataLabels: {
            enabled: false
        }
    }, options);
    renderChart(options);
}

/**
 * Renders a column (horizontal bars) chart using ApexCharts for the given element ID.
 *
 * @param {Object} options options to configure the chart.
 * @see #renderChart
 */
function renderColumnChart(options) {
    options = applyProperties({
        chart: {
            type: 'bar',
            animations: {
                enabled: false
            },
            toolbar: {
                show: false
            },
            zoom: {
                enabled: false,
            }
        },
        plotOptions: {
            bar: {
                horizontal: false,
                columnWidth: '55%',
                borderRadius: 5,
                borderRadiusApplication: 'end'
            },
        },
        dataLabels: {
            enabled: false
        },
        stroke: {
            show: true,
            width: 2,
            colors: ['transparent']
        },
        fill: {
            opacity: 1
        },
        title: {
            align: 'left',
            margin: 10
        },
        tooltip: {
            y: {
                formatter: function (val) {
                    return val
                }
            }
        }
    }, options);
    renderChart(options);
}

/**
 * Renders a column chart using ApexCharts for the given element ID.
 *
 * @param {Object} options options to configure the chart.
 * @see #renderChart
 */
function renderColumnSeriesChart(options) {
    const unit = options.unit;
    delete options.unit;
    options = applyProperties({
        chart: {
            type: 'bar',
            animations: {
                enabled: false
            },
            toolbar: {
                show: false
            },
            zoom: {
                enabled: false,
            }
        },
        dataLabels: {
            enabled: false
        },
        plotOptions: {
            bar: {
                horizontal: false,
                columnWidth: '55%'
            }
        },
        title: {
            align: 'left',
            margin: 10
        },
        legend: {
            position: 'top',
            horizontalAlign: 'left'
        },
        xaxis: {
            type: 'datetime',
            labels: {
                datetimeFormatter: {
                    year: 'yyyy',
                    month: 'MMM \'yy',
                    day: 'dd MMM',
                    hour: 'HH:mm'
                }
            }
        },
        yaxis: {
            labels: {
                formatter: function (value) {
                    return formatValue(value, unit)
                }
            }
        },
        tooltip: {
            enabled: true,
            followCursor: true,
            onDatasetHover: {
                highlightDataSeries: true,
            },
            x: {
                formatter: dateTimeFormatter
            },
            y: {
                formatter: function (value) {
                    return formatValue(value, unit)
                },
                title: {
                    formatter: (seriesName) => seriesName,
                },
            }
        },
    }, options);
    renderChart(options);
}

/**
 * Renders a bar chart using ApexCharts for the given element ID.
 *
 * @param {Object} options options to configure the chart.
 * @see #renderChart
 */
function renderAreaSeriesChart(options) {
    const unit = options.unit;
    delete options.unit;
    options = applyProperties({
        chart: {
            type: 'area',
            animations: {
                enabled: false
            },
            toolbar: {
                show: false
            },
            zoom: {
                enabled: false,
            }
        },
        dataLabels: {
            enabled: false
        },
        stroke: {
            width: 2,
            curve: 'monotoneCubic'
        },
        fill: {
            type: 'gradient',
            gradient: {
                opacityFrom: 0.6,
                opacityTo: 0.8,
            }
        },
        title: {
            align: 'left',
            margin: 10
        },
        legend: {
            position: 'top',
            horizontalAlign: 'left'
        },
        yaxis: {
            labels: {
                formatter: function (value) {
                    return formatValue(value, unit)
                }
            }
        },
        tooltip: {
            enabled: true,
            followCursor: true,
            onDatasetHover: {
                highlightDataSeries: true,
            },
            x: {
                formatter: dateTimeFormatter
            },
            y: {
                formatter: function (value) {
                    return formatValue(value, unit)
                },
                title: {
                    formatter: (seriesName) => seriesName,
                },
            }
        },
    }, options);
    renderChart(options);
}

/**
 * Renders a bar chart using ApexCharts for the given element ID.
 *
 * @param {Object} options options to configure the chart.
 * @see #renderChart
 */
function renderTreeMapChart(options) {
    const unit = options.unit;
    delete options.unit;
    options = applyProperties({
        legend: {
            show: false
        },
        title: {
            align: 'left',
            margin: 10
        },
        noData: {
            text: "No data available",
            align: 'center',
            verticalAlign: 'middle',
            style: {
                fontSize: '14px',
            },
        },
        tooltip: {
            enabled: true,
            followCursor: true,
            onDatasetHover: {
                highlightDataSeries: true,
            },
            y: {
                formatter: function (value) {
                    return formatValue(value, unit)
                },
                title: {
                    formatter: (seriesName) => seriesName,
                },
            }
        },
        chart: {
            type: 'treemap',
            animations: {
                enabled: false
            },
            toolbar: {
                show: false
            },
            zoom: {
                enabled: false,
            }
        }
    }, options);
    renderChart(options);
}

/**
 * Color thresholds used by sparklines, per sparkline type.
 *
 * Each threshold applies to values lower than `to`; the first matching threshold wins.
 */
const SPARKLINE_THRESHOLDS = {
    score: [
        {to: 4, color: '#d63939'},
        {to: 7, color: '#f59f00'},
        {to: Infinity, color: '#2fb344'}
    ],
    memory: [
        {to: 1000000, color: '#76c885'},
        {to: 5000000, color: '#2fb344'},
        {to: 10000000, color: '#ffb931'},
        {to: 20000000, color: '#f59f00'},
        {to: 30000000, color: '#ef8888'},
        {to: 50000000, color: '#d55858'},
        {to: Infinity, color: '#d63939'}
    ]
};

/**
 * Default color for sparkline values which cannot be mapped to a threshold.
 */
const SPARKLINE_DEFAULT_COLOR = '#4099ff';

/**
 * Width (in pixels) allocated to each bar of a sparkline (bar and spacing).
 */
const SPARKLINE_BAR_WIDTH = 5;

/**
 * Returns the color of a sparkline value, based on the thresholds registered for the sparkline type.
 *
 * @param {String} type the type of sparkline ('score' or 'memory')
 * @param {number} value the value
 * @return {String} the color
 */
function getSparklineColor(type, value) {
    const thresholds = SPARKLINE_THRESHOLDS[type];
    if (!thresholds || !isNumber(value)) return SPARKLINE_DEFAULT_COLOR;
    for (const threshold of thresholds) {
        if (value < threshold.to) return threshold.color;
    }
    return SPARKLINE_DEFAULT_COLOR;
}

/**
 * Parses the values of a sparkline, provided as a comma separated list of numbers.
 *
 * @param {String} text the values as text
 * @return {number[]} the values
 */
function parseSparklineValues(text) {
    if (!text) return [];
    return text.split(',')
        .map(value => value.trim())
        .filter(value => value.length > 0)
        .map(value => Number(value))
        .map(value => isFinite(value) ? value : 0);
}

/**
 * Renders a sparkline (a small bar chart, without axes, legend or grid) using ApexCharts.
 *
 * Besides the standard ApexCharts options and `id` (or `element`, see #renderChart), the following
 * sparkline specific options are supported:
 * - `type`: the type of sparkline ('score' or 'memory'), which drives the colors, the range and the tooltip
 * - `values`: an array of numbers (or a comma separated list of numbers) to render
 *
 * @param {Object} options options to configure the chart.
 * @see #renderChart
 */
function renderSparklineChart(options) {
    const type = options.type || 'score';
    const unit = type === 'memory' ? 'BYTE' : null;
    let values = options.values;
    delete options.type;
    delete options.values;
    if (!Array.isArray(values)) values = parseSparklineValues(values);
    const isScore = type === 'score';
    options = applyProperties({
        chart: {
            type: 'bar',
            width: Math.max(values.length, 1) * SPARKLINE_BAR_WIDTH,
            height: 18,
            sparkline: {
                enabled: true
            },
            animations: {
                enabled: false
            },
            toolbar: {
                show: false
            },
            zoom: {
                enabled: false,
            },
            redrawOnParentResize: false,
            redrawOnWindowResize: false
        },
        series: [{
            name: isScore ? 'Score' : 'Memory',
            data: values
        }],
        colors: [function ({value}) {
            return getSparklineColor(type, value);
        }],
        plotOptions: {
            bar: {
                columnWidth: '80%',
                borderRadius: 0
            }
        },
        states: {
            hover: {
                filter: {
                    type: 'darken'
                }
            }
        },
        dataLabels: {
            enabled: false
        },
        yaxis: isScore ? {min: 0, max: 10} : {min: 0},
        tooltip: {
            enabled: true,
            fixed: {
                enabled: false
            },
            marker: {
                show: false
            },
            x: {
                show: false
            },
            y: {
                formatter: function (value) {
                    return unit ? formatValue(value, unit) : value;
                },
                title: {
                    formatter: () => ''
                }
            }
        }
    }, options);
    renderChart(options);
}

/**
 * Use the browser locale to format the date and time for the given value.
 *
 * @param {string|number} value the value as a timestamp or date string to format (accepted by Date).
 * @return {string|number}
 */
function dateTimeFormatter(value) {
    return new Date(value).toLocaleString(navigator.language, {
        month: 'short',
        day: 'numeric',
        year: 'numeric',
        hour: '2-digit',
        minute: '2-digit',
        second: '2-digit',
        hour12: true
    });
}

/**
 * Renders a chart using ApexCharts for the given element ID.
 *
 * The DOM identifier should be provided in the options object as the `id` property. Alternatively, the
 * DOM element can be provided directly as the `element` property (used by elements without an identifier,
 * like sparklines).
 *
 * @param {Object} options options to configure the chart.
 */
function renderChart(options) {
    let queue = window._chartQueue = window._chartQueue || [];
    queue.push(options);
    //console.info("Initialize chart :", options.id, " type: ", options.chart ? options.chart.type : "unknown");
    if (!window._chartProcessing) {
        window._chartProcessing = true;
        $(document).ready(function () {
            console.info("Initialize charts");
            showProgress();
            renderNextChart();
            // just in case, fire a delayed processing
            setTimeout(renderNextChart, 30000);
        });
    }
}

/**
 * Picks a chart from the queue and renders it.
 *
 * This function is called recursively until all charts in the queue are rendered.
 */
function renderNextChart() {
    if (window._chartQueue.length > 0) {
        let options = window._chartQueue.shift();
        if (options) doRenderChart(options);
    } else {
        window._noChartCount = (window._noChartCount || 0) + 1;
        if (window._noChartCount < 5) {
            setTimeout(function () {
                renderNextChart();
            }, 1000);
        } else {
            hideProgress();
        }
    }
}

/**
 * Actually renders the chart using ApexCharts for the given element ID.
 *
 * @param {Object} options options to configure the chart.
 */
function doRenderChart(options) {
    const id = options.id;
    const element = options.element;
    delete options.id;
    delete options.element;
    let dom = element || document.querySelector("#" + id);
    if (dom) {
        //console.info("Initialize chart :", dom);
        let chart = new ApexCharts(dom, options);
        chart.render();
    } else {
        console.warn("Failed to find chart element with id: ", id);
    }
    setTimeout(function () {
        renderNextChart();
    }, RENDER_DELAY_MS);
}