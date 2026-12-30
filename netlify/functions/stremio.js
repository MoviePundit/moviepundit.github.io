'use strict';

const { manifest, handleStreamRequest } = require('../../stremio-addon/addon');

const CORS_HEADERS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': '*',
  'Access-Control-Allow-Methods': 'GET, OPTIONS',
};

function jsonResponse(statusCode, body) {
  return {
    statusCode,
    headers: {
      ...CORS_HEADERS,
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'public, max-age=120',
    },
    body: JSON.stringify(body),
  };
}

function landingResponse(host) {
  const cleanHost = host || 'moviepundit.netlify.app';
  const manifestUrl = `https://${cleanHost}/stremio/manifest.json`;
  const stremioLink = `stremio://${cleanHost}/stremio/manifest.json`;
  const html = `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>MoviePundit — Stremio Addon</title>
  <style>
    body{margin:0;min-height:100vh;display:grid;place-items:center;background:#07070a;color:#f6f6f9;font-family:system-ui,-apple-system,sans-serif;padding:24px}
    .card{max-width:480px;width:100%;background:#111118;border:1px solid #ffffff1f;border-radius:16px;padding:28px;text-align:center}
    h1{margin:0 0 8px;font-size:26px} h1 span{color:#e50914}
    p{color:#aaaab8;line-height:1.5;font-size:14px}
    a.btn{display:inline-block;margin-top:16px;background:#e50914;color:#fff;text-decoration:none;font-weight:700;padding:12px 24px;border-radius:999px}
    code{display:block;margin-top:16px;background:#07070a;border:1px solid #ffffff1a;border-radius:10px;padding:10px;color:#f5c518;font-size:12px;word-break:break-all}
  </style>
</head>
<body>
  <div class="card">
    <h1>Movie<span>Pundit</span> Addon</h1>
    <p>Combines best-effort direct HLS/MP4 stream extraction with guaranteed multi-server fallback links for Stremio.</p>
    <a class="btn" href="${stremioLink}">Install in Stremio</a>
    <code>${manifestUrl}</code>
  </div>
</body>
</html>`;
  return {
    statusCode: 200,
    headers: {
      ...CORS_HEADERS,
      'Content-Type': 'text/html; charset=utf-8',
    },
    body: html,
  };
}

function normalizePath(rawPath) {
  let p = String(rawPath || '/');
  p = p.replace(/^\/\.netlify\/functions\/stremio/, '');
  p = p.replace(/^\/stremio/, '');
  if (!p.startsWith('/')) p = `/${p}`;
  return p;
}

exports.handler = async (event) => {
  if (event.httpMethod === 'OPTIONS') {
    return { statusCode: 204, headers: CORS_HEADERS, body: '' };
  }

  const path = normalizePath(event.path);
  const host = (event.headers && (event.headers['x-forwarded-host'] || event.headers.host)) || 'moviepundit.netlify.app';

  if (path === '/' || path === '/index.html') {
    return landingResponse(host);
  }

  if (path === '/health') {
    return jsonResponse(200, { ok: true, addon: manifest.id, version: manifest.version });
  }

  if (path === '/manifest.json') {
    return jsonResponse(200, manifest);
  }

  const streamMatch = path.match(/^\/stream\/(movie|series)\/([^/]+)\.json$/);
  if (streamMatch) {
    try {
      const [, type, rawId] = streamMatch;
      const result = await handleStreamRequest(type, rawId, process.env);
      return jsonResponse(200, result);
    } catch (err) {
      return jsonResponse(500, { streams: [], error: err?.message || 'Internal error' });
    }
  }

  return jsonResponse(404, { error: 'Not found', path });
};
