#!/usr/bin/env python3
"""Disposable Dayflow A/B fixture. Only loopback HTTP and generated images."""
import base64
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, Request, build_opener

TITLE = "合成活動：核對兩份出貨清單"
APPS = ("org.example.inventory", "org.example.dispatch")


class Model(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_POST(self):
        assert self.path == "/v1/chat/completions"
        request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        assert request["model"] == "journey-fixture" and request["store"] is False
        evidence = request["messages"][-1]["content"]
        if not isinstance(evidence, list):
            entries = json.loads(evidence)["activities"]
            result = {"results": [{"id": entry["id"], "labels": []} for entry in entries]}
        else:
            context = json.loads(evidence[0]["text"])
            assert context["elapsed_ms"] == [0]
            continued = context["previous_card"] is not None
            result = {
                "cards": [{
                    "first_frame": 0, "last_frame": 0, "title": TITLE,
                    "summary": "在兩個 App 核對合成出貨清單。" if continued else "先核對合成庫存。",
                    "category": "work", "continue_previous": continued,
                }],
                "observations": [{
                    "frame": 0, "description": "核對合成配送紀錄" if continued else "核對合成庫存紀錄",
                }],
            }
        response = {"choices": [{"finish_reason": "stop", "message": {"content": json.dumps(result)}}]}
        body = json.dumps(response).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def docker(*args):
    return subprocess.check_output(("docker", *args), text=True).strip()


def synthetic_jpeg(color):
    image = subprocess.check_output((
        "ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"color=c={color}:s=160x120",
        "-frames:v", "1", "-threads", "1", "-f", "mjpeg", "pipe:1",
    ))
    return base64.b64encode(image).decode()


def eventually(check):
    for _ in range(100):
        try:
            result = check()
            if result:
                return result
        except (URLError, ConnectionError):
            pass
        time.sleep(.2)
    raise AssertionError("fixture service did not reach the expected state")


def run(image, variant, output):
    assert variant in ("baseline", "candidate")
    output = Path(output).resolve()
    output.mkdir(parents=True, exist_ok=True)
    project = f"pocketlog-journey-{secrets.token_hex(5)}"
    config = f"{project}-config"
    provider, api, worker = (f"{project}-{kind}" for kind in ("provider", "api", "worker"))
    script = Path(__file__).resolve()
    browser_script = script.with_name("dayflow-journey.cjs")
    isolated = ("--pull", "never", "--read-only", "--cap-drop", "ALL", "--security-opt",
                "no-new-privileges", "--cpus", "1", "--memory", "256m")
    model_env = ("-e", "POCKETLOG_AI_CONFIG_DIR=/config")
    opener = build_opener(ProxyHandler({}))

    with tempfile.TemporaryDirectory(prefix="pocketlog-journey-key-") as temporary:
        key_file = Path(temporary) / "owner"
        token = secrets.token_hex(32)
        key_file.write_text(token)
        key_file.chmod(0o444)
        docker("volume", "create", project)
        docker("volume", "create", config)
        try:
            docker("run", "-d", "--name", provider, *isolated, "-p", "127.0.0.1::8080",
                   "-v", f"{script}:/fixture.py:ro", "python:3.14-slim", "python", "/fixture.py", "serve")
            port = docker("port", provider, "8080/tcp").split(":")[-1]
            origin = f"http://127.0.0.1:{port}"
            network = ("--network", f"container:{provider}", "-v", f"{project}:/data")
            docker("run", "-d", "--name", api, *isolated, *network, *model_env, "-v", f"{config}:/config",
                   "-e", "POCKETLOG_PRIVATE_HTTP=true", "-v", f"{key_file}:/run/secrets/owner_token:ro", image)

            def request(path, method="GET", data=None, authorized=True, credential=token):
                headers = {"Content-Type": "application/json"}
                if authorized:
                    headers["Authorization"] = f"Bearer {credential}"
                req = Request(origin + path, data=json.dumps(data).encode() if data is not None else None,
                              headers=headers, method=method)
                with opener.open(req, timeout=3) as response:
                    raw = response.read()
                    return json.loads(raw) if raw else None

            workspace = eventually(lambda: request("/v1/workspace"))
            request("/v1/workspace", "PUT", {**workspace, "onboarding_version": 1})
            provider_id = request("/v1/ai", "PUT", {
                "protocol": "openai", "endpoint": "http://127.0.0.1:18088/v1/chat/completions",
                "model": "journey-fixture", "image_support": True, "response_format": "json_schema",
            })["provider_id"]
            request("/v1/ai/auto", "PUT", {"provider_id": provider_id, "enabled": True})
            device_key = request("/v1/devices", "POST", {
                "label": "合成裝置", "scope": "journal", "days": 1,
            })["token"]
            first = (int(time.time()) - 1500) * 1000
            second = first + 180_000
            window = f"from_ms={first - 1}&to_ms={second + 20_000}"
            for index, (at, app, color) in enumerate(zip((first, second), APPS, ("0x346692", "0x41845c"))):
                request("/v1/observations", "POST", {
                    "id": f"fixture-source-{index}", "at_ms": at, "app": app,
                    "text": f"合成來源 {index}", "analysis_consent": True, "image_consent": True,
                    "replay_consent": True, "screenshot": {"format": "jpeg", "base64": synthetic_jpeg(color)},
                }, credential=device_key)
            pending = request(f"/v1/timeline?{window}")
            assert not pending["cards"] and request("/v1/status")["pending_context"] == 2
            if variant == "candidate":
                assert pending["context_pending"] is True
            subprocess.run(("node", str(browser_script), origin, str(key_file), str(output), variant, "pending"),
                           check=True)

            request("/v1/activities", "POST", {"activities": [{
                "id": "fixture-gap-app", "start_ms": first + 60_000, "end_ms": first + 100_000,
                "app": "org.example.gap", "category": "learning",
            }]}, credential=device_key)
            docker("run", "-d", "--name", worker, *isolated, *network, *model_env, "-v", f"{config}:/config:ro",
                   "-e", "POCKETLOG_DAYFLOW_BATCHING=true", "--entrypoint", "pocketlog-worker", image)
            eventually(lambda: request("/v1/status")["pending_context"] == 0)
            finished = request(f"/v1/timeline?{window}")
            card, = (card for card in finished["cards"] if card["source"] == "ai")
            assert card["title"] == TITLE and (card["start_ms"], card["end_ms"]) == (first, second + 10_000)
            assert card["capture_gaps"] == [{"start_ms": first + 10_000, "end_ms": second}]
            assert all(part in card["summary"] for part in ("核對合成庫存紀錄", "核對合成配送紀錄"))
            overview = request(f"/v1/overview?{window}")
            assert next(c for c in overview["categories"] if c["category"] == "work")["duration_ms"] == 20_000
            if variant == "candidate":
                assert finished["context_pending"] is False and card["replay_linked"] is True
                assert any(c["id"] == "fixture-gap-app" for c in finished["cards"])
                path = f"/v1/replay?{window}&card_id={card['id']}"
                assert [item["app"] for item in request(path)["images"]] == list(APPS)
                try:
                    request(path, authorized=False)
                    raise AssertionError("replay scope accessible without authentication")
                except HTTPError as error:
                    assert error.code == 401
            subprocess.run(("node", str(browser_script), origin, str(key_file), str(output), variant, "finished"),
                           check=True)
            if variant == "candidate":
                request("/v1/cards", "POST", {"id": card["id"], "title": "手動校正合成標題",
                                              "summary": card["summary"], "category": card["category"]})
                assert [item["app"] for item in request(path)["images"]] == list(APPS)
                request("/v1/replay/fixture-source-0", "DELETE")
                assert [item["app"] for item in request(path)["images"]] == [APPS[1]]
            print(f"{variant}: pending → one Dayflow card, 20 s captured, 170 s gap")
        finally:
            subprocess.run(("docker", "rm", "-f", worker, api, provider), capture_output=True)
            docker("volume", "rm", project, config)


if __name__ == "__main__":
    if sys.argv[1:] == ["serve"]:
        ThreadingHTTPServer(("127.0.0.1", 18088), Model).serve_forever()
    else:
        run(*sys.argv[1:])
