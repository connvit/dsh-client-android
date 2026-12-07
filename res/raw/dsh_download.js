// Мост загрузок DSH Client.
//
// Веб-интерфейс DSH сохраняет файл так: fetch -> Blob -> URL.createObjectURL ->
// клик по <a download>. В WebView это даёт blob:-адрес, который снаружи не открыть,
// поэтому перехватываем клик и забираем байты сами, кусками, через Java-мост.
(function () {
  if (window.__dshDownloadBridge) return;
  window.__dshDownloadBridge = true;

  var CHUNK = 480 * 1024;          // кратно 3, чтобы base64 не рвался посреди байта
  var native = function () { return window.DSHNative || null; };

  function base64(bytes) {
    var out = '';
    var STEP = 0x8000;
    for (var i = 0; i < bytes.length; i += STEP) {
      out += String.fromCharCode.apply(null, bytes.subarray(i, i + STEP));
    }
    return btoa(out);
  }

  function fail(reason) {
    var api = native();
    if (api && api.fail) {
      try { api.fail(String(reason || 'неизвестная ошибка')); } catch (e) { /* мост мог умереть */ }
    }
  }

  async function pull(url, name) {
    var api = native();
    if (!api) return;
    var response;
    try {
      response = await fetch(url, { credentials: 'include', cache: 'no-store' });
    } catch (e) {
      fail((e && e.message) || 'сеть недоступна');
      return;
    }
    if (!response.ok) {
      fail('HTTP ' + response.status);
      return;
    }
    var mime = response.headers.get('content-type') || '';
    if (!api.begin(name || '', mime)) {
      fail('не удалось создать файл');
      return;
    }

    if (!response.body || typeof response.body.getReader !== 'function') {
      try {
        var all = new Uint8Array(await response.arrayBuffer());
        if (all.length) api.chunk(base64(all));
        api.end();
      } catch (e) {
        fail((e && e.message) || 'чтение не удалось');
      }
      return;
    }

    var reader = response.body.getReader();
    var carry = new Uint8Array(0);
    try {
      for (;;) {
        var step = await reader.read();
        if (step.done) break;
        var value = step.value;
        if (!value || !value.length) continue;
        var merged = new Uint8Array(carry.length + value.length);
        merged.set(carry, 0);
        merged.set(value, carry.length);
        var offset = 0;
        // CHUNK делится на 3, поэтому границы base64 не рвутся посреди символа
        while (merged.length - offset >= CHUNK) {
          api.chunk(base64(merged.subarray(offset, offset + CHUNK)));
          offset += CHUNK;
        }
        carry = merged.slice(offset, merged.length);
      }
      if (carry.length) api.chunk(base64(carry));
      api.end();
    } catch (e) {
      fail((e && e.message) || 'поток прервался');
    }
  }

  function intercept(event) {
    try {
      var target = event.target;
      var anchor = target && target.closest ? target.closest('a[download]') : null;
      if (!anchor || !anchor.href) return;
      var href = anchor.href;
      var isBlob = href.indexOf('blob:') === 0;
      var isHttp = href.indexOf('http:') === 0 || href.indexOf('https:') === 0;
      if (!isBlob && !isHttp) return;
      var name = anchor.getAttribute('download') || '';
      event.preventDefault();
      event.stopPropagation();
      var api = native();
      if (!api) return;
      if (isHttp) {
        if (api.saveUrl) api.saveUrl(href, name);
        return;
      }
      pull(href, name);
    } catch (e) {
      // пусть тогда сработает штатный путь WebView
    }
  }

  document.addEventListener('click', intercept, true);
})();
