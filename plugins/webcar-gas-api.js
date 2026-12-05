/**
 * WebCar gas stations — local API shim (GitHub Pages edition).
 *
 * Replaces the old PHP proxy: calls the Ministerio de Industria (MITECO)
 * public API directly from the browser (it sends CORS headers), caches the
 * raw payload in the Cache API for 30 minutes (same policy as the PHP cache)
 * and reproduces the exact server-side filtering/sorting response shape:
 *
 *   GET ?action=stations&lat=..&lng=..&radius=..&fuel=..
 *   → { ok, count, fuel, radius, stations: [{name,address,town,schedule,
 *        lat,lng,price,prices,dist}], date }
 */
(function () {
    'use strict';

    var API_ENDPOINTS = [
        'https://energia.serviciosmin.gob.es/ServiciosRESTCarburantes/PreciosCarburantes/EstacionesTerrestres/',
        'https://sede.serviciosmin.gob.es/ServiciosRESTCarburantes/PreciosCarburantes/EstacionesTerrestres/',
        'https://sedeaplicaciones.minetur.gob.es/ServiciosRESTCarburantes/PreciosCarburantes/EstacionesTerrestres/'
    ];
    var CACHE_NAME = 'webcar-gas-cache';
    var CACHE_KEY = 'payload';
    var CACHE_SECONDS = 1800;

    var FUEL_FIELDS = {
        'diesel':  'Precio Gasoleo A',
        'diesel+': 'Precio Gasoleo Premium',
        'sp95':    'Precio Gasolina 95 E5',
        'sp98':    'Precio Gasolina 98 E5',
        'glp':     'Precio Gases licuados del petróleo'
    };

    function jsonResp(obj) {
        return new Response(JSON.stringify(obj), {
            status: 200,
            headers: { 'Content-Type': 'application/json; charset=utf-8' }
        });
    }

    function toNum(s) {
        if (s === null || s === undefined) return 0;
        return parseFloat(String(s).replace(',', '.')) || 0;
    }

    function haversine(lat1, lng1, lat2, lng2) {
        var R = 6371;
        var dLat = (lat2 - lat1) * Math.PI / 180;
        var dLng = (lng2 - lng1) * Math.PI / 180;
        var a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) *
                Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    // Find a station object key that contains the given fragment (accent-safe)
    function findKey(obj, fragment) {
        for (var k in obj) {
            if (k.toLowerCase().indexOf(fragment.toLowerCase()) !== -1) return k;
        }
        return null;
    }

    function fetchPayload() {
        // 1) Cache API (30 min)
        if (window.caches) {
            return caches.open(CACHE_NAME).then(function (cache) {
                return cache.match(CACHE_KEY).then(function (hit) {
                    if (hit) {
                        var ts = hit.headers.get('x-cached-at');
                        if (ts && (Date.now() - parseInt(ts, 10)) < CACHE_SECONDS * 1000) {
                            return hit.json();
                        }
                    }
                    return fetchFresh().then(function (data) {
                        if (data) {
                            var resp = new Response(JSON.stringify(data), {
                                headers: { 'Content-Type': 'application/json', 'x-cached-at': String(Date.now()) }
                            });
                            cache.put(CACHE_KEY, resp.clone());
                        }
                        return data;
                    });
                });
            }).catch(function () { return fetchFresh(); });
        }
        return fetchFresh();
    }

    function fetchFresh() {
        var i = 0;
        function tryNext() {
            if (i >= API_ENDPOINTS.length) return Promise.resolve(null);
            var url = API_ENDPOINTS[i++];
            return fetch(url, { headers: { 'Accept': 'application/json' } })
                .then(function (r) {
                    if (r.status !== 200) throw new Error('HTTP ' + r.status);
                    return r.json();
                })
                .then(function (data) {
                    if (!data || !data.ListaEESSPrecio) throw new Error('invalid');
                    return data;
                })
                .catch(function () { return tryNext(); });
        }
        return tryNext();
    }

    function handleStations(params) {
        var lat = parseFloat(params.lat) || 0;
        var lng = parseFloat(params.lng) || 0;
        var radius = parseFloat(params.radius) || 5;
        var fuel = params.fuel || 'diesel';
        var fuelField = FUEL_FIELDS[fuel] || FUEL_FIELDS['diesel'];

        if (lat === 0 || lng === 0) {
            return Promise.resolve(jsonResp({ ok: false, error: 'Coordenades no vàlides' }));
        }

        return fetchPayload().then(function (data) {
            if (!data) {
                return jsonResp({ ok: false, error: 'API de carburants no disponible' });
            }
            var list = data.ListaEESSPrecio || [];
            var degDelta = radius / 80.0;
            var stations = [];

            list.forEach(function (s) {
                var latKey = findKey(s, 'atitud');
                var lngKey = findKey(s, 'ongitud');
                var nameKey = findKey(s, 'tulo');
                var addrKey = findKey(s, 'irecci');
                var sLat = latKey ? toNum(s[latKey]) : 0;
                var sLng = lngKey ? toNum(s[lngKey]) : 0;
                if (sLat === 0 || sLng === 0) return;
                if (Math.abs(sLat - lat) > degDelta || Math.abs(sLng - lng) > degDelta) return;

                var dist = haversine(lat, lng, sLat, sLng);
                if (dist > radius) return;

                var price = 0;
                for (var fk in FUEL_FIELDS) {
                    if (FUEL_FIELDS[fk] === fuelField) break;
                }
                // price of the selected fuel
                var priceRaw = s[fuelField];
                if (priceRaw === undefined || priceRaw === null) {
                    // accent-tolerant lookup
                    var pk = findKey(s, fuelField.replace('Precio ', '').substring(0, 8));
                    priceRaw = pk ? s[pk] : '';
                }
                price = toNum(String(priceRaw).trim());
                if (price <= 0) return;

                var prices = {};
                for (var k in FUEL_FIELDS) {
                    var pv = toNum(String(s[FUEL_FIELDS[k]] || '').trim());
                    if (pv > 0) prices[k] = pv;
                }

                stations.push({
                    name: nameKey ? (s[nameKey] || '') : '',
                    address: addrKey ? (s[addrKey] || '') : '',
                    town: s['Localidad'] || '',
                    schedule: s['Horario'] || '',
                    lat: sLat,
                    lng: sLng,
                    price: price,
                    prices: prices,
                    dist: Math.round(dist * 100) / 100
                });
            });

            stations.sort(function (a, b) {
                if (a.price === b.price) return a.dist < b.dist ? -1 : 1;
                return a.price < b.price ? -1 : 1;
            });
            stations = stations.slice(0, 30);

            return jsonResp({
                ok: true,
                count: stations.length,
                fuel: fuel,
                radius: radius,
                stations: stations,
                date: data['Fecha'] || ''
            });
        }).catch(function (e) {
            return jsonResp({ ok: false, error: String(e) });
        });
    }

    // ── fetch patch ──
    var originalFetch = window.fetch.bind(window);

    window.fetch = function (input, init) {
        var url = (typeof input === 'string') ? input : (input && input.url) || '';
        var qi = url.indexOf('?action=');
        if (qi === -1) return originalFetch(input, init);

        var query = url.substring(qi + 1);
        var action = query.split('&')[0].replace('action=', '');
        if (action !== 'stations') return originalFetch(input, init);

        var params = {};
        query.split('&').forEach(function (kv) {
            var parts = kv.split('=');
            if (parts[0]) params[decodeURIComponent(parts[0])] = decodeURIComponent(parts.slice(1).join('=') || '');
        });

        return handleStations(params);
    };
})();