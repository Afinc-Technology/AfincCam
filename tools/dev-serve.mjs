// Serve os assets do app (receiver/control) direto da pasta, para iterar sem recompilar o APK.
// A pagina conecta no telefone com ?host=127.0.0.1:8080.   Uso: node dev-serve.mjs [porta=8090]
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
const dir = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'app', 'src', 'main', 'assets');
const port = +(process.argv[2] || 8090);
http.createServer((req, res) => {
  const name = path.basename(new URL(req.url, 'http://x').pathname) || 'receiver.html';
  const file = path.join(dir, name);
  if (!fs.existsSync(file)) { res.writeHead(404); return res.end(); }
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(fs.readFileSync(file));
}).listen(port, '127.0.0.1', () => console.log('dev-serve em http://127.0.0.1:' + port));
