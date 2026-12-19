#!/usr/bin/env python3
"""Exercise the real Android queue and a disposable loopback Rust API. No UI or grants."""
import argparse
import http.client
import http.server
import json
import os
from pathlib import Path
import re
import secrets
import socket
import subprocess
import tempfile
import threading


class Faults(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path != "/v1/collection" and not re.fullmatch(r"/v1/timeline\?from_ms=\d+&to_ms=\d+", self.path):
            return self.reply(404)
        if self.path == "/v1/collection" and len(self.server.attempts) == 6:
            self.server.probes += 1
            if self.server.probes == 1:
                return self.reply(401)
        self.forward()

    def do_POST(self):
        size = int(self.headers.get("Content-Length", "0"))
        if self.path not in ("/v1/activities", "/v1/cards") or not 0 < size <= 4096:
            return self.reply(400)
        body = self.rfile.read(size)
        if self.path == "/v1/cards":
            if self.server.probes != 2 or json.loads(body).get("id") != "sync-test-1":
                return self.reply(403)
            self.server.edits += 1
            return self.forward(body)
        index = len(self.server.attempts)
        expected = [1, 2, 2, 4, 4, 5]
        rows = json.loads(body)["activities"]
        if index >= len(expected) or len(rows) != 1 or rows[0]["id"] != f"sync-test-{expected[index]}":
            return self.reply(400)
        self.server.attempts.append(expected[index])
        if index >= 3:
            return self.reply([422, 423, 401][index - 3])
        self.forward(body)

    def forward(self, body=None):
        api = http.client.HTTPConnection("127.0.0.1", self.server.api_port, timeout=10)
        try:
            api.request(self.command, self.path, body, {
                "Content-Type": "application/json", "Authorization": "Bearer " + self.server.secret,
            })
            result = api.getresponse()
            data = result.read(512 * 1024 + 1)
            if body is not None and result.status == 200:
                self.server.receipts.append(json.loads(data)["accepted"])
                if len(self.server.receipts) == 2:
                    return self.reply(503)  # committed, but no success response reaches Android
            self.reply(result.status, data)
        finally:
            api.close()

    def reply(self, status, data=b""):
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        if status == 503:
            self.send_header("Retry-After", "3")
        self.end_headers()
        self.wfile.write(data)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="Dedicated Android emulator running the startup sandbox and its test APK")
    parser.add_argument("server", type=Path, help="Local pocketlog-server executable from cargo test")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("An isolated emulator is required")
    adb = [str(Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb"), "-s", args.serial]
    with tempfile.TemporaryDirectory() as tmp, http.server.HTTPServer(("127.0.0.1", 0), Faults) as proxy:
        proxy.attempts, proxy.receipts = [], []
        proxy.probes = proxy.edits = 0
        proxy.secret = secrets.token_hex(32)
        token = Path(tmp) / "key"
        token.write_text(proxy.secret)
        with socket.socket() as port:
            port.bind(("127.0.0.1", 0))
            proxy.api_port = port.getsockname()[1]
        env = dict(POCKETLOG_TOKEN_FILE=str(token), POCKETLOG_DATABASE=str(Path(tmp) / "fixture.sqlite"),
                   POCKETLOG_LISTEN=f"127.0.0.1:{proxy.api_port}")
        with subprocess.Popen([str(args.server.resolve())], cwd=tmp, env=env, stdout=subprocess.PIPE) as proc:
            try:
                if not proc.stdout.readline().startswith(b"PocketLog listening") or proc.poll() is not None:
                    raise RuntimeError("Disposable API failed to start")
                threading.Thread(target=proxy.serve_forever, daemon=True).start()
                port = subprocess.check_output(adb + ["reverse", "tcp:0", f"tcp:{proxy.server_port}"], text=True).strip()
                if not port.isdecimal():
                    raise RuntimeError("Expected a dynamically allocated emulator port")
                try:
                    result = subprocess.check_output(adb + ["shell", "am", "instrument", "-w", "-e", "synthetic", "yes",
                        "-e", "syncFaultPort", port, "tw.skyhong.pocketlog.sandbox.startup.test/tw.skyhong.pocketlog.UiSnapshotInstrumentation"],
                        text=True, timeout=90)
                    if ("SYNC_FAULTS_OK" not in result or proxy.receipts != [1, 1, 0]
                            or proxy.attempts != [1, 2, 2, 4, 4, 5] or (proxy.probes, proxy.edits) != (2, 1)):
                        raise RuntimeError(f"Fault fixture failed after {len(proxy.attempts)} attempts and {len(proxy.receipts)} receipts")
                    print("SYNC_FAULTS_OK commits=[1,1,0] timeline=2 partial=1 quarantine=1 pause=cleared upload401=stopped periodic401=held periodic200=restored edits=1")
                finally:
                    subprocess.run(adb + ["reverse", "--remove", "tcp:" + port], check=True)
                    proxy.shutdown()
            finally:
                proc.terminate()
                try:
                    proc.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    proc.kill()


if __name__ == "__main__":
    main()
