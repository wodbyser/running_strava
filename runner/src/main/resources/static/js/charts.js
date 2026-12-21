/* =========================================================================
   charts.js — one building block for every time chart (improvement plan 3.3)

   A page passes its data and a spec to RC.timeChart(canvas, spec). Every time
   chart then behaves the same:
     - hover (or a tap on a phone): one vertical guide and one tooltip with the
       full Dutch date, the value with its unit and the name of the run;
     - click: a run opens the training, a day without a run opens that day on
       Herstel, a week or month opens the list of that period;
     - shared markers on every time axis: races (a flag), pain logs (a dot) and
       days without data (hatched, never zero, never a straight line over it);
     - raw points stay light, the moving average is the continuous line;
     - an uncertainty band where the app has one (dashed = app estimate);
     - deviating points get a ring; a click opens the explanation next to the
       chart (on a phone a sheet from the bottom), from /performance/run/{id}/why.

   Nothing here decides what is true: the app's verdicts live in `core`.
   ========================================================================= */
(function () {
    'use strict';
    if (!window.RC) return;
    var RC = window.RC;

    /* ---------- Dutch numbers and dates ---------- */
    /** A number in Dutch notation: 3,4 · 1.234 · 12,35. digits = null picks a readable precision. */
    RC.num = function (value, digits) {
        if (value == null || value === '' || isNaN(value)) return '–';
        var v = Number(value);
        var d = digits == null ? (Math.abs(v) >= 100 ? 0 : Math.abs(v) >= 10 ? 1 : 2) : digits;
        return v.toLocaleString('nl-BE', { minimumFractionDigits: 0, maximumFractionDigits: d });
    };

    /** The same, with exactly `digits` decimals: an axis or a value that stays 1,20 and never becomes 1,2. */
    RC.numFixed = function (value, digits) {
        if (value == null || value === '' || isNaN(value)) return '–';
        var d = digits == null ? 0 : digits;
        return Number(value).toLocaleString('nl-BE', { minimumFractionDigits: d, maximumFractionDigits: d });
    };

    /** How many decimals an axis needs, taken from the distance between two ticks (0,05 asks for two). */
    function tickDecimals(ticks) {
        if (!ticks || ticks.length < 2) return null;
        var step = Math.abs(ticks[1].value - ticks[0].value);
        if (!step) return null;
        return Math.max(0, Math.min(3, Math.ceil(-Math.log10(step))));
    }

    /** "3 dec 2026" for a day, "week van 30 nov 2026" for a week, "december 2026" for a month. */
    RC.dateFull = function (iso, grain) {
        if (!iso) return '';
        if (grain === 'month') return RCDate.format(iso, 'monthLong');
        if (grain === 'week') return RCDate.format(iso, 'weekOf');
        return RCDate.format(iso, 'dayLong');
    };

    /** "3 dec" — a tick label, short enough for a phone. */
    RC.shortDate = function (iso) { return RCDate.format(iso, 'dayShort'); };

    var PALETTE = ['#0e6655', '#c2410c', '#2f6db0', '#8a6500', '#5b2f86', '#15202b', '#26764a'];
    var NAMED = {
        ink: '#15202b', s1: '#15202b', s2: '#c2410c', accent: '#0e6655', blue: '#2f6db0', green: '#26764a',
        amber: '#8a6500', orange: '#c2410c', violet: '#5b2f86', sage: '#8aa6a0', light: '#c9d1d8', muted: '#5b6875',
        warn: '#d99a1c', ok: '#2f8f5b', bad: '#a8261b'
    };
    function color(name, i) {
        if (!name) return PALETTE[i % PALETTE.length];
        return NAMED[name] || name;
    }

    /** The same colour, translucent: raw points stay light behind a solid moving average. */
    function alpha(value, a) {
        if (typeof value !== 'string') return value;
        var m = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(value);
        if (!m) return value;
        return 'rgba(' + parseInt(m[1], 16) + ',' + parseInt(m[2], 16) + ',' + parseInt(m[3], 16) + ',' + a + ')';
    }

    /* ---------- plugins shared by every time chart ---------- */

    /** One vertical guide at the point the tooltip describes. */
    var crosshair = {
        id: 'rcCrosshair',
        afterDatasetsDraw: function (chart) {
            var t = chart.tooltip;
            var active = t && t.getActiveElements ? t.getActiveElements() : [];
            if (!active.length) return;
            var x = active[0].element.x;
            if (x == null) return;
            var area = chart.chartArea;
            var ctx = chart.ctx;
            ctx.save();
            ctx.beginPath();
            ctx.setLineDash([3, 3]);
            ctx.lineWidth = 1;
            ctx.strokeStyle = RC.css('--line-strong', '#c8d1d8');
            ctx.moveTo(x, area.top);
            ctx.lineTo(x, area.bottom);
            ctx.stroke();
            ctx.restore();
        }
    };

    /** Races, pain logs and days without data, drawn on the shared time axis. */
    var markers = {
        id: 'rcMarkers',
        afterDatasetsDraw: function (chart) {
            var spec = chart.$rcSpec;
            if (!spec) return;
            var area = chart.chartArea;
            var x = chart.scales.x;
            var ctx = chart.ctx;
            if (!area || !x) return;

            // Days without data: a hatched column, so "unknown" never reads as zero or as a straight line.
            if (spec.gaps && spec.gaps.length) {
                spec.gaps.forEach(function (i) {
                    var left = x.getPixelForValue(i - 0.5);
                    var right = x.getPixelForValue(i + 0.5);
                    if (right <= area.left || left >= area.right) return;
                    left = Math.max(left, area.left);
                    right = Math.min(right, area.right);
                    ctx.save();
                    ctx.beginPath();
                    ctx.rect(left, area.top, right - left, area.bottom - area.top);
                    ctx.clip();
                    ctx.strokeStyle = RC.css('--line', '#e2e7eb');
                    ctx.lineWidth = 1;
                    for (var px = left - (area.bottom - area.top); px < right + (area.bottom - area.top); px += 8) {
                        ctx.beginPath();
                        ctx.moveTo(px, area.bottom);
                        ctx.lineTo(px + (area.bottom - area.top), area.top);
                        ctx.stroke();
                    }
                    ctx.restore();
                });
            }

            // Races: a small flag at the top of the axis.
            (spec.raceMarks || []).forEach(function (m) {
                var px = x.getPixelForValue(m.position);
                if (px < area.left - 2 || px > area.right + 2) return;
                ctx.save();
                ctx.strokeStyle = RC.css('--accent', '#0e6655');
                ctx.fillStyle = RC.css('--accent', '#0e6655');
                ctx.lineWidth = 1.5;
                ctx.beginPath();
                ctx.moveTo(px + 0.5, area.top + 1);
                ctx.lineTo(px + 0.5, area.top + 15);
                ctx.stroke();
                ctx.beginPath();
                ctx.moveTo(px + 0.5, area.top + 1);
                ctx.lineTo(px + 9.5, area.top + 4.5);
                ctx.lineTo(px + 0.5, area.top + 8);
                ctx.closePath();
                ctx.fill();
                ctx.restore();
            });

            // Optional race names next to the flags; a label that would overlap the previous one is left out.
            if (spec.raceLabels) {
                var lastRight = -Infinity;
                ctx.save();
                ctx.font = '600 11px system-ui, sans-serif';
                ctx.fillStyle = RC.css('--ink', '#15202b');
                ctx.textBaseline = 'top';
                var sorted = (spec.raceMarks || []).slice().sort(function (a, b) { return a.position - b.position; });
                sorted.forEach(function (m, mi) {
                    var px = x.getPixelForValue(m.position);
                    var nextPx = mi + 1 < sorted.length ? x.getPixelForValue(sorted[mi + 1].position) : Infinity;
                    if (px < area.left - 2 || px > area.right + 2) return;
                    var text = String(m.label || '').replace(/:\s*\d.*$/, '');
                    var w = ctx.measureText(text).width;
                    var left = px + 12;
                    if (left + w > area.right) { left = px - 6 - w; ctx.textAlign = 'left'; }
                    if (left < lastRight + 6 || left < area.left || left + w > nextPx - 4) return;
                    ctx.textAlign = 'left';
                    ctx.lineWidth = 3; ctx.lineJoin = 'round'; ctx.strokeStyle = RC.css('--surface', '#ffffff'); ctx.strokeText(text, left, area.top + 1);
                    ctx.fillText(text, left, area.top + 1);
                    lastRight = left + w;
                });
                ctx.restore();
            }

            // Pain logs: a dot at the foot of the axis, darker with more pain.
            (spec.painMarks || []).forEach(function (m) {
                var px = x.getPixelForValue(m.position);
                if (px < area.left - 4 || px > area.right + 4) return;
                var col = m.value >= 7 ? '#a8261b' : m.value >= 4 ? '#c2410c' : '#d99a1c';
                ctx.save();
                ctx.beginPath();
                ctx.arc(px, area.bottom - 5, 4, 0, Math.PI * 2);
                ctx.fillStyle = col;
                ctx.fill();
                ctx.lineWidth = 1.5;
                ctx.strokeStyle = RC.css('--surface', '#ffffff');
                ctx.stroke();
                ctx.restore();
            });
        }
    };

    if (window.Chart) {
        window.Chart.register(crosshair, markers);
    }

    /* ---------- spec normalisation ---------- */

    function looksIso(v) { return typeof v === 'string' && /^\d{4}-\d{2}-\d{2}/.test(v); }

    /** Which label belongs to a date: exact for days and months, "inside the week" for weeks. */
    function indexOfDate(dates, grain, iso) {
        if (!dates || !dates.length || !iso) return -1;
        var exact = dates.indexOf(iso);
        if (exact >= 0) return exact;
        if (grain === 'month') {
            var ym = iso.slice(0, 7);
            for (var m = 0; m < dates.length; m++) if (String(dates[m]).slice(0, 7) === ym) return m;
            return -1;
        }
        if (grain === 'week') {
            var d = new Date(iso + 'T00:00:00').getTime();
            for (var w = 0; w < dates.length; w++) {
                var start = new Date(String(dates[w]).slice(0, 10) + 'T00:00:00').getTime();
                if (d >= start && d < start + 7 * 864e5) return w;
            }
        }
        return -1;
    }

    function normalize(spec) {
        spec = spec || {};
        spec.grain = spec.grain || 'day';
        var dates = spec.dates || (looksIso((spec.labels || [])[0]) ? spec.labels : []);
        spec.dates = dates;
        spec.series = spec.series || [];
        spec.deviatingMap = spec.deviatingMap || {};
        if (spec.deviating) spec.deviating.forEach(function (id) { spec.deviatingMap[String(id)] = true; });

        // Positions of the markers on this axis. A marker outside the window is left out.
        spec.raceMarks = [];
        spec.painMarks = [];
        var mm = spec.markers || {};
        (mm.races || []).forEach(function (r) {
            var i = indexOfDate(dates, spec.grain, r.date);
            if (i >= 0) spec.raceMarks.push({ position: i, label: r.label || 'wedstrijd' });
        });
        (mm.pain || []).forEach(function (p) {
            var i = indexOfDate(dates, spec.grain, p.date);
            if (i >= 0) spec.painMarks.push({ position: i, value: p.value, id: p.id });
        });

        // Gaps: days where not one series has a value. Never drawn as zero, never joined by a line.
        if (spec.gaps) {
            spec.gaps = spec.gaps.map(function (d) {
                return typeof d === 'number' ? d : indexOfDate(dates, spec.grain, d);
            }).filter(function (i) { return i >= 0; });
        } else if (spec.grain === 'day' && dates.length && spec.hatchGaps !== false) {
            spec.gaps = [];
            for (var i = 0; i < dates.length; i++) {
                var any = spec.series.some(function (s) {
                    return !s.band && !s.averageOf && s.values && s.values[i] != null;
                });
                if (!any) spec.gaps.push(i);
            }
        } else {
            spec.gaps = [];
        }
        return spec;
    }

    /* ---------- datasets ---------- */

    function radiusArray(s, spec, base) {
        if (!s.ids) return base;
        return s.ids.map(function (id) {
            var dev = id != null && spec.deviatingMap[String(id)];
            return dev ? base + 3 : base;
        });
    }

    function borderWidthArray(s, spec, base) {
        if (!s.ids) return base;
        return s.ids.map(function (id) {
            return id != null && spec.deviatingMap[String(id)] ? 2 : base;
        });
    }

    function borderColorArray(s, spec, base) {
        if (!s.ids) return base;
        return s.ids.map(function (id) {
            return id != null && spec.deviatingMap[String(id)] ? RC.mapColor('#a8261b', RC.isDark()) : base;
        });
    }

    function dataset(s, spec, index) {
        var col = color(s.color, index);
        // Points that carry their own training id (a scatter of runs) still get the ring for a deviating run.
        if (!s.ids && s.points) s.ids = s.points.map(function (p) { return p ? p.id : null; });
        var ds = {
            label: s.label || '',
            data: s.values || s.points || [],
            yAxisID: s.axis || 'y',
            order: s.order == null ? 1 : s.order,
            rcUnit: s.unit || spec.unit || '',
            rcKey: s.key || null,
            rcSeries: s
        };
        if (s.bar) {
            ds.type = 'bar';
            ds.backgroundColor = s.colors || col;
            ds.borderRadius = 3;
            ds.maxBarThickness = s.thick || 46;
            if (spec.stacked) ds.stack = 'rc';
            ds.order = s.order == null ? 2 : s.order;
            if (s.ids) {
                ds.pointBorderColor = borderColorArray(s, spec, col);
                ds.pointBorderWidth = 0;
            }
            return ds;
        }
        if (s.kind === 'scatter') {
            ds.type = 'scatter';
            ds.backgroundColor = s.hollow ? RC.mapColor('#ffffff', RC.isDark()) : (s.solid ? col : alpha(col, 0.55));
            ds.borderColor = col;
            ds.pointRadius = radiusArray(s, spec, s.radius == null ? 4 : s.radius);
            // A finger or a mouse should not have to hit the exact centre of a dot.
            ds.pointHitRadius = s.hit == null ? 8 : s.hit;
            ds.pointStyle = s.shape || 'circle';
            ds.pointBorderColor = borderColorArray(s, spec, col);
            ds.pointBorderWidth = borderWidthArray(s, spec, 1);
            ds.showLine = false;
            return ds;
        }
        ds.type = 'line';
        // Raw points behind a moving average stay light: the average is the line you read.
        var light = s.light === true;
        var lineCol = light ? 'rgba(21,32,43,0.22)' : col;
        ds.borderColor = lineCol;
        ds.backgroundColor = lineCol;
        ds.borderWidth = s.width == null ? (light ? 1 : (s.estimate ? 1.5 : 2)) : s.width;
        ds.borderDash = s.estimate ? [6, 4] : (s.dash || []);
        ds.tension = 0;
        if (s.dashUntil != null) {
            // The first stretch of a model line (its build-up period) is dotted: not yet reliable.
            ds.segment = { borderDash: function (ctx) { return ctx.p0DataIndex <= s.dashUntil ? [3, 4] : undefined; } };
        }
        // A line never runs through a gap: spanGaps stays false unless the page asks otherwise.
        ds.spanGaps = s.spanGaps === true;
        ds.showLine = s.showLine !== false;
        var base = s.showLine === false ? 4 : (light ? 1.5 : (s.radius == null ? 2.5 : s.radius));
        ds.pointRadius = radiusArray(s, spec, base);
        ds.pointHoverRadius = radiusArray(s, spec, base + 2);
        ds.pointHitRadius = s.hit == null ? 6 : s.hit;
        ds.pointStyle = s.shape || 'circle';
        if (s.hollowAt) {
            // A hollow point marks a month with too little data: shape and fill, not colour alone.
            ds.pointBackgroundColor = (s.values || []).map(function (v, i) {
                return s.hollowAt[i] ? RC.css('--surface', '#ffffff') : (light ? lineCol : col);
            });
        } else {
            ds.pointBackgroundColor = light ? lineCol : (s.hollow ? RC.mapColor('#ffffff', RC.isDark()) : col);
        }
        ds.pointBorderColor = borderColorArray(s, spec, light ? lineCol : col);
        ds.pointBorderWidth = borderWidthArray(s, spec, 1);
        if (s.pointColors) {
            // One colour per point, for a value that is judged against its own norm (shape and position stay the same).
            ds.pointBackgroundColor = s.pointColors;
            ds.pointBorderColor = s.pointColors;
        }
        if (s.radii) {
            ds.pointRadius = s.radii;
            ds.pointHoverRadius = s.radii.map(function (r) { return r + 2; });
        }
        if (light) ds.order = 6;
        return ds;
    }

    /** A band of uncertainty: the low line is invisible, the high one fills down to it. */
    function bandDatasets(spec) {
        var b = spec.band;
        if (!b || !b.high) return [];
        var estimates = b.estimate !== false;
        return [
            { label: 'band-laag', yAxisID: b.axis || 'y', data: b.low || b.high.map(function () { return null; }), borderWidth: 0, pointRadius: 0, pointHoverRadius: 0, fill: false, spanGaps: false, order: 9 },
            {
                label: b.label || 'Eigen norm', yAxisID: b.axis || 'y', data: b.high, borderWidth: 1, borderDash: [3, 3],
                borderColor: RC.mapColor('#2f8f5b', RC.isDark()), backgroundColor: 'rgba(47,143,91,0.14)',
                pointRadius: 0, pointHoverRadius: 0, fill: '-1', spanGaps: false, order: 9,
                rcBand: true, rcEstimate: estimates
            }
        ];
    }

    function movingAverage(values, windowSize) {
        var out = [], sum = 0, count = 0;
        for (var i = 0; i < values.length; i++) {
            var v = values[i];
            if (v == null) { out.push(null); continue; }
            sum += v; count++;
            if (i >= windowSize) {
                var old = values[i - windowSize];
                if (old != null) { sum -= old; count--; }
            }
            out.push(count ? sum / count : null);
        }
        return out;
    }

    /* ---------- tooltip and ticks ---------- */

    function titleOf(spec, i, raw) {
        if (raw && raw.title) return raw.title;
        if (spec.titleFor) return spec.titleFor(i, raw);
        var iso = spec.dates[i] || (raw && (raw.date || raw.iso)) || spec.labels[i];
        return RC.dateFull(iso, spec.grain);
    }

    function nameOf(spec, i, raw) {
        if (raw && raw.name) return raw.name;
        if (spec.names && spec.names[i]) return spec.names[i];
        if (spec.nameFor) return spec.nameFor(i);
        return '';
    }

    function valueText(spec, series, value, raw, index) {
        var digits = series && series.digits != null ? series.digits : (spec.digits == null ? null : spec.digits);
        // A gap in the line is a gap in the tooltip words too: the run had no measurement, so say that (3.6).
        if (value == null || value === '' || isNaN(value)) {
            return series && series.format ? series.format(value, raw, index) : 'geen meting';
        }
        var text = series && series.format ? series.format(value, raw, index) : RC.num(value, digits);
        var unit = (series && series.unit) || spec.unit || '';
        return text + (unit ? ' ' + unit : '');
    }

    function xTick(spec, value, index) {
        // On a category axis the tick value is the position in the labels; the tick index is only its place among the ticks.
        var at = typeof value === 'number' && spec.dates[value] ? value : index;
        var iso = spec.dates[at];
        if (!iso) return spec.labels[at];
        if (spec.grain === 'month') return RC.monthYear(String(iso).slice(0, 7) + '-01');
        return RC.shortDate(iso);
    }

    /* ---------- the panel with the explanation ---------- */

    var whyCache = {};

    function panelFor(canvas) {
        var box = canvas.closest('.chart-box');
        if (!box) return null;
        var host = box.parentElement;
        if (!host || !host.classList.contains('chart-with-panel')) {
            host = document.createElement('div');
            host.className = 'chart-with-panel';
            box.parentNode.insertBefore(host, box);
            host.appendChild(box);
        }
        var panel = host.querySelector(':scope > .why-panel');
        if (!panel) {
            panel = document.createElement('aside');
            panel.className = 'why-panel';
            panel.tabIndex = -1;
            panel.setAttribute('aria-label', 'Waarom deze training afweek');
            host.appendChild(panel);
        }
        return panel;
    }

    /** Opens the explanation of one deviating training next to the chart (a sheet from below on a phone). */
    RC.whyPanel = function (canvas, runId, title) {
        var panel = panelFor(canvas);
        if (!panel) return;
        var host = panel.parentElement;
        panel.innerHTML = '';
        var head = document.createElement('div');
        head.className = 'why-panel-head';
        var strong = document.createElement('strong');
        strong.textContent = title || 'Waarom deze training afweek';
        var close = document.createElement('button');
        close.type = 'button';
        close.className = 'why-panel-close';
        close.setAttribute('aria-label', 'Uitleg sluiten');
        close.innerHTML = '&times;';
        head.appendChild(strong);
        head.appendChild(close);
        panel.appendChild(head);

        var body = document.createElement('div');
        body.className = 'why-panel-body';
        // A skeleton in the shape of the explanation while it loads: never an empty panel or a bare "laden…" (3.6).
        body.innerHTML = '<div class="skeleton" role="status" aria-label="Uitleg laden">' +
            '<span class="skeleton-title"></span><span></span><span></span><span></span></div>';
        panel.appendChild(body);

        var foot = document.createElement('div');
        foot.className = 'why-panel-foot';
        var open = document.createElement('a');
        open.className = 'btn btn-primary btn-sm';
        open.href = '/activity/' + runId;
        open.textContent = 'Open de training';
        foot.appendChild(open);
        panel.appendChild(foot);

        function shut() {
            host.classList.remove('is-open');
            panel.removeAttribute('data-open');
            host.removeAttribute('data-rc-backdrop');
            var back = window.Chart && window.Chart.getChart ? window.Chart.getChart(canvas) : null;
            if (back) back.resize();
            document.removeEventListener('keydown', onKey);
            if (canvas.focus) canvas.focus();
        }
        function onKey(e) { if (e.key === 'Escape') shut(); }
        close.addEventListener('click', shut);
        document.addEventListener('keydown', onKey);
        host.classList.add('is-open');
        panel.setAttribute('data-open', 'true');
        var inst = window.Chart && window.Chart.getChart ? window.Chart.getChart(canvas) : null;
        if (inst) inst.resize();
        panel.focus({ preventScroll: true });

        var url = '/performance/run/' + runId + '/why';
        if (whyCache[runId]) {
            body.innerHTML = whyCache[runId];
            return;
        }
        fetch(url, { headers: { 'Accept': 'text/html' } })
            .then(function (r) { if (!r.ok) throw new Error('http ' + r.status); return r.text(); })
            .then(function (html) {
                whyCache[runId] = html;
                body.innerHTML = html;
            })
            .catch(function () {
                body.innerHTML = '<p class="callout">De uitleg kon niet geladen worden. Open de training voor de volledige analyse.</p>';
            });
    };

    /* ---------- click routing ---------- */

    function openUrl(url) {
        if (!url) return;
        window.location.href = url;
    }

    function clickHandler(spec, chart, evt) {
        var nearMode = !!spec.pointTooltip;
        var els = chart.getElementsAtEventForMode(evt, nearMode ? 'nearest' : 'index', { intersect: false }, false);
        if (!els.length) return;
        // In index mode every dataset at this x answers; the one under (or nearest to) the pointer is the one clicked.
        if (!nearMode && els.length > 1 && evt.x != null && evt.y != null) {
            var best = null, bestD = Infinity;
            els.forEach(function (e) {
                var el = e.element;
                var ds = chart.data.datasets[e.datasetIndex];
                if (!el || (ds && (ds.rcBand || /^(band-laag|low)$/.test(ds.label)))) return;
                var c = el.getCenterPoint ? el.getCenterPoint() : { x: el.x, y: el.y };
                if (c.y == null) return;
                var d = el.inRange && el.inRange(evt.x, evt.y) ? 0 : Math.hypot(c.x - evt.x, c.y - evt.y);
                if (d < bestD) { bestD = d; best = e; }
            });
            if (best) els = [best];
        }
        // With a free pointer (no intersection requirement) a click still has to land near the point it opens.
        if (nearMode && evt.x != null && els[0].element) {
            var ex = els[0].element.x, ey = els[0].element.y;
            if (ex != null && ey != null && Math.abs(ex - evt.x) > 34) return;
        }
        var i = els[0].index;
        var raw = els[0].element.$context ? els[0].element.$context.raw : null;

        // A pain log sits on the axis itself and opens the journal.
        var px = els[0].element.x;
        var pain = (spec.painMarks || []).filter(function (m) {
            return Math.abs(chart.scales.x.getPixelForValue(m.position) - px) < 7;
        })[0];
        if (pain) { openUrl('/pain' + (pain.id ? '#log-' + pain.id : '')); return; }

        var series = (els[0].element.$context && els[0].element.$context.dataset.rcSeries) || {};
        var id = raw && raw.id != null ? raw.id : series.ids ? series.ids[i] : null;

        // An explanation first: the deviating point is the interesting one, not the training page.
        if (id != null && spec.deviatingMap[String(id)] && spec.why !== false) {
            RC.whyPanel(chart.canvas, id, nameOf(spec, i, raw) || titleOf(spec, i, raw));
            return;
        }
        if (spec.urlFor) { openUrl(spec.urlFor(i, els[0].datasetIndex, raw)); return; }
        if (series.urls) { openUrl(series.urls[i]); return; }
        if (id != null) { openUrl((spec.runUrl || '/activity/') + id); return; }
        if (spec.rangeUrls) { openUrl(spec.rangeUrls[i]); return; }
        if (spec.dayRecovery !== false && spec.grain === 'day' && spec.dates[i]) {
            openUrl('/recovery?date=' + spec.dates[i]);
        }
    }

    /* ---------- the chart ---------- */

    /**
     * Builds one time chart from data and a spec. Returns a handle with the Chart instance once it exists.
     * spec:
     *   labels/dates, grain, unit, yTitle/yShort, yReverse/yBeginAtZero/yMax, stacked, legend,
     *   series[] (values|points, ids, label, color, bar, estimate, shape, hollow, axis, digits, averageOf),
     *   band {low, high, label}, previous {values, label}, markers {races, pain, gaps},
     *   deviating, runUrl, rangeUrls, dayRecovery, names, titleFor, note, empty
     */
    RC.timeChart = function (canvas, spec) {
        canvas = typeof canvas === 'string' ? document.getElementById(canvas) : canvas;
        if (!canvas || !window.Chart || !spec) return null;
        spec = normalize(spec);
        if (!spec.labels && !spec.series.length) return null;

        // Redrawing the same canvas after a period change: stop the old lazy observer and chart first.
        var previous = canvas.__rcHandle;
        if (previous) {
            if (previous.observer) previous.observer.disconnect();
            if (previous.chart) {
                try { previous.chart.destroy(); } catch (e) { /* already gone */ }
                // A chart destroyed by a period change must not stay in the retheme list.
                var at = (RC.charts || []).indexOf(previous.chart);
                if (at >= 0) RC.charts.splice(at, 1);
            }
            canvas.__rcHandle = null;
        }
        var box = canvas.closest ? canvas.closest('.chart-box') : null;
        if (box) box.classList.add('is-pending');

        var handle = { canvas: canvas, spec: spec, chart: null, observer: null };
        var created = false;

        function create() {
            if (created) return;
            created = true;
            if (handle.observer) { handle.observer.disconnect(); handle.observer = null; }

            var datasets = bandDatasets(spec);
            var pointsMode = spec.series.some(function (s) { return s.kind === 'scatter' || s.points; });
            // A moving average asks for light raw points behind it.
            spec.series.forEach(function (s) {
                if (s.averageOf != null && spec.series[s.averageOf]) spec.series[s.averageOf].light = true;
            });
            spec.series.forEach(function (s, i) {
                if (s.averageOf != null) {
                    var source = spec.series[s.averageOf];
                    var windowSize = s.window || 7;
                    datasets.push(dataset({
                        label: s.label || ('Voortschrijdend gemiddelde (' + windowSize + ' dagen)'),
                        values: movingAverage(source.values || [], windowSize),
                        color: s.color || source.color,
                        width: 2.5, radius: 0, order: 0, key: s.key
                    }, spec, i));
                    datasets[datasets.length - 1].rcSeries = s;
                    return;
                }
                datasets.push(dataset(s, spec, i));
            });

            var previousSet = null;
            if (spec.previous && spec.previous.values) {
                previousSet = {
                    label: spec.previous.label || 'Vorige periode',
                    data: spec.previous.values,
                    type: 'line',
                    borderColor: '#c9d1d8',
                    backgroundColor: '#c9d1d8',
                    borderWidth: 2,
                    borderDash: [4, 4],
                    pointRadius: 0,
                    pointHoverRadius: 0,
                    spanGaps: false,
                    tension: 0,
                    order: 8
                };
            }

            var narrow = RC.narrow();
            var yTick = spec.yTick ? function (v) { return spec.yTick(v); } : undefined;
            var scales = {
                x: {
                    stacked: !!spec.stacked,
                    grid: { display: false },
                    ticks: {
                        autoSkip: true, maxTicksLimit: narrow ? 6 : (spec.maxTicks || 12), maxRotation: 0,
                        callback: function (v, i2) { return xTick(spec, v, i2); }
                    },
                    title: spec.xTitle ? RC.axisTitle(spec.xTitle, spec.xShort) : undefined,
                    // Optional: the last date of the series always gets a label, so the axis visibly reaches today.
                    afterUpdate: spec.xLastTick ? function (scale) {
                        var ticks = scale.ticks;
                        if (!ticks || !ticks.length) return;
                        var last = ticks[ticks.length - 1].value;
                        var end = (spec.labels || []).length - 1;
                        if (last === end) return;
                        var step = ticks.length > 1 ? ticks[1].value - ticks[0].value : 0;
                        if (step && end - last < step * 0.6) ticks.pop();
                        ticks.push({ value: end, label: xTick(spec, end, ticks.length) });
                    } : undefined
                },
                y: {
                    stacked: !!spec.stacked,
                    reverse: !!spec.yReverse,
                    beginAtZero: spec.yBeginAtZero !== false,
                    min: spec.yMin == null ? undefined : spec.yMin,
                    max: spec.yMax == null ? undefined : spec.yMax,
                    grace: spec.grace || undefined,
                    title: spec.yTitle ? RC.axisTitle(spec.yTitle, spec.yShort) : undefined,
                    ticks: yTick ? { callback: yTick, stepSize: spec.yStep } : {
                        stepSize: spec.yStep,
                        callback: function (v, i, ticks) {
                            var d = tickDecimals(ticks);
                            return d == null ? RC.num(v) : RC.numFixed(v, d);
                        }
                    }
                }
            };
            spec.series.forEach(function (s) {
                if (s.axis !== 'y2' || scales.y2) return;
                scales.y2 = {
                    position: 'right',
                    beginAtZero: true,
                    max: spec.y2Max == null ? undefined : spec.y2Max,
                    grid: { drawOnChartArea: false },
                    title: spec.y2Title ? RC.axisTitle(spec.y2Title, spec.y2Short) : undefined,
                    ticks: spec.y2Tick ? { callback: function (v) { return spec.y2Tick(v); } } : {
                        stepSize: spec.y2Step,
                        callback: function (v, i, ticks) {
                            var d = tickDecimals(ticks);
                            return d == null ? RC.num(v) : RC.numFixed(v, d);
                        }
                    }
                };
            });
            if (pointsMode && spec.xType === 'linear') {
                scales.x = {
                    type: 'linear',
                    grid: { display: false },
                    ticks: {
                        autoSkip: true, maxTicksLimit: narrow ? 5 : 9,
                        callback: spec.xTick ? function (v) { return spec.xTick(v); } : function (v) { return RC.monthYear(new Date(v).toISOString().slice(0, 10)); }
                    },
                    title: spec.xTitle ? RC.axisTitle(spec.xTitle, spec.xShort) : undefined
                };
            }

            var chart = new window.Chart(canvas, {
                type: spec.type || 'line',
                data: { labels: spec.labels, datasets: datasets },
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    parsing: pointsMode ? false : true,
                    interaction: { mode: spec.pointTooltip ? 'nearest' : 'index', intersect: false },
                    onClick: function (evt) { clickHandler(spec, chart, evt); },
                    onHover: function (evt, els) {
                        if (evt.native && evt.native.target) evt.native.target.style.cursor = els && els.length ? 'pointer' : 'default';
                    },
                    scales: scales,
                    layout: spec.xLastTick ? { padding: { right: 22 } } : undefined,
                    plugins: {
                        legend: {
                            display: spec.legend !== false && datasets.length > 1,
                            position: narrow ? 'bottom' : 'top',
                            labels: { filter: function (item) { return !/^(band-laag|low)$/.test(item.text); } }
                        },
                        tooltip: {
                            mode: spec.pointTooltip ? 'nearest' : 'index',
                            intersect: false,
                            filter: function (item) {
                                if (/^(band-laag|low)$/.test(item.dataset.label)) return false;
                                if (item.dataset.rcBand) return spec.showBandInTooltip === true;
                                return item.raw != null || !!(item.dataset.rcSeries && item.dataset.rcSeries.nullText);
                            },
                            callbacks: {
                                title: function (items) {
                                    if (!items.length) return '';
                                    var raw = items[0].raw;
                                    return titleOf(spec, items[0].dataIndex, raw);
                                },
                                afterTitle: function (items) {
                                    if (!items.length) return '';
                                    return nameOf(spec, items[0].dataIndex, items[0].raw);
                                },
                                label: function (item) {
                                    var raw = item.raw;
                                    var series = item.dataset.rcSeries || {};
                                    if (raw == null) return series.nullText ? (series.label ? series.label + ': ' : '') + series.nullText : null;
                                    var value = raw && typeof raw === 'object' ? raw.y : raw;
                                    var base = series.label ? series.label + ': ' : '';
                                    if (series.estimate) base += '(schatting) ';
                                    return base + valueText(spec, series, value, raw, item.dataIndex);
                                },
                                afterBody: function (items) {
                                    if (!items.length || !spec.note) return '';
                                    return spec.note(items[0].dataIndex, items[0].raw) || '';
                                }
                            }
                        }
                    }
                },
                plugins: [{
                    id: 'rcSpec',
                    beforeInit: function (c) { c.$rcSpec = spec; }
                }]
            });
            handle.chart = chart;
            if (box) box.classList.remove('is-pending');

            // One switch: the same length before this period, as a grey line behind the current one.
            if (previousSet) {
                var toggle = canvas.id ? document.querySelector('[data-rc-compare="' + canvas.id + '"]') : null;
                if (toggle) {
                    toggle.addEventListener('change', function () {
                        var at = chart.data.datasets.indexOf(previousSet);
                        if (toggle.checked && at < 0) chart.data.datasets.push(previousSet);
                        if (!toggle.checked && at >= 0) chart.data.datasets.splice(at, 1);
                        chart.update('none');
                    });
                    if (toggle.checked) chart.data.datasets.push(previousSet);
                    chart.update('none');
                }
            }
        }

        // Only draw what is visible (a ten-chart page must not build ten charts on load). A chart that is
        // already on screen is built at once; the observer handles charts below the fold or in a closed section.
        function visibleNow() {
            var r = canvas.getBoundingClientRect();
            if (!r.width || !r.height) return false;
            var h = window.innerHeight || document.documentElement.clientHeight || 0;
            return r.bottom >= -240 && r.top <= h + 240;
        }
        canvas.__rcHandle = handle;
        if ('IntersectionObserver' in window && spec.immediate !== true && !visibleNow()) {
            handle.observer = new IntersectionObserver(function (entries) {
                for (var i = 0; i < entries.length; i++) {
                    if (entries[i].isIntersecting) { create(); return; }
                }
            }, { rootMargin: '240px 0px' });
            handle.observer.observe(canvas);
        } else {
            create();
        }
        return handle;
    };

    /** The period list of a week or month, for a chart that has no run to open. */
    RC.periodUrl = function (from, till, type) { return RC.rangeUrl(from, till, type); };

    /* ---------- period changes without a full reload (improvement plan 3.7) ---------- */

    /**
     * Turns a period filter form into a small JSON fetch: the page passes its own `apply(json)` which rebuilds the
     * charts, and the URL is updated with pushState so sharing and the back button keep working. On popstate the
     * previous URL is fetched and redrawn. If the fetch fails the browser navigates normally, so the page never breaks.
     *
     * options: { form, dataUrl, apply(json), ignoreSubmit(event) }
     */
    RC.bindPeriod = function (options) {
        options = options || {};
        var form = typeof options.form === 'string' ? document.querySelector(options.form) : options.form;
        if (!form || !window.fetch || !window.history || !window.history.pushState) return;
        var dataUrl = options.dataUrl || form.getAttribute('action');
        var pageUrl = form.getAttribute('action') || window.location.pathname;
        var initialSelect = form.querySelector('select[name="period"]');
        var initialPeriod = initialSelect ? initialSelect.value : null;

        function collect() {
            var params = new URLSearchParams();
            Array.prototype.forEach.call(form.elements, function (el) {
                if (!el.name || el.disabled || !el.getAttribute) return;
                if (el.type === 'submit' || el.type === 'button' || el.type === 'file') return;
                if ((el.type === 'checkbox' || el.type === 'radio') && !el.checked) return;
                var value = el.value == null ? '' : el.value;
                if (value === '' && (el.name === 'from' || el.name === 'till')) return;
                params.set(el.name, value);
            });
            return params.toString();
        }

        function fetchJson(query) {
            var full = new URLSearchParams(query || '');
            if (options.extra) Object.keys(options.extra).forEach(function (k) { full.set(k, options.extra[k]); });
            var qs = full.toString();
            var sep = dataUrl.indexOf('?') >= 0 ? '&' : '?';
            var url = dataUrl + (qs ? sep + qs : '');
            return fetch(url, { headers: { 'Accept': 'application/json' }, credentials: 'same-origin' })
                .then(function (r) {
                    if (!r.ok) throw new Error('http ' + r.status);
                    return r.json();
                });
        }

        function run(query, push) {
            form.setAttribute('aria-busy', 'true');
            fetchJson(query).then(function (json) {
                options.apply(json, query);
                form.removeAttribute('aria-busy');
                if (!push) return;
                var target = new URL(pageUrl + (query ? '?' + query : ''), window.location.href);
                if (target.pathname + target.search !== window.location.pathname + window.location.search) {
                    window.history.pushState({ rcPeriod: true }, '', target.pathname + target.search + target.hash);
                }
            }).catch(function () {
                form.removeAttribute('aria-busy');
                window.location.href = pageUrl + (query ? '?' + query : '');
            });
        }

        function syncForm(params) {
            var select = form.querySelector('select[name="period"]');
            if (select) {
                var value = params.get('period') || initialPeriod;
                if (value) select.value = value;
                var targetId = select.getAttribute('data-custom-target');
                var target = targetId ? document.getElementById(targetId) : null;
                if (target) target.classList.toggle('is-hidden', select.value !== 'custom');
            }
            var from = form.querySelector('input[name="from"]');
            if (from) from.value = params.get('from') || '';
            var till = form.querySelector('input[name="till"]');
            if (till) till.value = params.get('till') || '';
        }

        form.addEventListener('submit', function (event) {
            if (options.ignoreSubmit && options.ignoreSubmit(event)) return;
            event.preventDefault();
            run(collect(), true);
        });

        window.addEventListener('popstate', function () {
            var query = window.location.search.replace(/^\?/, '');
            syncForm(new URLSearchParams(query));
            run(query, false);
        });
    };
})();
