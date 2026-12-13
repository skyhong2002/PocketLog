"""Loopback-only synthetic test authentication, not a website sign-in flow.
Uses the real dev API for all journal reads and edits; serves the current web source.
The disposable key is read from a private file, never a URL or request log.
"""
import argparse
import mimetypes
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
from urllib.error import HTTPError, URLError

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--backend-port', type=int, choices=[18792, 18794], required=True)
parser.add_argument('--port', type=int, choices=[18796, 18798], required=True)
parser.add_argument('--token-file', type=Path, required=True)
parser.add_argument('--delay-first-day', action='store_true', help='Delay the first timeline response for the emulator navigation check')
parser.add_argument('--web-root', type=Path, default=Path(__file__).resolve().parents[2] / 'server/web')
args = parser.parse_args()
root = args.web_root.resolve()
key = args.token_file.read_text().strip()
if len(key) != 64 or any(c not in '0123456789abcdef' for c in key):
    raise ValueError('Disposable dev key required')

first_day = threading.Lock()

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass
    def do_GET(self):
        if urlsplit(self.path).path.startswith('/v1/'):
            return self.proxy()
        path = root / (urlsplit(self.path).path.lstrip('/') or 'index.html')
        if not path.is_file() or root not in path.resolve().parents:
            return self.send_error(404)
        self.reply(200, path.read_bytes(), mimetypes.guess_type(path)[0] or 'application/octet-stream')
    def do_POST(self):
        if urlsplit(self.path).path != '/v1/cards':
            return self.send_error(405)
        self.proxy()
    def proxy(self):
        size = int(self.headers.get('Content-Length', 0))
        if not 0 <= size <= 65536:
            return self.send_error(413)
        request = Request(f'http://127.0.0.1:{args.backend_port}' + self.path,
                          data=self.rfile.read(size) if size else None, method=self.command,
                          headers={'Authorization': 'Bearer ' + key, 'Content-Type': 'application/json'})
        try:
            with urlopen(request, timeout=10) as response:
                data = response.read()
                if args.delay_first_day and urlsplit(self.path).path == '/v1/timeline' and first_day.acquire(blocking=False):
                    time.sleep(6)
                self.reply(response.status, data, response.headers.get('Content-Type', 'application/json'))
        except HTTPError as error:
            self.reply(error.code, error.read(), 'application/json')
        except URLError:
            self.reply(503, b'{}', 'application/json')
    def reply(self, status, body, mime):
        self.send_response(status)
        self.send_header('Content-Type', mime)
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        self.wfile.write(body)

ThreadingHTTPServer(('127.0.0.1', args.port), Handler).serve_forever()
