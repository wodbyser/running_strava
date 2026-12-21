/* =========================================================================
   rc.js — shared frontend building blocks (improvement plan 3.7)

   window.RC: chart defaults, theme translation, number/date/click helpers and the shared
   UI behaviour that used to live inline in layout.html (profile menu, theme choice, tables,
   help popovers, date inputs, filters, loading overlay, Garmin progress poll).
   Loaded once with `defer`, cached by the browser.
   ========================================================================= */
        /* Shared chart defaults: labelled axes, readable ticks, series told apart by shape and dash, not colour only.
           Chart configs use the light palette below; RC.themeChart() maps it onto the active theme (also after a switch). */
        window.RC = {
            ink: '#15202b', muted: '#5b6875', line: '#e1e6ea', accent: '#0e6655',
            s1: '#15202b', s2: '#c2410c',
            palette: {},
            charts: [],
            isDark: function () { return document.documentElement.getAttribute('data-theme') === 'dark'; },
            css: function (name, fallback) {
                var v = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
                return v || fallback;
            },
            refreshPalette: function () {
                var names = ['--s-ink', '--ink-2', '--muted', '--line', '--s-light', '--line-strong', '--accent',
                    '--s-blue', '--s-green', '--ok-line', '--s-amber', '--warn-line', '--s-orange', '--bad',
                    '--s-violet', '--s-violet-ink', '--s-sage', '--accent-line', '--surface'];
                names.forEach(function (n) { RC.palette[n] = RC.css(n, ''); });
            },
            mapColor: function (value, dark) {
                if (!dark || typeof value !== 'string') return value;
                var p = RC.palette;
                var map = {
                    '#15202b': p['--s-ink'], '#33414e': p['--ink-2'], '#5b6875': p['--muted'],
                    '#e1e6ea': p['--line'], '#e2e7eb': p['--line'], '#c9d1d8': p['--s-light'],
                    '#c8d1d8': p['--line-strong'], '#d5dde0': p['--line-strong'],
                    '#0e6655': p['--accent'], '#2f6db0': p['--s-blue'], '#26764a': p['--s-green'],
                    '#2f8f5b': p['--ok-line'], '#8a6500': p['--s-amber'], '#d99a1c': p['--warn-line'],
                    '#c2410c': p['--s-orange'], '#a8261b': p['--bad'], '#8a5cc2': p['--s-violet'],
                    '#5b2f86': p['--s-violet-ink'], '#8aa6a0': p['--s-sage'], '#7fc8b8': p['--accent-line'],
                    '#7a1d10': p['--bad-line'], '#d98a1c': p['--warn-line'],
                    '#ffffff': p['--surface'], '#fff': p['--surface'],
                    'rgba(21,32,43,0.22)': 'rgba(231,237,242,0.14)',
                    'rgba(194,65,12,0.22)': 'rgba(240,138,93,0.16)',
                    'rgba(194,65,12,0.6)': 'rgba(240,138,93,0.55)',
                    'rgba(47,143,91,0.14)': 'rgba(102,209,149,0.14)',
                    'rgba(47,143,91,0.12)': 'rgba(102,209,149,0.12)',
                    'rgba(47,143,91,0.5)': 'rgba(102,209,149,0.55)',
                    'rgba(138,166,160,0.55)': 'rgba(143,179,171,0.5)',
                    '#c9d1d855': 'rgba(60,75,88,0.33)'
                };
                /* A translucent series colour stays translucent; only its base colour moves to the dark palette. */
                var parts = /^rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)$/.exec(value);
                if (parts) {
                    var base = '#' + [parts[1], parts[2], parts[3]].map(function (n) {
                        return ('0' + parseInt(n, 10).toString(16)).slice(-2);
                    }).join('');
                    var mapped = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(map[base] || '');
                    if (!mapped) return value;
                    var alpha = parts[4] == null ? '1' : parts[4];
                    return 'rgba(' + parseInt(mapped[1], 16) + ',' + parseInt(mapped[2], 16) + ',' + parseInt(mapped[3], 16) + ',' + alpha + ')';
                }
                return map[value.toLowerCase()] || value;
            },
            mapValue: function (value, dark) {
                if (!dark) return value;
                if (typeof value === 'string') return RC.mapColor(value, true);
                if (Array.isArray(value)) return value.map(function (v) { return RC.mapValue(v, true); });
                return value;
            },
            /* Chart.js resolves default colours at creation, so a chart built in dark mode starts
               with dark defaults. Translate those back to the light baseline once, so a switch back
               is exact instead of staying dark. */
            lightValue: function (value) {
                if (typeof value !== 'string') return value;
                var names = {
                    '--s-ink': '#15202b', '--ink-2': '#33414e', '--muted': '#5b6875', '--line': '#e2e7eb',
                    '--line-strong': '#c8d1d8', '--surface': '#ffffff', '--s-light': '#c9d1d8',
                    '--accent': '#0e6655', '--s-blue': '#2f6db0', '--s-green': '#26764a', '--ok-line': '#2f8f5b',
                    '--s-amber': '#8a6500', '--warn-line': '#d99a1c', '--s-orange': '#c2410c', '--bad': '#a8261b',
                    '--s-violet': '#8a5cc2', '--s-violet-ink': '#5b2f86', '--s-sage': '#8aa6a0', '--accent-line': '#7fc8b8'
                };
                var v = value.toLowerCase();
                /* A translucent colour: put the light base back and keep the alpha (see mapColor). */
                var parts = /^rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)$/.exec(value);
                if (parts) {
                    var hex = '#' + [parts[1], parts[2], parts[3]].map(function (n) {
                        return ('0' + parseInt(n, 10).toString(16)).slice(-2);
                    }).join('');
                    for (var key in names) {
                        if (RC.palette[key] && RC.palette[key].toLowerCase() === hex) {
                            var base = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(names[key]);
                            var alpha = parts[4] == null ? '1' : parts[4];
                            return 'rgba(' + parseInt(base[1], 16) + ',' + parseInt(base[2], 16) + ',' + parseInt(base[3], 16) + ',' + alpha + ')';
                        }
                    }
                    return value;
                }
                for (var name in names) {
                    if (RC.palette[name] && RC.palette[name].toLowerCase() === v) return names[name];
                }
                return value;
            },
            themeChart: function (chart) {
                var dark = RC.isDark();
                var options = chart.options || {};
                var plugins = options.plugins || {};
                if (plugins.legend && plugins.legend.labels) plugins.legend.labels.color = RC.css('--ink-2', '#33414e');
                if (plugins.title) plugins.title.color = RC.css('--ink', '#15202b');
                var scales = options.scales || {};
                /* Chart.js rebuilds scale option objects on update(), so the light baseline lives on
                   the chart itself, not on the scale. */
                chart.__rcScale = chart.__rcScale || {};
                Object.keys(scales).forEach(function (key) {
                    var scale = scales[key];
                    if (!scale) return;
                    if (scale.ticks) scale.ticks.color = RC.css('--muted', '#5b6875');
                    if (scale.title) scale.title.color = RC.css('--ink-2', '#33414e');
                    var store = chart.__rcScale[key] = chart.__rcScale[key] || {};
                    /* Grid lines: keep the light value once, so switching back is exact. A function
                       (a highlighted zero line) reads the CSS variables itself and is left alone. */
                    if (scale.grid && scale.grid.display !== false && typeof scale.grid.color !== 'function') {
                        if (!store.grid) store.grid = RC.lightValue(typeof scale.grid.color === 'string' ? scale.grid.color : null) || RC.line;
                        scale.grid.color = RC.mapValue(store.grid, dark);
                    }
                    if (scale.border && typeof scale.border.color !== 'function') {
                        if (!store.border) store.border = RC.lightValue(typeof scale.border.color === 'string' ? scale.border.color : null) || RC.line;
                        scale.border.color = RC.mapValue(store.border, dark);
                    }
                });
                var datasets = (chart.data && chart.data.datasets) || [];
                datasets.forEach(function (dataset) {
                    dataset.__rcOrig = dataset.__rcOrig || {};
                    ['backgroundColor', 'borderColor', 'pointBackgroundColor', 'pointBorderColor',
                        'pointHoverBackgroundColor', 'pointHoverBorderColor', 'hoverBackgroundColor', 'hoverBorderColor']
                        .forEach(function (key) {
                            if (!(key in dataset)) return;
                            if (!(key in dataset.__rcOrig)) dataset.__rcOrig[key] = dataset[key];
                            dataset[key] = RC.mapValue(dataset.__rcOrig[key], dark);
                        });
                });
            },
            retheme: function () {
                RC.refreshPalette();
                if (!window.Chart) return;
                var dark = RC.isDark();
                Chart.defaults.color = RC.css('--muted', '#5b6875');
                Chart.defaults.borderColor = RC.css('--line', '#e1e6ea');
                Chart.defaults.plugins.tooltip.backgroundColor = dark ? 'rgba(20,31,41,0.97)' : 'rgba(16,27,36,0.94)';
                Chart.defaults.plugins.tooltip.borderColor = dark ? 'rgba(255,255,255,0.12)' : 'transparent';
                Chart.defaults.plugins.tooltip.borderWidth = dark ? 1 : 0;
                RC.charts.forEach(function (chart) {
                    try {
                        RC.themeChart(chart);
                        chart.update('none');
                    } catch (e) {
                        /* one broken chart must not stop the rest */
                    }
                });
            },
            axisTitle: function (text, short) {
                var narrow = window.matchMedia('(max-width: 640px)').matches;
                return { display: !narrow || !!short, text: narrow && short ? short : text, color: RC.css('--ink-2', '#33414e'), font: { size: 12, weight: '600' } };
            },
            narrow: function () { return window.matchMedia('(max-width: 640px)').matches; },
            /* Dutch dates all come from /js/dates.js (RCDate): one formatter, always a four-digit year. */
            fullDate: function (iso) { return RCDate.format(iso, 'day'); },
            monthYear: function (iso) { return RCDate.format(iso, 'monthYear'); },
            monthLong: function (iso) { return RCDate.format(iso, 'monthLong'); },
            addDays: function (iso, n) {
                var d = new Date(iso + 'T12:00:00'); d.setDate(d.getDate() + n);
                return d.toISOString().split('T')[0];
            },
            /* Link targets for clicking a chart point: the trainings that belong to it. */
            rangeUrl: function (from, till, type) {
                return '/activities?period=custom&from=' + from + '&till=' + till + '&type=' + (type || 'all');
            },
            monthUrl: function (ym, type) {
                var p = ym.split('-'), last = new Date(Number(p[0]), Number(p[1]), 0).getDate();
                return RC.rangeUrl(ym + '-01', ym + '-' + String(last).padStart(2, '0'), type);
            },
            idsUrl: function (ids, label) {
                return ids && ids.length ? '/activities?ids=' + ids.join(',') + '&label=' + encodeURIComponent(label || '') : null;
            },
            /* Chart options that make points/bars clickable. urlFor(index, datasetIndex) returns a URL or null. */
            link: function (urlFor, opts) {
                var intersect = !!(opts && opts.intersect);
                function hit(chart, e) {
                    var els = chart.getElementsAtEventForMode(e, 'nearest', { intersect: intersect, axis: 'x' }, false);
                    return els.length ? urlFor(els[0].index, els[0].datasetIndex) : null;
                }
                return {
                    onHover: function (e, els) { e.native.target.style.cursor = hit(this, e) ? 'pointer' : 'default'; },
                    onClick: function (e) { var u = hit(this, e); if (u) window.location.href = u; }
                };
            }
        };
        RC.refreshPalette();
        if (window.Chart) {
            Chart.defaults.font.family = "'Barlow', -apple-system, 'Segoe UI', Roboto, sans-serif";
            Chart.defaults.font.size = 12;
            Chart.defaults.color = RC.css('--muted', '#5b6875');
            Chart.defaults.borderColor = RC.css('--line', '#e1e6ea');
            /* Every chart is themed at creation and again when the user switches theme. */
            Chart.register({
                id: 'rcTheme',
                beforeInit: function (chart) {
                    RC.charts.push(chart);
                    RC.themeChart(chart);
                }
            });
            window.addEventListener('rc-themechange', function () { RC.retheme(); });
            Chart.defaults.plugins.legend.labels.usePointStyle = true;
            Chart.defaults.plugins.legend.labels.boxHeight = 8;
            Chart.defaults.plugins.legend.labels.padding = 14;
            Chart.defaults.plugins.tooltip.backgroundColor = 'rgba(16, 27, 36, 0.94)';
            Chart.defaults.plugins.tooltip.padding = { x: 12, y: 10 };
            Chart.defaults.plugins.tooltip.cornerRadius = 8;
            Chart.defaults.plugins.tooltip.caretSize = 5;
            Chart.defaults.plugins.tooltip.boxPadding = 4;
            Chart.defaults.plugins.tooltip.usePointStyle = true;
            Chart.defaults.plugins.tooltip.titleFont = { weight: '600', size: 13 };
            Chart.defaults.plugins.tooltip.titleMarginBottom = 6;
            Chart.defaults.animation = window.matchMedia('(prefers-reduced-motion: reduce)').matches ? false : Chart.defaults.animation;
        }

/* ---------- shared UI behaviour (one cached file, every page) ---------- */
    (function () {
        // Profile menu: one popover, closed by a click outside or Escape (improvement plan 3.2).
        var profileMenu = document.querySelector('details.profile-menu');
        if (profileMenu) {
            document.addEventListener('click', function (e) {
                if (profileMenu.open && !profileMenu.contains(e.target)) profileMenu.open = false;
            });
            document.addEventListener('keydown', function (e) {
                if (e.key !== 'Escape' || !profileMenu.open) return;
                profileMenu.open = false;
                profileMenu.querySelector('summary').focus();
            });
            profileMenu.addEventListener('toggle', function () {
                var open = profileMenu.open;
                profileMenu.querySelectorAll('a').forEach(function (a) { a.tabIndex = open ? 0 : -1; });
            });
            profileMenu.querySelectorAll('a').forEach(function (a) { a.tabIndex = -1; });
        }
        // Theme choice in the profile menu: light, dark or follow the system.
        document.querySelectorAll('[data-theme-choice]').forEach(function (button) {
            button.addEventListener('click', function () {
                var choice = button.getAttribute('data-theme-choice');
                if (choice === 'system') RCTheme.followSystem();
                else RCTheme.apply(choice);
                markThemeChoice();
            });
        });
        function markThemeChoice() {
            var chosen = RCTheme.choice();
            document.querySelectorAll('[data-theme-choice]').forEach(function (b) {
                var on = b.getAttribute('data-theme-choice') === chosen;
                b.classList.toggle('is-active', on);
                b.setAttribute('aria-pressed', on ? 'true' : 'false');
            });
        }
        markThemeChoice();
        // Close the "Meer opties" popover when clicking outside it
        document.addEventListener('click', function (e) {
            document.querySelectorAll('details.sync-more[open]').forEach(function (d) { if (!d.contains(e.target)) d.open = false; });
        });
        document.addEventListener('keydown', function (e) {
            if (e.key !== 'Escape') return;
            document.querySelectorAll('details.sync-more[open]').forEach(function (d) { d.open = false; d.querySelector('summary').focus(); });
        });

        document.querySelectorAll('.flash-close').forEach(function (b) {
            b.addEventListener('click', function () { b.closest('.flash-wrap').remove(); });
        });

        // Long tables: <div class="table-wrap" data-paginate="50"> gets a page-size picker and previous/next buttons
        // (the value is the default page size, 10 when empty). Page and size survive a visit to a row and back.
        document.querySelectorAll('.table-wrap[data-paginate]').forEach(function (wrap, w) {
            var body = wrap.querySelector('tbody');
            if (!body) return;
            var rows = Array.prototype.slice.call(body.rows).filter(function (r) { return !r.classList.contains('table-empty'); });
            var base = parseInt(wrap.getAttribute('data-paginate'), 10) || 10;
            var sizes = [10, 20, 50, 100].filter(function (n) { return n >= Math.min(base, 20); });
            if (rows.length <= base) return;
            var key = 'pager:' + location.pathname + location.search + ':' + w;
            var size = base, page = 0;
            var navType = (performance.getEntriesByType && performance.getEntriesByType('navigation')[0] || {}).type;
            try {
                var saved = navType === 'back_forward' || navType === 'reload' ? JSON.parse(sessionStorage.getItem(key) || 'null') : null;
                if (saved && sizes.indexOf(saved.size) >= 0) { size = saved.size; page = saved.page || 0; }
            } catch (e) {}
            var bar = document.createElement('nav');
            bar.className = 'pager';
            bar.setAttribute('aria-label', 'Pagina\'s');
            var info = document.createElement('span');
            info.className = 'pager-info';
            info.setAttribute('aria-live', 'polite');
            var sel = document.createElement('select');
            sel.setAttribute('aria-label', 'Rijen per pagina');
            sizes.forEach(function (n) {
                var o = document.createElement('option');
                o.value = n; o.textContent = n + ' per pagina';
                sel.appendChild(o);
            });
            sel.value = String(size);
            var nav = document.createElement('span');
            nav.className = 'pager-nav';
            var prev = document.createElement('button');
            prev.type = 'button'; prev.className = 'btn btn-secondary btn-sm'; prev.textContent = '‹ Vorige';
            var next = document.createElement('button');
            next.type = 'button'; next.className = 'btn btn-secondary btn-sm'; next.textContent = 'Volgende ›';
            nav.append(prev, next);
            bar.append(info, sel, nav);
            var after = wrap.nextElementSibling && wrap.nextElementSibling.classList.contains('scroll-hint') ? wrap.nextElementSibling : wrap;
            after.insertAdjacentElement('afterend', bar);
            function render() {
                var pages = Math.ceil(rows.length / size);
                page = Math.max(0, Math.min(page, pages - 1));
                rows.forEach(function (r, i) { r.hidden = i < page * size || i >= (page + 1) * size; });
                info.textContent = (page * size + 1) + '–' + Math.min(rows.length, (page + 1) * size) + ' van ' + rows.length;
                prev.disabled = page === 0;
                next.disabled = page >= pages - 1;
                try { sessionStorage.setItem(key, JSON.stringify({ size: size, page: page })); } catch (e) {}
            }
            // After paging from the bottom of a long list, start reading at the top of the new page.
            function turn(delta) {
                page += delta; render();
                var top = wrap.getBoundingClientRect().top;
                if (top < 0) wrap.scrollIntoView({ block: 'start' });
            }
            sel.addEventListener('change', function () { size = parseInt(sel.value, 10); page = 0; render(); });
            prev.addEventListener('click', function () { turn(-1); });
            next.addEventListener('click', function () { turn(1); });
            render();
        });

        // Clickable rows: <tr data-href> opens its page, except when the click is on a link, button, checkbox or label
        // inside it. The row also keeps a real link (usually its name), so keyboard and screen readers lose nothing.
        document.querySelectorAll('tr[data-href]').forEach(function (row) {
            row.addEventListener('click', function (e) {
                if (e.target.closest('a, button, input, label, select, summary, details')) return;
                if (window.getSelection && String(window.getSelection()).length) return;
                var url = row.getAttribute('data-href');
                if (e.ctrlKey || e.metaKey || e.button === 1) window.open(url, '_blank'); else window.location.href = url;
            });
        });

        // Select all in a table header: <input type="checkbox" data-check-all="formId"> ticks every checkbox[name="ids"]
        // that belongs to that form (inside it or through the form attribute). Partial selections show the mixed state
        // and the form's [data-check-label] reports how many rows are selected.
        document.querySelectorAll('input[type="checkbox"][data-check-all]').forEach(function (master) {
            var form = document.getElementById(master.getAttribute('data-check-all'));
            if (!form) return;
            var boxes = Array.prototype.slice.call(document.querySelectorAll('input[type="checkbox"][name="ids"]'))
                .filter(function (b) { return b !== master && b.form === form; });
            var labels = Array.prototype.slice.call(form.querySelectorAll('[data-check-label]'));
            var idle = labels.map(function (l) { return l.textContent; });
            function sync() {
                var n = boxes.filter(function (b) { return b.checked; }).length;
                master.checked = boxes.length > 0 && n === boxes.length;
                master.indeterminate = n > 0 && n < boxes.length;
                labels.forEach(function (l, i) {
                    l.textContent = n === 0 ? idle[i] : n + ' van ' + boxes.length + ' geselecteerd';
                });
            }
            master.addEventListener('change', function () {
                boxes.forEach(function (b) { b.checked = master.checked; });
                sync();
            });
            boxes.forEach(function (b) { b.addEventListener('change', sync); });
            sync();
        });

        // Choosing runs to compare: <form data-pick="20"> with checkboxes name="ids" (and optional fixed hidden ids).
        // Keeps the count, blocks more than the maximum, enables the button from two runs on, and filters on [data-pick-search].
        document.querySelectorAll('form[data-pick]').forEach(function (form) {
            var max = parseInt(form.getAttribute('data-pick'), 10) || 20, min = 2;
            var boxes = Array.prototype.slice.call(form.querySelectorAll('input[type="checkbox"][name="ids"]'));
            var fixed = form.querySelectorAll('input[type="hidden"][name="ids"]').length;
            var dock = form.querySelector('[data-pick-dock]');
            var meter = form.querySelector('[data-pick-meter]');
            if (meter) {
                if (max > 10) meter.classList.add('is-many');
                for (var i = 0; i < max; i++) meter.appendChild(document.createElement('i'));
            }
            function sync() {
                var n = fixed + boxes.filter(function (b) { return b.checked; }).length;
                boxes.forEach(function (b) { b.disabled = !b.checked && n >= max; });
                var text = n < min ? (n === 0 ? 'Kies minstens 2 trainingen' : 'Kies er nog ' + (min - n))
                    : n + ' gekozen' + (n >= max ? ' · maximum bereikt' : ' · nog ' + (max - n) + ' mogelijk');
                form.querySelectorAll('[data-pick-count]').forEach(function (c) { c.textContent = text; });
                form.querySelectorAll('[data-pick-submit]').forEach(function (s) { s.disabled = n < min; });
                if (meter) Array.prototype.forEach.call(meter.children, function (s, i) {
                    s.className = i < n ? 'is-on' : (i < min ? 'is-need' : '');
                });
                if (dock) { dock.hidden = n - fixed < 1; dock.classList.toggle('is-ready', n >= min); }
            }
            boxes.forEach(function (b) { b.addEventListener('change', sync); });
            form.querySelectorAll('[data-pick-clear]').forEach(function (c) {
                c.addEventListener('click', function () { boxes.forEach(function (b) { b.checked = false; }); sync(); });
            });
            // Filters: search text, date range, kind of session, kind of run and interval type. A ticked run always stays visible,
            // so a choice is never lost or hidden by a filter.
            var search = form.querySelector('[data-pick-search]');
            var filters = Array.prototype.slice.call(form.querySelectorAll('[data-pick-filter]'));
            var rows = Array.prototype.slice.call(form.querySelectorAll('[data-search]'));
            var empty = form.querySelector('[data-pick-empty], [data-cmp-empty]');
            var shownLabel = form.querySelector('[data-pick-shown]');
            var reset = form.querySelector('[data-pick-reset]');
            function value(key) {
                var el = filters.filter(function (f) { return f.getAttribute('data-pick-filter') === key; })[0];
                return el ? el.value : '';
            }
            function applyFilters() {
                if (!rows.length) return;
                var q = search ? search.value.trim().toLowerCase() : '';
                var from = value('from'), till = value('till'), kind = value('kind'), sport = value('sport'), interval = value('interval');
                var minKm = parseFloat(value('minKm')), maxKm = parseFloat(value('maxKm'));
                var active = !!(q || from || till || kind || sport || interval || value('minKm') || value('maxKm')), shown = 0, matching = 0;
                rows.forEach(function (li) {
                    var d = li.getAttribute('data-date') || '';
                    var km = parseFloat(li.getAttribute('data-km'));
                    var hit = (!q || li.getAttribute('data-search').indexOf(q) >= 0)
                        && (!from || d >= from) && (!till || d <= till)
                        && (!kind || li.getAttribute('data-kind') === kind)
                        && (!sport || li.getAttribute('data-sport') === sport)
                        && (!interval || li.getAttribute('data-interval') === interval)
                        && (isNaN(minKm) || (!isNaN(km) && km >= minKm))
                        && (isNaN(maxKm) || (!isNaN(km) && km <= maxKm));
                    if (hit) matching++;
                    // A ticked run (or the reference row on the detail page) is never hidden by a filter.
                    var visible = hit || !!li.querySelector('input:checked') || li.classList.contains('row-highlight');
                    li.hidden = !visible;
                    if (visible) shown++;
                });
                if (empty) empty.hidden = matching > 0;
                if (shownLabel) {
                    var noun = form.getAttribute('data-pick-noun') || 'trainingen';
                    shownLabel.textContent = active ? matching + ' van ' + rows.length + ' ' + noun : rows.length + ' ' + noun;
                }
                if (reset) reset.hidden = !active;
            }
            if (search) {
                search.addEventListener('input', applyFilters);
                // Enter in the search box must not submit a half-made choice.
                search.addEventListener('keydown', function (e) { if (e.key === 'Enter') e.preventDefault(); });
            }
            filters.forEach(function (f) { f.addEventListener('change', applyFilters); f.addEventListener('input', applyFilters); });
            if (reset) reset.addEventListener('click', function () {
                if (search) search.value = '';
                filters.forEach(function (f) { f.value = ''; f.dispatchEvent(new Event('input')); });
                applyFilters();
            });
            applyFilters();
            sync();
            // Back/forward restores ticked boxes and filters without a change event.
            window.addEventListener('pageshow', function () { sync(); applyFilters(); });
        });

        // A table wider than the screen scrolls sideways. Say so instead of leaving columns silently cut off,
        // and keep the swipe inside the table so it cannot trigger the browser's back gesture.
        // Wide tables usually sit folded away in a <details>, so watch the wrapper instead of the window:
        // a ResizeObserver also fires the moment a folded table gets a size.
        document.querySelectorAll('.table-wrap').forEach(function (wrap) {
            if (wrap.classList.contains('table-stack')) return;
            var hint = document.createElement('p');
            hint.className = 'scroll-hint';
            hint.textContent = 'Veeg opzij om alle kolommen te zien.';
            wrap.insertAdjacentElement('afterend', hint);
            function sync() {
                wrap.classList.toggle('is-scrollable', wrap.scrollWidth > wrap.clientWidth + 4);
            }
            sync();
            if (window.ResizeObserver) {
                new ResizeObserver(sync).observe(wrap);
            } else {
                var folded = wrap.closest('details');
                if (folded) folded.addEventListener('toggle', sync);
                window.addEventListener('resize', sync);
            }
        });

        // Help popovers ("?"): one open at a time, panel placed next to its button and kept inside the viewport.
        function closeHelps(except) {
            document.querySelectorAll('details.help[open]').forEach(function (d) { if (d !== except) d.open = false; });
        }
        document.querySelectorAll('details.help').forEach(function (d) {
            d.addEventListener('toggle', function () {
                if (!d.open) return;
                closeHelps(d);
                var panel = d.querySelector('.help-panel');
                var r = d.querySelector('summary').getBoundingClientRect();
                var w = panel.offsetWidth, h = panel.offsetHeight;
                var left = Math.min(Math.max(8, r.left - 12), window.innerWidth - w - 8);
                var top = r.bottom + 8;
                if (top + h > window.innerHeight - 8) top = Math.max(8, r.top - h - 8);
                panel.style.left = left + 'px';
                panel.style.top = top + 'px';
            });
        });
        document.addEventListener('click', function (e) {
            document.querySelectorAll('details.help[open]').forEach(function (d) { if (!d.contains(e.target)) d.open = false; });
        });
        document.addEventListener('keydown', function (e) {
            if (e.key !== 'Escape') return;
            document.querySelectorAll('details.help[open]').forEach(function (d) { d.open = false; d.querySelector('summary').focus(); });
        });
        window.addEventListener('scroll', function () { closeHelps(null); }, true);
        window.addEventListener('resize', function () { closeHelps(null); });

        // Native date inputs display in the browser's locale (often mm/dd/yyyy). Show a dd/mm/yyyy text
        // field instead; the original input stays (visually hidden) and still submits ISO yyyy-mm-dd.
        function isoToNl(iso) {
            var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso || '');
            return m ? m[3] + '/' + m[2] + '/' + m[1] : '';
        }
        function nlToIso(text) {
            var m = /^\s*(\d{1,2})[\/.\-](\d{1,2})[\/.\-](\d{4})\s*$/.exec(text || '');
            if (!m) return null;
            var d = +m[1], mo = +m[2], y = +m[3], dt = new Date(y, mo - 1, d);
            if (dt.getFullYear() !== y || dt.getMonth() !== mo - 1 || dt.getDate() !== d) return null;
            return y + '-' + String(mo).padStart(2, '0') + '-' + String(d).padStart(2, '0');
        }
        document.querySelectorAll('input[type="date"]').forEach(function (iso) {
            var wrap = document.createElement('span');
            wrap.className = 'date-field';
            var text = document.createElement('input');
            text.type = 'text';
            text.inputMode = 'numeric';
            text.placeholder = 'dd/mm/jjjj';
            text.autocomplete = 'off';
            text.value = isoToNl(iso.value);
            if (iso.id) { text.id = iso.id; iso.id = iso.id + 'Iso'; }
            if (iso.getAttribute('aria-label')) text.setAttribute('aria-label', iso.getAttribute('aria-label'));
            if (iso.required) text.required = true;
            var btn = document.createElement('button');
            btn.type = 'button';
            btn.className = 'date-pick';
            btn.setAttribute('aria-label', 'Kies datum in kalender');
            btn.innerHTML = '<svg viewBox="0 0 20 20" aria-hidden="true" focusable="false"><rect x="2.75" y="4.25" width="14.5" height="13" rx="2.25"/><path d="M2.75 8h14.5"/><path d="M6.75 2.5v3.5"/><path d="M13.25 2.5v3.5"/></svg>';
            iso.parentNode.insertBefore(wrap, iso);
            wrap.appendChild(text);
            wrap.appendChild(btn);
            wrap.appendChild(iso);
            iso.tabIndex = -1;
            iso.setAttribute('aria-hidden', 'true');
            iso.classList.add('date-native');
            text.addEventListener('change', function () {
                if (text.value.trim() === '') { iso.value = ''; text.setCustomValidity(''); }
                else {
                    var v = nlToIso(text.value);
                    if (!v) { text.setCustomValidity('Gebruik het formaat dd/mm/jjjj'); text.reportValidity(); return; }
                    text.setCustomValidity('');
                    iso.value = v;
                    text.value = isoToNl(v);
                }
                iso.dispatchEvent(new Event('change'));
            });
            iso.addEventListener('input', function () { text.value = isoToNl(iso.value); text.setCustomValidity(''); });
            iso.addEventListener('change', function () { text.value = isoToNl(iso.value); });
            btn.addEventListener('click', function () {
                if (iso.showPicker) { try { iso.showPicker(); return; } catch (e) {} }
                text.focus();
            });
        });

        // Filters: data-autosubmit submits the owning form on change; data-custom-target shows the
        // matching date range only when "custom" is chosen.
        document.querySelectorAll('[data-custom-target]').forEach(function (sel) {
            var target = document.getElementById(sel.getAttribute('data-custom-target'));
            if (!target) return;
            sel.addEventListener('change', function () { target.classList.toggle('is-hidden', sel.value !== 'custom'); });
        });
        document.querySelectorAll('[data-autosubmit]').forEach(function (el) {
            el.addEventListener('change', function () {
                if (el.tagName === 'SELECT' && el.value === 'custom') return; // wait for dates
                if (el.form) el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit();
            });
        });

        // One training, three tabs (Overzicht · Analyse · Beoordeling): the sticky header reports its real height so
        // the sticky tab row always sits right under it (also with a long title), folded sections remember their
        // state and the reading position is kept when switching tabs.
        (function () {
            var head = document.querySelector('.run-head');
            if (head) {
                var setHead = function () {
                    var h = Math.round(head.getBoundingClientRect().height);
                    if (h > 0) document.documentElement.style.setProperty('--runhead-h', h + 'px');
                };
                setHead();
                if (window.ResizeObserver) new ResizeObserver(setHead).observe(head);
                window.addEventListener('resize', setHead);
                if (document.fonts && document.fonts.ready) document.fonts.ready.then(setHead);
            }
            document.querySelectorAll('details[data-remember]').forEach(function (d) {
                var key = 'rc-details:' + d.getAttribute('data-remember');
                try {
                    var saved = localStorage.getItem(key);
                    if (saved === '1') d.open = true; else if (saved === '0') d.open = false;
                } catch (e) {}
                d.addEventListener('toggle', function () {
                    try { localStorage.setItem(key, d.open ? '1' : '0'); } catch (e) {}
                });
            });
            var tabs = document.querySelectorAll('.run-tabs a');
            if (!tabs.length) return;
            var scrollKey = 'rc-run-tab-scroll';
            try {
                var last = JSON.parse(sessionStorage.getItem(scrollKey) || 'null');
                if (last && typeof last.y === 'number' && Date.now() - last.t < 8000) {
                    sessionStorage.removeItem(scrollKey);
                    var jump = function () { window.scrollTo(0, last.y); };
                    jump();
                    if (document.fonts && document.fonts.ready) document.fonts.ready.then(jump);
                }
            } catch (e) {}
            tabs.forEach(function (a) {
                a.addEventListener('click', function () {
                    try { sessionStorage.setItem(scrollKey, JSON.stringify({ y: window.scrollY, t: Date.now() })); } catch (e) {}
                });
            });
        })();

        // Long pages: keep the jump list in sync with the section you are reading.
        var toc = document.querySelector('.toc');
        if (toc && 'IntersectionObserver' in window) {
            var tocLinks = Array.prototype.slice.call(toc.querySelectorAll('a[href^="#"]'));
            var tocSections = tocLinks.map(function (a) { return document.getElementById(a.getAttribute('href').slice(1)); }).filter(Boolean);
            var markToc = function (id) {
                tocLinks.forEach(function (a) {
                    var on = a.getAttribute('href') === '#' + id;
                    a.classList.toggle('is-active', on);
                    if (on) a.setAttribute('aria-current', 'true'); else a.removeAttribute('aria-current');
                });
                var active = toc.querySelector('a.is-active');
                if (active && toc.scrollWidth > toc.clientWidth) {
                    var tr = toc.getBoundingClientRect();
                    var ar = active.getBoundingClientRect();
                    if (ar.left < tr.left || ar.right > tr.right) {
                        var reduce = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
                        toc.scrollBy({
                            left: (ar.left + ar.right) / 2 - (tr.left + tr.right) / 2,
                            behavior: reduce ? 'auto' : 'smooth'
                        });
                    }
                }
            };
            if (tocSections.length) {
                var tocObserver = new IntersectionObserver(function (entries) {
                    var first = entries.filter(function (e) { return e.isIntersecting; })
                        .sort(function (a, b) { return a.boundingClientRect.top - b.boundingClientRect.top; })[0];
                    if (first) markToc(first.target.id);
                }, { rootMargin: '-76px 0px -55% 0px', threshold: 0 });
                tocSections.forEach(function (s) { tocObserver.observe(s); });
            }
        }

        // Loading feedback for long-running sync/fetch requests
        var overlay = document.getElementById('loadingSpinner');
        var timer = null;
        function showLoading(text, sub) {
            document.getElementById('loadingText').textContent = text || 'Bezig met synchroniseren...';
            if (sub) document.getElementById('loadingSub').textContent = sub;
            overlay.classList.add('active');
            overlay.setAttribute('aria-hidden', 'false');
            var start = Date.now();
            var el = document.getElementById('loadingElapsed');
            clearInterval(timer);
            timer = setInterval(function () {
                var s = Math.floor((Date.now() - start) / 1000);
                el.textContent = Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0');
            }, 1000);
        }
        // Hide overlay when returning via back/forward cache
        window.addEventListener('pageshow', function (e) {
            if (e.persisted) { overlay.classList.remove('active'); overlay.setAttribute('aria-hidden', 'true'); clearInterval(timer); clearInterval(garminPoll); }
        });
        // The Garmin sync runs in the background: show the same spinner as a Strava sync, poll a cheap endpoint
        // until the run stops, then reload once with a confirmation.
        var garminPoll = null;
        var garminRunning = document.body.getAttribute('data-garmin-sync') === 'running';
        var here = new URL(window.location.href);
        if (here.searchParams.get('garminSync') === 'done') {
            here.searchParams.delete('garminSync');
            window.history.replaceState({}, '', here.toString());
        }
        if (garminRunning) {
            showLoading('Garmin-gegevens ophalen...', 'Garmin-data ophalen kan enkele minuten duren. Laat dit tabblad open; de pagina ververst vanzelf zodra het klaar is.');
            var checkGarmin = function () {
                fetch('/garmin/progress', { headers: { 'Accept': 'application/json' } })
                    .then(function (r) { return r.ok ? r.json() : null; })
                    .then(function (state) {
                        if (!state || state.running) return;
                        clearInterval(garminPoll);
                        var done = new URL(window.location.href);
                        done.searchParams.set('garminSync', 'done');
                        window.location.replace(done.toString());
                    })
                    .catch(function () {});
            };
            garminPoll = setInterval(checkGarmin, 3000);
            checkGarmin();
        }
        var sel = '[action*="sync"], [action*="fetch-all"], [action*="fetch-remaining"], [action*="backfill-laps"], [action*="backfill-streams"], [action*="garmin-update"]';
        document.querySelectorAll('form' + sel.split(', ').join(', form')).forEach(function (form) {
            form.addEventListener('submit', function () {
                var btn = form.querySelector('button[type="submit"]');
                if (btn) { btn.setAttribute('aria-busy', 'true'); }
                showLoading(form.getAttribute('data-loading') || (btn ? btn.textContent.trim() + '...' : null));
                document.querySelectorAll('form' + sel.split(', ').join(', form')).forEach(function (f) {
                    f.querySelectorAll('button').forEach(function (b) { setTimeout(function () { b.disabled = true; }, 0); });
                });
            });
        });
        document.querySelectorAll('a[href*="sync"], a[href*="fetch-all"], a[href*="fetch-remaining"], a[href*="backfill-laps"]').forEach(function (link) {
            if (link.getAttribute('href').indexOf('/auth/') === 0) return;
            link.addEventListener('click', function () { showLoading(); });
        });
    })();
