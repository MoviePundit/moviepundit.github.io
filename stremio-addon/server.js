'use strict';

const http = require('node:http');
const { manifest, handleStreamRequest } = require('./addon');

const PORT = Number(process.env.PORT || 7000);

function sendJson(res, status, data, cacheSeconds = 120) {
  const cacheControl = cacheSeconds > 0 ? `public, max-age=${cacheSeconds}` : 'no-store';
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': '*',
    'Access-Control-Allow-Methods': 'GET, OPTIONS',
    'Cache-Control': cacheControl,
  });
  res.end(JSON.stringify(data));
}

function sendLanding(res, host) {
  const proto = host && !host.startsWith('localhost') && !host.startsWith('127.0.0.1') ? 'https' : 'http';
  const manifestUrl = `${proto}://${host}/manifest.json`;
  const debugUrl = `${proto}://${host}/debug/stream/movie/tt0137523.json`;
  const stremioLink = `stremio://${host}/manifest.json`;
  const html = `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>MoviePundit — Stremio Addon</title>
  <style>
    body{margin:0;min-height:100vh;display:grid;place-items:center;background:#07070a;color:#f6f6f9;font-family:system-ui,-apple-system,sans-serif;padding:24px}
    .card{max-width:500px;width:100%;background:#111118;border:1px solid #ffffff1f;border-radius:16px;padding:28px;text-align:center}
    h1{margin:0 0 8px;font-size:26px} h1 span{color:#e50914}
    p{color:#aaaab8;line-height:1.5;font-size:14px}
    a.btn{display:inline-block;margin-top:16px;background:#e50914;color:#fff;text-decoration:none;font-weight:700;padding:12px 24px;border-radius:999px}
    code{display:block;margin-top:14px;background:#07070a;border:1px solid #ffffff1a;border-radius:10px;padding:10px;color:#f5c518;font-size:12px;word-break:break-all}
    a.dbg{display:inline-block;margin-top:12px;color:#aaaab8;font-size:12px}
  </style>
</head>
<body>
  <div class="card">
    <h1>Movie<span>Pundit</span> Addon</h1>
    <p>Waits for direct HLS/MP4/DASH stream extraction for native playback inside Stremio and logs diagnostics when no streams are found.</p>
    <a class="btn" href="${stremioLink}">Install in Stremio</a>
    <code>${manifestUrl}</code>
    <a class="dbg" href="${debugUrl}">View debug logs (sample movie)</a>
  </div>
</body>
</html>`;
  res.writeHead(200, {
    'Content-Type': 'text/html; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
  });
  res.end(html);
}

const server = http.createServer(async (req, res) => {
  if (req.method === 'OPTIONS') {
    res.writeHead(204, {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Headers': '*',
      'Access-Control-Allow-Methods': 'GET, OPTIONS',
    });
    res.end();
    return;
  }

  const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
  const path = url.pathname;
  const debugQuery = url.searchParams.get('debug') === '1';

  if (path === '/' || path === '/index.html') {
    sendLanding(res, req.headers.host || `127.0.0.1:${PORT}`);
    return;
  }

  if (path === '/health') {
    sendJson(res, 200, { ok: true, addon: manifest.id, version: manifest.version }, 0);
    return;
  }

  if (path === '/manifest.json') {
    sendJson(res, 200, manifest, 120);
    return;
  }

  const debugMatch = path.match(/^\/debug\/stream\/(movie|series)\/([^/]+)\.json$/);
  if (debugMatch) {
    try {
      const [, type, rawId] = debugMatch;
      const result = await handleStreamRequest(type, rawId, process.env, { debug: true });
      sendJson(res, 200, result, 0);
    } catch (err) {
      sendJson(res, 500, { streams: [], error: err?.message || 'Internal error' }, 0);
    }
    return;
  }

  const streamMatch = path.match(/^\/stream\/(movie|series)\/([^/]+)\.json$/);
  if (streamMatch) {
    try {
      const [, type, rawId] = streamMatch;
      const result = await handleStreamRequest(type, rawId, process.env, { debug: debugQuery });
      const ttl = !debugQuery && result.streams.length > 0 ? 120 : 0;
      sendJson(res, 200, result, ttl);
    } catch (err) {
      console.error('[MoviePundit Stremio] Handler error:', err);
      sendJson(res, 500, { streams: [], error: err?.message || 'Internal error' }, 0);
    }
    return;
  }

  sendJson(res, 404, { error: 'Not found' }, 0);
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`MoviePundit Stremio addon running at http://127.0.0.1:${PORT}/manifest.json`);
});
