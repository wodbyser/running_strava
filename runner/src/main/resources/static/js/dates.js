/* =========================================================================
   dates.js — one date formatter for the whole frontend (improvement plan 3.6)

   Every Dutch date in a template, a chart label or a tooltip comes from here.
   Rules:
     - always a four-digit year ("okt 2026", never "okt 26");
     - the same month names as `PerfDates` on the server, so a chart and the
       table under it never spell a month differently;
     - a date that cannot be read comes back as it went in, never as "Invalid Date";
     - nothing else calls toLocaleDateString: one function, one style per place.
   ========================================================================= */
(function () {
    'use strict';

    var MONTHS = ['jan', 'feb', 'mrt', 'apr', 'mei', 'jun', 'jul', 'aug', 'sep', 'okt', 'nov', 'dec'];
    var MONTHS_LONG = ['januari', 'februari', 'maart', 'april', 'mei', 'juni', 'juli', 'augustus',
        'september', 'oktober', 'november', 'december'];
    var DAYS = ['zondag', 'maandag', 'dinsdag', 'woensdag', 'donderdag', 'vrijdag', 'zaterdag'];

    /** An ISO day, month or timestamp as a Date at noon UTC, so no timezone shifts the day. */
    function parse(value) {
        if (value == null || value === '') return null;
        if (value instanceof Date) return isNaN(value.getTime()) ? null : value;
        var raw = String(value);
        var m = /^(\d{4})-(\d{2})(?:-(\d{2}))?/.exec(raw);
        if (!m) return null;
        var d = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3] || '1'), 12));
        return isNaN(d.getTime()) ? null : d;
    }

    function isoOf(value) {
        var d = parse(value);
        if (!d) return null;
        return d.getUTCFullYear() + '-' + pad(d.getUTCMonth() + 1) + '-' + pad(d.getUTCDate());
    }

    function pad(n) { return (n < 10 ? '0' : '') + n; }

    /**
     * The one formatter. style:
     *   day        26 okt 2026      (a date in a table, a tooltip)
     *   dayShort   26 okt           (a tick or a chip where the year is already clear)
     *   monthYear  okt 2026         (a month on an axis)
     *   monthLong  oktober 2026
     *   dayLong    3 december 2026
     *   weekday    vrijdag 30 oktober 2026
     *   weekOf     week van 30 nov 2026
     */
    function format(value, style) {
        var d = parse(value);
        if (!d) return value == null ? '' : String(value);
        var day = d.getUTCDate(), mon = d.getUTCMonth(), year = d.getUTCFullYear();
        switch (style) {
            case 'dayShort': return day + ' ' + MONTHS[mon];
            case 'monthYear': return MONTHS[mon] + ' ' + year;
            case 'monthLong': return MONTHS_LONG[mon] + ' ' + year;
            case 'dayLong': return day + ' ' + MONTHS_LONG[mon] + ' ' + year;
            case 'weekday': return DAYS[d.getUTCDay()] + ' ' + day + ' ' + MONTHS_LONG[mon] + ' ' + year;
            case 'weekOf': return 'week van ' + day + ' ' + MONTHS[mon] + ' ' + year;
            case 'day':
            default: return day + ' ' + MONTHS[mon] + ' ' + year;
        }
    }

    window.RCDate = { format: format, iso: isoOf, parse: parse };
})();
