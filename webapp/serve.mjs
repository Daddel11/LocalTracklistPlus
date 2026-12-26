import { createServer } from 'node:http';
import { createReadStream } from 'node:fs';
import { stat } from 'node:fs/promises';
import { extname, join, normalize, resolve, sep } from 'node:path';
import { spawn } from 'node:child_process';
import { ensureSidecarFiles, sidecarCommand } from './sidecar/setup.mjs';

const SIDECAR_PORT = Number(process.env.SIDECAR_PORT) || 8099;
const sidecarBase = `http://127.0.0.1:${SIDECAR_PORT}`;
let sidecar = null;
let sidecarStarting = null;

function startSidecar() {
  if (sidecarStarting) return sidecarStarting;
  sidecarStarting = (async () => {
    try {
      await ensureSidecarFiles((line) => console.log(line));
      const { command, args } = sidecarCommand();
      sidecar = spawn(command, args, { stdio: ['ignore', 'inherit', 'inherit'] });
      sidecar.on('exit', (code) => {
        console.error(`NewPipe-Sidecar beendet (${code ?? 'signal'}).`);
        sidecar = null;
      });
      await new Promise((resolveReady, reject) => {
        const started = Date.now();
        const poll = setInterval(async () => {
          if (!sidecar) { clearInterval(poll); reject(new Error('Sidecar exited')); return; }
          try {
            const response = await fetch(`${sidecarBase}/health`);
            if (response.ok) { clearInterval(poll); resolveReady(); return; }
          } catch { /* not listening yet */ }
          if (Date.now() - started > 30000) { clearInterval(poll); reject(new Error('Sidecar timeout')); }
        }, 300);
      });
      console.log(`NewPipe-Sidecar bereit auf ${sidecarBase}`);
    } catch (error) {
      console.error(`NewPipe-Sidecar nicht verfügbar: ${error.message}`);
      console.error('YouTube-Import und -Wiedergabe funktionieren erst, wenn Java 21+ installiert ist.');
    }
  })();
  return sidecarStarting;
}

async function youtubeProxy(request, response, pathname) {
  const query = new URL(request.url, `http://${request.headers.host || host}`).searchParams;
  if (pathname === '/api/yt/search') {
    const q = (query.get('q') || '').trim();
    if (!q || q.length > 512) { response.writeHead(400).end('Bad query'); return; }
    return forward(`${sidecarBase}/search?q=${encodeURIComponent(q)}`, response);
  }
  const video = (query.get('v') || '').trim();
  if (!/^[A-Za-z0-9_-]{11}$/.test(video)) { response.writeHead(400).end('Bad video id'); return; }
  return forward(`${sidecarBase}/resolve?v=${encodeURIComponent(video)}`, response);
}

async function forward(url, response) {
  try {
    const upstream = await fetch(url);
    const body = await upstream.text();
    response.writeHead(upstream.status, {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'no-store',
    }).end(body);
  } catch (error) {
    response.writeHead(503, { 'Content-Type': 'application/json; charset=utf-8' })
      .end(JSON.stringify({ error: `Sidecar nicht erreichbar: ${error.message}` }));
  }
}

async function shutdown() {
  sidecar?.kill();
  process.exit(0);
}
process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);

const root = resolve(process.cwd());
let port = Number(process.env.PORT) || 8080;
const explicitPort = Boolean(process.env.PORT);
const host = process.env.HOST || '127.0.0.1';

const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
};

const server = createServer(async (request, response) => {
  try {
    const parsed = new URL(request.url, `http://${request.headers.host || host}`);
    const pathname = decodeURIComponent(parsed.pathname);
    if (pathname.startsWith('/api/yt/')) {
      await youtubeProxy(request, response, pathname);
      return;
    }
    const file = normalize(join(root, pathname === '/' ? '/index.html' : pathname));
    if (!file.startsWith(root + sep)) {
      response.writeHead(403).end('Forbidden');
      return;
    }
    const info = await stat(file);
    if (info.isDirectory()) {
      response.writeHead(404).end('Not found');
      return;
    }
    response.writeHead(200, {
      'Content-Type': TYPES[extname(file).toLowerCase()] || 'application/octet-stream',
      'Content-Length': info.size,
      'Cache-Control': 'no-cache',
    });
    createReadStream(file).pipe(response);
  } catch {
    response.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' }).end('Not found');
  }
});

server.on('listening', () => {
  console.log(`LocalTracklist läuft auf http://${host}:${port}`);
  console.log('Für den dauerhaften Ordnerzugriff Chrome oder Edge verwenden.');
  startSidecar();
});

const start = () => server.listen(port, host);

server.on('error', (error) => {
  if (error.code === 'EADDRINUSE' && !explicitPort && port < 8100) {
    port += 1;
    start();
    return;
  }
  console.error(error.message);
  process.exit(1);
});

start();
