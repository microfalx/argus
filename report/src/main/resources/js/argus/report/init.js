// Constants
const RENDER_DELAY_MS = 10; // Delay in milliseconds between rendering charts and sparklines

/**
 * Scroll to the top button
 */
function initMoveToTopButton() {
    console.info("Initialize move to top button");
    let backToTopButton = document.getElementById("btn-back-to-top");
    if (backToTopButton) {
        backToTopButton.addEventListener("click", function () {
            document.body.scrollTop = 0;
            document.documentElement.scrollTop = 0;
        });
    }
    window.onscroll = function () {
        scrollFunction();
    };

    function scrollFunction() {
        if (document.body.scrollTop > 20 || document.documentElement.scrollTop > 20) {
            backToTopButton.style.display = "block";
        } else {
            backToTopButton.style.display = "none";
        }
    }
}

/**
 * Initializes the tooltips for the report.
 */
function initializeTooltips() {
    console.info("Initialize tooltips");
    const tooltipElements = $('[data-toggle="tooltip"]').toArray();

    function processNextTooltip() {
        const element = tooltipElements.shift();
        if (!element) {
            console.info("Tooltips initialized");
            return;
        }
        //console.info("Initialize tooltip: ", element);
        try {
            $(element).tooltip();
        } catch (e) {
            console.error("Failed to process tooltip for element: ", element, e);
        }
        window.setTimeout(processNextTooltip, 0);
    }

    window.setTimeout(processNextTooltip, 0);
}

/**
 * Initializes the sparklines for the report.
 *
 * Each sparkline is an element with the `sparkline-bar` class, carrying the values as a comma separated list
 * of numbers (the text of the element) and the type of sparkline as a class (`sparkline-score` or
 * `sparkline-memory`). The sparklines are rendered with ApexCharts (see #renderSparklineChart).
 */
function initializeSparklines() {
    console.info("Initialize sparklines");
    const sparklines = $('.sparkline-bar').toArray();

    function processSparkline(element) {
        const isScore = $(element).hasClass('sparkline-score');
        const isMemory = $(element).hasClass('sparkline-memory');
        if (!(isScore || isMemory)) return;
        const values = parseSparklineValues(element.textContent);
        element.textContent = '';
        if (values.length === 0) return;
        $(element).removeClass('d-none');
        const options = {
            element: element,
            type: isScore ? 'score' : 'memory',
            values: values
        };
        const height = parseInt(element.style.height, 10);
        if (height > 0) options.chart = {height: height};
        renderSparklineChart(options);
    }

    function processNextSparkline() {
        const element = sparklines.shift();
        if (!element) {
            console.info("Sparklines initialized");
            return;
        }
        try {
            processSparkline(element);
        } catch (e) {
            console.error("Failed to process sparkline for element: ", element, e);
        }
        window.setTimeout(processNextSparkline, RENDER_DELAY_MS);
    }

    window.setTimeout(processNextSparkline, 0);
}

function initializeDataTables() {
    console.info("Initialize data tables");
    const tables = $('.datatable').toArray();
    showProgress();

    function processNextTable() {
        const table = tables.shift();
        if (!table) {
            console.info("DataTables initialized");
            hideProgress();
            initializeTooltips();
            return;
        }
        //console.info("Initialize data table: ", table);
        if (!$.fn.DataTable.isDataTable(table)) {
            $(table).DataTable({
                "order": [],
                scrollX: true,
                autoWidth: false
            });
        }
        window.setTimeout(processNextTable, RENDER_DELAY_MS);
    }

    window.setTimeout(processNextTable, 0);
}

function initializeNavigation() {
    let nav = document.querySelector("aside.navbar-vertical.navbar-folded-hover");
    if (!nav) return;
    nav.addEventListener("click", function (event) {
        let link = event.target.closest(".nav-link");
        if (!link) return;
        nav.classList.remove("navbar-folded-hover");
        nav.classList.add("navbar-folded");
        link.blur();
        let releaseFold = function () {
            nav.classList.remove("navbar-folded");
            nav.classList.add("navbar-folded-hover");
        };
        nav.addEventListener("mouseleave", releaseFold, {once: true});
    });
}

function showProgress() {
    const progressButton = findButton();
    this._progressCount = (this._progressCount || 0) + 1;
    if (progressButton && this._progressCount === 1) {
        console.info("Show progress button: ", progressButton);
        progressButton.style.display = "block";
    }
}

function hideProgress() {
    const progressButton = findButton();
    this._progressCount = (this._progressCount || 0) - 1;
    if (progressButton && this._progressCount <= 0) {
        console.info("Hide progress button: ", progressButton);
        progressButton.style.display = "none";
    }
}

function findButton() {
    return document.getElementById("btn-progress");
}

/**
 * Initializes the report by setting up the move to top button, sparklines, and data tables.
 */
function initReport() {
    console.log("Initializing report...");
    $(document).ready(function () {
        initializeNavigation();
        initMoveToTopButton();
        initializeSparklines();
        initializeDataTables();
    });
}