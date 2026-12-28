/**
 * Centralized fetch() client for Spring Boot REST APIs.
 * Automatically attaches Spring Security CSRF header (X-XSRF-TOKEN) and handles errors safely.
 * Never fabricates responses.
 */
(function () {
  let cachedCsrfToken = null;

  function readCookie(name) {
    const parts = document.cookie ? document.cookie.split('; ') : [];
    for (const part of parts) {
      const idx = part.indexOf('=');
      if (idx > -1 && part.slice(0, idx) === name) {
        return decodeURIComponent(part.slice(idx + 1));
      }
    }
    return null;
  }

  function getCsrfToken() {
    return readCookie('XSRF-TOKEN') || cachedCsrfToken;
  }

  function setCsrfToken(token) {
    if (token) cachedCsrfToken = token;
  }

  async function request(url, options = {}) {
    const method = (options.method || 'GET').toUpperCase();
    const headers = Object.assign({}, options.headers || {});
    const isFormData = options.body instanceof FormData;

    if (!isFormData && options.body !== undefined && !headers['Content-Type']) {
      headers['Content-Type'] = 'application/json';
    }

    if (method !== 'GET' && method !== 'HEAD' && method !== 'OPTIONS') {
      let csrf = getCsrfToken();
      if (!csrf) {
        // Ensure Spring Security issues XSRF-TOKEN cookie before mutating request
        const statusRes = await fetch('/api/auth/status', { credentials: 'same-origin' });
        if (statusRes.ok) {
          const data = await statusRes.json();
          if (data.csrfToken) cachedCsrfToken = data.csrfToken;
        }
        csrf = getCsrfToken();
      }
      if (csrf) headers['X-XSRF-TOKEN'] = csrf;
    }

    const fetchOpts = {
      method,
      headers,
      credentials: 'same-origin',
    };
    if (options.body !== undefined) {
      fetchOpts.body = isFormData ? options.body : JSON.stringify(options.body);
    }

    const response = await fetch(url, fetchOpts);

    if (options.rawResponse) {
      if (!response.ok) {
        if (response.status === 401 && !url.startsWith('/api/auth/')) {
          window.location.href = '/index.html';
        }
        throw await parseError(response);
      }
      return response;
    }

    const contentType = response.headers.get('content-type') || '';
    const isJson = contentType.includes('application/json');
    const data = isJson ? await response.json().catch(() => null) : null;

    if (!response.ok) {
      if (response.status === 401 && !url.startsWith('/api/auth/')) {
        window.location.href = '/index.html';
      }
      const err = new Error((data && data.error) || `Request failed (HTTP ${response.status}).`);
      err.status = response.status;
      err.code = data && data.code ? data.code : 'HTTP_ERROR';
      err.details = data && data.details ? data.details : null;
      throw err;
    }

    return data;
  }

  async function parseError(response) {
    const contentType = response.headers.get('content-type') || '';
    let data = null;
    if (contentType.includes('application/json')) {
      data = await response.json().catch(() => null);
    }
    const err = new Error((data && data.error) || `Download failed (HTTP ${response.status}).`);
    err.status = response.status;
    err.code = data && data.code ? data.code : 'HTTP_ERROR';
    return err;
  }

  window.API = {
    request,
    setCsrfToken,
    get: (url) => request(url, { method: 'GET' }),
    post: (url, body) => request(url, { method: 'POST', body }),
    put: (url, body) => request(url, { method: 'PUT', body }),
    patch: (url, body) => request(url, { method: 'PATCH', body }),
    del: (url) => request(url, { method: 'DELETE' }),
    upload: (url, formData) => request(url, { method: 'POST', body: formData }),
    download: async (url, fallbackFilename) => {
      const res = await request(url, { method: 'GET', rawResponse: true });
      const blob = await res.blob();
      const disp = res.headers.get('content-disposition') || '';
      let filename = fallbackFilename;
      const utf8Match = /filename\*=UTF-8''([^;]+)/i.exec(disp);
      const asciiMatch = /filename="([^"]+)"/i.exec(disp);
      if (utf8Match && utf8Match[1]) filename = decodeURIComponent(utf8Match[1]);
      else if (asciiMatch && asciiMatch[1]) filename = asciiMatch[1];

      const objectUrl = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = objectUrl;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(objectUrl), 1500);
      return filename;
    },
  };
})();
