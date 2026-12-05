/**
 * WebCar local API shim — GitHub Pages edition.
 *
 * Replaces the old PHP backends of the WebCar plugins with pure client-side
 * implementations:
 *   - Zone/currency/clipboard storage  → localStorage
 *   - Weather & geocoding              → Open-Meteo API (CORS-enabled, no key)
 *   - Exchange rates                   → Frankfurter API (CORS-enabled, no key)
 *
 * It patches window.fetch so that any request whose URL contains "?api=" is
 * served locally with the exact same JSON shapes the PHP endpoints returned,
 * leaving each plugin's front-end code untouched.
 *
 * Loaded by: weather.html, clock.html, money.html, clipboard.html
 */
(function () {
    'use strict';

    // ── helpers ──────────────────────────────────────────────────────────────

    function jsonResp(obj) {
        return new Response(JSON.stringify(obj), {
            status: 200,
            headers: { 'Content-Type': 'application/json; charset=utf-8' }
        });
    }

    function lsGet(key, fallback) {
        try {
            var raw = localStorage.getItem(key);
            if (!raw) return fallback;
            var v = JSON.parse(raw);
            return (v === null || v === undefined) ? fallback : v;
        } catch (e) { return fallback; }
    }

    function lsSet(key, value) {
        try { localStorage.setItem(key, JSON.stringify(value)); } catch (e) {}
    }

    function fdParam(fd, name) {
        if (!fd) return null;
        if (typeof fd.get === 'function') {
            var v = fd.get(name);
            return (v === null || v === undefined) ? null : String(v);
        }
        return null;
    }

    // ── Weather zones (shared by weather.html and clock.html) ───────────────

    var ZONES_KEY = 'webcar_zones';
    var DEFAULT_ZONES = [
        { id: 1, name: 'Granollers',            lat: 41.608,  lon: 2.288,   country: 'ES' },
        { id: 2, name: 'Sant Cugat del Vallès', lat: 41.473,  lon: 2.086,   country: 'ES' },
        { id: 3, name: 'Lima',                  lat: -12.046, lon: -77.043, country: 'PE' },
        { id: 4, name: 'Cartagena de Indias',   lat: 10.391,  lon: -75.514, country: 'CO' },
        { id: 5, name: 'San Diego, CA',         lat: 32.715,  lon: -117.161, country: 'US' }
    ];

    function loadZones() {
        var z = lsGet(ZONES_KEY, null);
        if (!Array.isArray(z) || z.length === 0) {
            z = DEFAULT_ZONES.slice();
            lsSet(ZONES_KEY, z);
        }
        return z;
    }

    function saveZones(z) { lsSet(ZONES_KEY, z); }

    function nextZoneId(zones) {
        var max = 0;
        zones.forEach(function (z) { if (z.id > max) max = z.id; });
        return max + 1;
    }

    function geocode(name) {
        var url = 'https://geocoding-api.open-meteo.com/v1/search?name=' +
                  encodeURIComponent(name) + '&count=1&language=en';
        return fetch(url).then(function (r) { return r.json(); }).then(function (geo) {
            if (!geo || !geo.results || !geo.results[0]) return null;
            var r = geo.results[0];
            return {
                name: r.name || name,
                lat: r.latitude,
                lon: r.longitude,
                country: r.country_code || ''
            };
        });
    }

    function handleZonesApi(api, fd) {
        var zones = loadZones();

        if (api === 'zones') {
            return Promise.resolve(jsonResp({ ok: true, zones: zones }));
        }
        if (api === 'add') {
            var name = (fdParam(fd, 'name') || '').trim();
            if (!name) return Promise.resolve(jsonResp({ ok: false, error: 'empty' }));
            return geocode(name).then(function (g) {
                if (!g) return jsonResp({ ok: false, error: 'City not found' });
                zones.push({ id: nextZoneId(zones), name: g.name, lat: g.lat, lon: g.lon, country: g.country });
                saveZones(zones);
                return jsonResp({ ok: true, zones: zones });
            });
        }
        if (api === 'delete') {
            var id = parseInt(fdParam(fd, 'id'), 10);
            var nw = zones.filter(function (z) { return z.id !== id; });
            saveZones(nw);
            return Promise.resolve(jsonResp({ ok: true, zones: nw }));
        }
        if (api === 'edit') {
            var eid = parseInt(fdParam(fd, 'id'), 10);
            var ename = (fdParam(fd, 'name') || '').trim();
            if (!ename) return Promise.resolve(jsonResp({ ok: false, error: 'empty' }));
            return geocode(ename).then(function (g) {
                if (!g) return jsonResp({ ok: false, error: 'City not found' });
                zones.forEach(function (z) {
                    if (z.id === eid) { z.name = g.name; z.lat = g.lat; z.lon = g.lon; z.country = g.country; }
                });
                saveZones(zones);
                return jsonResp({ ok: true, zones: zones });
            });
        }
        if (api === 'move') {
            var mid = parseInt(fdParam(fd, 'id'), 10);
            var dir = fdParam(fd, 'dir');
            var idx = -1;
            zones.forEach(function (z, i) { if (z.id === mid) idx = i; });
            if (idx >= 0) {
                var item = zones[idx];
                zones.splice(idx, 1);
                if (dir === 'up' && idx > 0) zones.splice(idx - 1, 0, item);
                else if (dir === 'down') zones.splice(idx, 0, item);
                else zones.splice(idx, 0, item);
                saveZones(zones);
            }
            return Promise.resolve(jsonResp({ ok: true, zones: zones }));
        }
        return Promise.resolve(jsonResp({ ok: false, error: 'Unknown endpoint' }));
    }

    // ── Weather data (Open-Meteo, same shape as the PHP proxy) ──────────────

    function handleWeatherApi() {
        var zones = loadZones();
        if (zones.length === 0) return Promise.resolve(jsonResp({ ok: true, weather: [] }));

        var lats = zones.map(function (z) { return z.lat; }).join(',');
        var lons = zones.map(function (z) { return z.lon; }).join(',');
        var url = 'https://api.open-meteo.com/v1/forecast?' +
            'latitude=' + lats + '&longitude=' + lons +
            '&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,wind_direction_10m,pressure_msl,cloud_cover,uv_index' +
            '&hourly=temperature_2m,weather_code,precipitation_probability,wind_speed_10m,relative_humidity_2m' +
            '&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max,sunrise,sunset' +
            '&timezone=auto&forecast_days=16';

        return fetch(url).then(function (r) { return r.json(); }).then(function (data) {
            if (!data) return jsonResp({ ok: false, error: 'Weather API error' });
            if (zones.length === 1) data = [data];
            var results = [];
            zones.forEach(function (z, i) {
                var w = data[i];
                if (!w || !w.current) return;
                results.push({
                    id: z.id, name: z.name, country: z.country,
                    current: w.current,
                    hourly: w.hourly || null,
                    daily: w.daily || null,
                    timezone: w.timezone || ''
                });
            });
            return jsonResp({ ok: true, weather: results });
        }).catch(function () {
            return jsonResp({ ok: false, error: 'Weather API error' });
        });
    }

    // ── Clock zones (zones + timezone from Open-Meteo) ──────────────────────

    function handleClockZonesApi() {
        var zones = loadZones();
        if (zones.length === 0) return Promise.resolve(jsonResp({ ok: true, zones: [] }));

        var lats = zones.map(function (z) { return z.lat; }).join(',');
        var lons = zones.map(function (z) { return z.lon; }).join(',');
        var url = 'https://api.open-meteo.com/v1/forecast?' +
            'latitude=' + lats + '&longitude=' + lons +
            '&current=temperature_2m&timezone=auto&forecast_days=1';

        return fetch(url).then(function (r) { return r.json(); }).then(function (data) {
            if (zones.length === 1) data = [data];
            var results = [];
            zones.forEach(function (z, i) {
                var d = data && data[i] ? data[i] : null;
                results.push({
                    name: z.name,
                    country: z.country,
                    tz: d && d.timezone ? d.timezone : 'UTC',
                    utcOff: d && typeof d.utc_offset_seconds === 'number' ? d.utc_offset_seconds : 0
                });
            });
            return jsonResp({ ok: true, zones: results });
        }).catch(function () {
            // Offline fallback: plain zone list without tz
            return jsonResp({
                ok: true,
                zones: zones.map(function (z) {
                    return { name: z.name, country: z.country, tz: 'UTC', utcOff: 0 };
                })
            });
        });
    }

    // ── Money (localStorage + Frankfurter) ──────────────────────────────────

    var MONEY_KEY = 'webcar_money_currencies';
    var DEFAULT_MONEY = ['USD', 'GBP', 'JPY', 'CHF'];

    function loadCurrencies() {
        var c = lsGet(MONEY_KEY, null);
        if (!Array.isArray(c) || c.length === 0) {
            c = DEFAULT_MONEY.slice();
            lsSet(MONEY_KEY, c);
        }
        return c;
    }

    function handleMoneyApi(api, params, fd) {
        if (api === 'list') {
            return Promise.resolve(jsonResp({ ok: true, currencies: loadCurrencies() }));
        }
        if (api === 'add') {
            var code = (fdParam(fd, 'code') || '').trim().toUpperCase();
            if (!/^[A-Z]{3}$/.test(code)) return Promise.resolve(jsonResp({ ok: false, error: 'Codi de divisa no vàlid' }));
            var list = loadCurrencies();
            if (list.indexOf(code) !== -1) return Promise.resolve(jsonResp({ ok: false, error: 'Divisa ja afegida' }));
            list.push(code);
            lsSet(MONEY_KEY, list);
            return Promise.resolve(jsonResp({ ok: true, currencies: list }));
        }
        if (api === 'delete') {
            var dcode = (fdParam(fd, 'code') || '').trim().toUpperCase();
            var nw = loadCurrencies().filter(function (c) { return c !== dcode; });
            lsSet(MONEY_KEY, nw);
            return Promise.resolve(jsonResp({ ok: true, currencies: nw }));
        }
        if (api === 'move') {
            var mcode = (fdParam(fd, 'code') || '').trim().toUpperCase();
            var dir = fdParam(fd, 'dir');
            var ml = loadCurrencies();
            var idx = ml.indexOf(mcode);
            if (idx !== -1) {
                var nidx = (dir === 'up') ? idx - 1 : idx + 1;
                if (nidx >= 0 && nidx < ml.length) {
                    var tmp = ml[nidx]; ml[nidx] = ml[idx]; ml[idx] = tmp;
                    lsSet(MONEY_KEY, ml);
                }
            }
            return Promise.resolve(jsonResp({ ok: true, currencies: ml }));
        }
        if (api === 'rates') {
            var base = (params.base || 'EUR').toUpperCase();
            var symbols = params.symbols || '';
            var url = 'https://api.frankfurter.dev/v1/latest?from=' + encodeURIComponent(base);
            if (symbols) url += '&to=' + encodeURIComponent(symbols);
            return fetch(url).then(function (r) {
                if (r.status !== 200) throw new Error('HTTP ' + r.status);
                return r.json();
            }).then(function (data) {
                if (!data || !data.rates) return jsonResp({ ok: false, error: 'Resposta no vàlida' });
                return jsonResp({ ok: true, base: data.base, date: data.date, rates: data.rates });
            }).catch(function (e) {
                return jsonResp({ ok: false, error: 'Error API (' + e.message + ')' });
            });
        }
        if (api === 'available') {
            return fetch('https://api.frankfurter.dev/v1/currencies').then(function (r) { return r.json(); })
                .then(function (data) {
                    if (!data) return jsonResp({ ok: false, error: 'No es poden obtenir les divises' });
                    return jsonResp({ ok: true, currencies: data });
                })
                .catch(function () {
                    return jsonResp({ ok: false, error: 'No es poden obtenir les divises' });
                });
        }
        return Promise.resolve(jsonResp({ ok: false, error: 'Acció desconeguda' }));
    }

    // ── Clipboard (localStorage, per-device) ────────────────────────────────

    var CLIP_KEY = 'webcar_clipboard';
    var CLIP_MAX_SLOTS = 50;
    var CLIP_MAX_FILE_BYTES = 4 * 1024 * 1024; // localStorage-friendly cap per file

    function loadSlots() {
        var s = lsGet(CLIP_KEY, []);
        return Array.isArray(s) ? s : [];
    }

    function saveSlots(slots) { lsSet(CLIP_KEY, slots); }

    function handleClipboardApi(api, fd) {
        var slots = loadSlots();

        if (api === 'list') {
            return Promise.resolve(jsonResp({ ok: true, slots: slots }));
        }
        if (api === 'save') {
            var text = (fdParam(fd, 'text') || '').trim();
            var label = (fdParam(fd, 'label') || '').trim();
            var device = (fdParam(fd, 'device') || '').trim();
            var type = 'text';
            var slot = {
                id: (function () {
                    var maxId = 0;
                    slots.forEach(function (s) { if (s.id > maxId) maxId = s.id; });
                    return maxId + 1;
                })(),
                type: type, text: text, label: label,
                ts: new Date().toISOString().slice(0, 19).replace('T', ' '),
                device: device
            };

            var file = fd && fd.get ? fd.get('file') : null;
            if (file && file.size > 0) {
                if (file.size > CLIP_MAX_FILE_BYTES) {
                    return Promise.resolve(jsonResp({ ok: false, error: 'Arxiu massa gran (max 4 MB en aquesta versió)' }));
                }
                type = (file.type && file.type.indexOf('image/') === 0) ? 'image' : 'file';
                slot.type = type;
                if (!label) label = file.name;
                slot.label = label;
                slot.origname = file.name;
                slot.mime = file.type;
                slot.filesize = file.size;
                var reader = new FileReader();
                return new Promise(function (resolve) {
                    reader.onload = function () {
                        slot.dataurl = reader.result;
                        slots.unshift(slot);
                        if (slots.length > CLIP_MAX_SLOTS) slots.length = CLIP_MAX_SLOTS;
                        saveSlots(slots);
                        resolve(jsonResp({ ok: true, slots: slots }));
                    };
                    reader.onerror = function () {
                        resolve(jsonResp({ ok: false, error: 'No se ha pogut llegir el fitxer' }));
                    };
                    reader.readAsDataURL(file);
                });
            }

            if (type === 'text' && text === '') {
                return Promise.resolve(jsonResp({ ok: false, error: 'empty' }));
            }
            slots.unshift(slot);
            if (slots.length > CLIP_MAX_SLOTS) slots.length = CLIP_MAX_SLOTS;
            saveSlots(slots);
            return Promise.resolve(jsonResp({ ok: true, slots: slots }));
        }
        if (api === 'delete') {
            var id = parseInt(fdParam(fd, 'id'), 10);
            var nw = slots.filter(function (s) { return s.id !== id; });
            saveSlots(nw);
            return Promise.resolve(jsonResp({ ok: true, slots: nw }));
        }
        if (api === 'clear') {
            saveSlots([]);
            return Promise.resolve(jsonResp({ ok: true, slots: [] }));
        }
        return Promise.resolve(jsonResp({ ok: false, error: 'Unknown API' }));
    }

    // ── fetch patch ──────────────────────────────────────────────────────────

    var originalFetch = window.fetch.bind(window);

    window.fetch = function (input, init) {
        var url = (typeof input === 'string') ? input : (input && input.url) || '';
        var qi = url.indexOf('?api=');
        if (qi === -1) return originalFetch(input, init);

        var query = url.substring(qi + 1);
        var api = query.split('&')[0].replace('api=', '');
        var path = url.substring(0, qi);
        var page = (location.pathname.split('/').pop() || '').replace(/\.\w+$/, '');

        // Parse URL query params (for money rates: base, symbols)
        var params = {};
        query.split('&').forEach(function (kv) {
            var parts = kv.split('=');
            if (parts[0]) params[decodeURIComponent(parts[0])] = decodeURIComponent(parts.slice(1).join('=') || '');
        });

        var fd = init && init.body;
        var lower = path.toLowerCase();

        try {
            // Clock page: its own ?api=zones returns zone+timezone; CRUD delegates to weather
            if ((page === 'clock' || lower.indexOf('clock') !== -1) && api === 'zones' && lower.indexOf('weather') === -1) {
                return handleClockZonesApi();
            }
            // Weather page (and clock's delegated zone CRUD)
            if (lower.indexOf('weather') !== -1 || page === 'weather') {
                if (api === 'weather') return handleWeatherApi();
                return handleZonesApi(api, fd);
            }
            if (lower.indexOf('money') !== -1 || page === 'money') {
                return handleMoneyApi(api, params, fd);
            }
            if (lower.indexOf('clipboard') !== -1 || page === 'clipboard') {
                return handleClipboardApi(api, fd);
            }
            // Unknown page calling a weather-style API: try zones as last resort
            return handleZonesApi(api, fd);
        } catch (e) {
            return Promise.resolve(jsonResp({ ok: false, error: String(e) }));
        }
    };
})();