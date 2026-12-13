/*
 * Entorno de ejecución de plugins de Nuvio dentro de IptvDoom.
 * - fetch(): implementado por la app (OkHttp) mediante el puente NuvioBridge,
 *   sin las restricciones CORS de un navegador.
 * - require(): 'crypto-js' y un 'cheerio' mínimo basado en DOMParser.
 * - __runPlugin(): carga el código del plugin en su propio ámbito y llama a getStreams.
 */
(function () {
  'use strict';
  var pending = {};
  var seq = 0;

  function makeHeaders(obj) {
    var map = {};
    Object.keys(obj || {}).forEach(function (k) { map[k.toLowerCase()] = obj[k]; });
    return {
      get: function (n) { var v = map[String(n).toLowerCase()]; return v === undefined ? null : v; },
      has: function (n) { return String(n).toLowerCase() in map; },
      forEach: function (cb) { Object.keys(map).forEach(function (k) { cb(map[k], k); }); },
      entries: function () { return Object.keys(map).map(function (k) { return [k, map[k]]; })[Symbol.iterator](); }
    };
  }

  function plainHeaders(h) {
    var out = {};
    if (!h) return out;
    if (typeof h.forEach === 'function' && !Array.isArray(h)) { h.forEach(function (v, k) { out[k] = String(v); }); return out; }
    if (Array.isArray(h)) { h.forEach(function (p) { out[p[0]] = String(p[1]); }); return out; }
    Object.keys(h).forEach(function (k) { out[k] = String(h[k]); });
    return out;
  }

  function abortError() {
    var e = new Error('The operation was aborted.'); e.name = 'AbortError'; return e;
  }

  window.global = window;

  window.fetch = function (input, opts) {
    opts = opts || {};
    var url = typeof input === 'string' ? input : (input && input.url) || String(input);
    var body = opts.body;
    if (body != null && typeof body !== 'string') {
      body = (typeof URLSearchParams !== 'undefined' && body instanceof URLSearchParams) ? body.toString() : JSON.stringify(body);
    }
    return new Promise(function (resolve, reject) {
      var id = ++seq;
      var signal = opts.signal;
      if (signal && signal.aborted) { reject(abortError()); return; }
      pending[id] = { resolve: resolve, reject: reject, url: url };
      if (signal && signal.addEventListener) {
        signal.addEventListener('abort', function () {
          if (pending[id]) { delete pending[id]; reject(abortError()); }
        });
      }
      NuvioBridge.request(id, url, JSON.stringify({
        method: (opts.method || 'GET').toUpperCase(),
        headers: plainHeaders(opts.headers),
        body: body == null ? null : String(body),
        redirect: opts.redirect || 'follow'
      }));
    });
  };

  // Llamado por la app cuando termina la petición
  window.__fetchDone = function (id, status, statusText, headersJson, body, finalUrl, error) {
    var p = pending[id];
    if (!p) return;
    delete pending[id];
    if (error) { p.reject(new TypeError('fetch failed: ' + error)); return; }
    var rawHeaders = JSON.parse(headersJson || '{}');
    var headers = makeHeaders(rawHeaders);
    p.resolve({
      _rawHeaders: rawHeaders,
      ok: status >= 200 && status < 300,
      status: status,
      statusText: statusText,
      url: finalUrl || p.url,
      redirected: !!finalUrl && finalUrl !== p.url,
      headers: headers,
      text: function () { return Promise.resolve(body); },
      json: function () { try { return Promise.resolve(JSON.parse(body)); } catch (e) { return Promise.reject(e); } },
      clone: function () { return this; }
    });
  };

  // ---------------- cheerio mínimo (subconjunto de la API) ----------------
  function wrap(nodes, root) {
    var w = Object.create(proto);
    w._n = Array.prototype.slice.call(nodes || []).filter(Boolean);
    w._root = root;
    w.length = w._n.length;
    for (var i = 0; i < w._n.length; i++) w[i] = w._n[i];
    return w;
  }
  var proto = {
    find: function (sel) {
      var out = [];
      this._n.forEach(function (n) { if (n.querySelectorAll) out = out.concat(Array.prototype.slice.call(n.querySelectorAll(sel))); });
      return wrap(out, this._root);
    },
    each: function (cb) { var self = this; this._n.forEach(function (n, i) { cb.call(n, i, n); }); return self; },
    map: function (cb) {
      var out = [];
      this._n.forEach(function (n, i) { var r = cb.call(n, i, n); if (r != null) out.push(r); });
      var res = wrap([], this._root); res._vals = out; res.get = function () { return out; }; res.toArray = res.get; return res;
    },
    filter: function (f) {
      var self = this;
      return wrap(this._n.filter(function (n, i) {
        return typeof f === 'function' ? f.call(n, i, n) : (n.matches && n.matches(f));
      }), self._root);
    },
    text: function () { return this._n.map(function (n) { return n.textContent || ''; }).join(''); },
    html: function () { return this._n.length ? this._n[0].innerHTML : null; },
    attr: function (name) { return this._n.length && this._n[0].getAttribute ? this._n[0].getAttribute(name) : undefined; },
    val: function () { return this.attr('value'); },
    data: function (name) { return this.attr('data-' + name); },
    first: function () { return wrap(this._n.slice(0, 1), this._root); },
    last: function () { return wrap(this._n.slice(-1), this._root); },
    eq: function (i) { return wrap(i < 0 ? this._n.slice(i, i === -1 ? undefined : i + 1) : this._n.slice(i, i + 1), this._root); },
    get: function (i) { return i === undefined ? this._n.slice() : this._n[i < 0 ? this._n.length + i : i]; },
    toArray: function () { return this._n.slice(); },
    children: function (sel) {
      var out = [];
      this._n.forEach(function (n) { Array.prototype.slice.call(n.children || []).forEach(function (c) { if (!sel || c.matches(sel)) out.push(c); }); });
      return wrap(out, this._root);
    },
    parent: function () { return wrap(this._n.map(function (n) { return n.parentElement; }), this._root); },
    next: function () { return wrap(this._n.map(function (n) { return n.nextElementSibling; }), this._root); },
    prev: function () { return wrap(this._n.map(function (n) { return n.previousElementSibling; }), this._root); },
    closest: function (sel) { return wrap(this._n.map(function (n) { return n.closest ? n.closest(sel) : null; }), this._root); },
    hasClass: function (c) { return this._n.some(function (n) { return n.classList && n.classList.contains(c); }); },
    is: function (sel) { return this._n.some(function (n) { return n.matches && n.matches(sel); }); }
  };
  var cheerio = {
    load: function (html) {
      var doc = new DOMParser().parseFromString(String(html), 'text/html');
      var $ = function (sel) {
        if (sel == null) return wrap([], doc);
        if (typeof sel === 'string') {
          if (sel.trim().charAt(0) === '<') {
            var frag = new DOMParser().parseFromString(sel, 'text/html');
            return wrap(frag.body.children, doc);
          }
          return wrap(doc.querySelectorAll(sel), doc);
        }
        if (sel._n) return sel;
        return wrap([sel], doc);
      };
      $.html = function () { return doc.documentElement.outerHTML; };
      $.text = function () { return doc.body ? doc.body.textContent : ''; };
      $.root = function () { return wrap([doc.documentElement], doc); };
      return $;
    }
  };


  // ---------------- axios (subconjunto) sobre fetch ----------------
  function buildUrl(url, params) {
    if (!params) return url;
    var q = Object.keys(params).filter(function (k) { return params[k] != null; })
      .map(function (k) { return encodeURIComponent(k) + '=' + encodeURIComponent(params[k]); }).join('&');
    if (!q) return url;
    return url + (url.indexOf('?') >= 0 ? '&' : '?') + q;
  }

  function createAxios(defaults) {
    defaults = defaults || {};
    function request(config) {
      config = Object.assign({}, defaults, config || {});
      config.headers = Object.assign({}, defaults.headers || {}, (config && config.headers) || {});
      var url = (config.baseURL && !/^https?:/i.test(config.url) ? config.baseURL.replace(/\/$/, '') + '/' + String(config.url).replace(/^\//, '') : config.url);
      url = buildUrl(url, config.params);
      var method = (config.method || 'get').toUpperCase();
      var body = config.data;
      if (body != null && typeof body === 'object' && !(typeof URLSearchParams !== 'undefined' && body instanceof URLSearchParams)) {
        var hasCt = Object.keys(config.headers).some(function (k) { return k.toLowerCase() === 'content-type'; });
        if (!hasCt) config.headers['Content-Type'] = 'application/json';
        body = JSON.stringify(body);
      } else if (body != null && typeof URLSearchParams !== 'undefined' && body instanceof URLSearchParams) {
        config.headers['Content-Type'] = config.headers['Content-Type'] || 'application/x-www-form-urlencoded';
        body = body.toString();
      }
      var controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
      var timer = null;
      if (config.signal && controller) config.signal.addEventListener('abort', function () { controller.abort(); });
      var p = window.fetch(url, {
        method: method,
        headers: config.headers,
        body: (method === 'GET' || method === 'HEAD') ? undefined : body,
        redirect: config.maxRedirects === 0 ? 'manual' : 'follow',
        signal: controller ? controller.signal : undefined
      }).then(function (res) {
        return res.text().then(function (text) {
          var raw = res._rawHeaders || {};
          var headers = {};
          Object.keys(raw).forEach(function (k) {
            var lk = k.toLowerCase();
            headers[lk] = lk === 'set-cookie' ? String(raw[k]).split('\n') : raw[k];
          });
          var data = text;
          var rt = config.responseType;
          if (rt !== 'text' && rt !== 'arraybuffer' && rt !== 'blob' && typeof text === 'string') {
            try { var t = text.trim(); if (t && (t[0] === '{' || t[0] === '[' || rt === 'json')) data = JSON.parse(t); } catch (e) { data = text; }
          }
          var response = {
            data: data, status: res.status, statusText: res.statusText, headers: headers, config: config,
            request: { responseURL: res.url, res: { responseUrl: res.url } }
          };
          var validate = config.validateStatus === undefined ? function (s) { return s >= 200 && s < 300; } : config.validateStatus;
          if (!validate || validate(res.status)) return response;
          var err = new Error('Request failed with status code ' + res.status);
          err.response = response; err.config = config; err.isAxiosError = true; err.code = 'ERR_BAD_RESPONSE';
          throw err;
        });
      }, function (e) {
        var err = new Error(e && e.name === 'AbortError' ? 'timeout of ' + (config.timeout || 0) + 'ms exceeded' : (e && e.message) || 'Network Error');
        err.code = e && e.name === 'AbortError' ? 'ECONNABORTED' : 'ERR_NETWORK';
        err.config = config; err.isAxiosError = true;
        throw err;
      });
      if (config.timeout && controller) {
        timer = setTimeout(function () { controller.abort(); }, config.timeout);
        p = p.then(function (r) { clearTimeout(timer); return r; }, function (e) { clearTimeout(timer); throw e; });
      }
      return p;
    }
    var instance = function (a, b) { return typeof a === 'string' ? request(Object.assign({}, b || {}, { url: a })) : request(a); };
    instance.request = request;
    ['get', 'delete', 'head', 'options'].forEach(function (m) {
      instance[m] = function (url, config) { return request(Object.assign({}, config || {}, { url: url, method: m })); };
    });
    ['post', 'put', 'patch'].forEach(function (m) {
      instance[m] = function (url, data, config) { return request(Object.assign({}, config || {}, { url: url, method: m, data: data })); };
    });
    instance.create = function (cfg) { return createAxios(Object.assign({}, defaults, cfg || {})); };
    instance.defaults = defaults;
    instance.isAxiosError = function (e) { return !!(e && e.isAxiosError); };
    instance.interceptors = { request: { use: function () {} }, response: { use: function () {} } };
    instance.default = instance; // para __toESM(require("axios")).default
    return instance;
  }
  var axios = createAxios({});

  // ---------------- require ----------------
  window.require = function (name) {
    if (name === 'crypto-js') {
      if (!window.CryptoJS) throw new Error('crypto-js no cargado');
      return window.CryptoJS;
    }
    if (name === 'cheerio' || name === 'cheerio-without-node-native' || name === 'react-native-cheerio') return cheerio;
    if (name === 'axios') return axios;
    throw new Error('Módulo no disponible en IptvDoom: ' + name);
  };

  // ---------------- ejecución de un plugin ----------------
  var loaded = {};

  /** Compila el plugin una vez y devuelve su getStreams. */
  function load(key, code) {
    if (loaded[key]) return loaded[key];
    var module = { exports: {} };
    var fn = new Function('module', 'exports', 'require', 'fetch',
      code + '\n;return (module.exports && module.exports.getStreams) || (typeof getStreams === "function" ? getStreams : null);');
    var getStreams = fn(module, module.exports, window.require, window.fetch);
    if (typeof getStreams !== 'function') throw new Error('El plugin no exporta getStreams');
    loaded[key] = getStreams;
    return getStreams;
  }

  window.__forget = function (key) { delete loaded[key]; };

  window.__runPlugin = function (callId, key, code, tmdbId, mediaType, season, episode) {
    try {
      var gs = load(key, code);
      Promise.resolve(gs(String(tmdbId), mediaType, season, episode))
        .then(function (res) { NuvioBridge.done(callId, JSON.stringify(Array.isArray(res) ? res : [])); })
        .catch(function (e) { NuvioBridge.fail(callId, String((e && e.message) || e)); });
    } catch (e) {
      NuvioBridge.fail(callId, String((e && e.message) || e));
    }
  };

  NuvioBridge.ready();
})();
