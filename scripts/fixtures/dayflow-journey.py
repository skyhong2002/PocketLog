#!/usr/bin/env python3
"""Disposable Dayflow refresh and replay fixture using generated captures."""
import base64
from datetime import datetime, timedelta, timezone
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
NEXT_TITLE = "合成活動：核對下週排程"
APPS = ("org.example.inventory", "org.example.dispatch")
NEXT_APP = "org.example.calendar"
MINUTE = 60_000
DAY = 24 * 60 * MINUTE


def fixture_clock(now_ms):
    # Keep the browser's entire fixture inside one UTC journal day and let all
    # samples settle relative to the real server clock.
    end = (now_ms - 16 * MINUTE) // 1000 * 1000
    day_start = (end - 4 * 60 * MINUTE) // DAY * DAY + 4 * 60 * MINUTE
    return end if end - day_start >= 10 * MINUTE else day_start - 1000


def check_clock():
    def journal_day(at):
        return (datetime.fromtimestamp(at / 1000, timezone.utc) - timedelta(hours=4)).date()

    midnight = int(datetime(2026, 12, 2, tzinfo=timezone.utc).timestamp() * 1000)
    for minute in range(24 * 60):
        now = midnight + minute * MINUTE
        clock = fixture_clock(now)
        first = clock - 10 * MINUTE
        assert journal_day(first) == journal_day(clock)
        assert now - first < DAY
        assert now - clock >= 16 * MINUTE
    print("UTC fixture day: all 1,440 wall-clock minutes verified")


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
            first_app = json.loads(evidence[1]["text"])["app"]
            descriptions = {
                APPS[0]: ["核對合成庫存紀錄"],
                APPS[1]: ["核對合成配送紀錄", "更新合成配送紀錄"],
                NEXT_APP: ["核對合成排程"],
            }[first_app]
            continued = first_app == APPS[1]
            assert context["elapsed_ms"] == ([0, 30_000] if continued else [0])
            if continued:
                assert context["previous_card"]["title"] == TITLE
            result = {
                "cards": [{
                    "first_frame": 0, "last_frame": len(descriptions) - 1,
                    "title": NEXT_TITLE if first_app == NEXT_APP else TITLE,
                    "summary": "在兩個 App 核對合成出貨清單。" if continued else descriptions[0],
                    "category": "learning" if first_app == NEXT_APP else "work",
                    "continue_previous": continued,
                }],
                "observations": [{
                    "frame": index, "description": description,
                } for index, description in enumerate(descriptions)],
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


def poll_until(check, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            result = check()
            if result:
                return result
        except (URLError, ConnectionError):
            pass
        time.sleep(.5)
    return None


def eventually(check, label, timeout=20):
    result = poll_until(check, timeout)
    if not result:
        raise AssertionError(f"{label} timed out after {timeout} seconds")
    return result


def replay_path(card, window):
    assert card["replay_linked"] is True
    return f"/v1/replay?{window}&card_id={card['id']}"


def image_ids(catalogue):
    return [item["id"] for item in catalogue["images"]]


def run(image, output):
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
        browser = None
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

            workspace = eventually(lambda: request("/v1/workspace"), "API startup")
            request("/v1/workspace", "PUT", {**workspace, "onboarding_version": 1})
            provider_id = request("/v1/ai", "PUT", {
                "protocol": "openai", "endpoint": "http://127.0.0.1:18088/v1/chat/completions",
                "model": "journey-fixture", "image_support": True, "response_format": "json_schema",
            })["provider_id"]
            request("/v1/ai/auto", "PUT", {"provider_id": provider_id, "enabled": True})
            device_key = request("/v1/devices", "POST", {
                "label": "合成裝置", "scope": "journal", "days": 1,
            })["token"]
            browser_clock = fixture_clock(time.time_ns() // 1_000_000)
            first = browser_clock - 10 * MINUTE
            second = first + 180_000
            last = first + 420_000
            window = f"from_ms={first - 1}&to_ms={browser_clock}"
            samples = (
                (first, APPS[0], "0x346692"),
                (second, APPS[1], "0x41845c"),
                (second + 30_000, APPS[1], "0x519e72"),
                (last, NEXT_APP, "0x8268a5"),
            )
            for index, (at, app, color) in enumerate(samples):
                request("/v1/observations", "POST", {
                    "id": f"fixture-source-{index}", "at_ms": at, "app": app,
                    "text": f"合成來源 {index}", "analysis_consent": True, "image_consent": True,
                    "replay_consent": True, "screenshot": {"format": "jpeg", "base64": synthetic_jpeg(color)},
                }, credential=device_key)
            pending = request(f"/v1/timeline?{window}")
            assert not pending["cards"] and pending["context_pending"] is True
            assert request("/v1/status")["pending_context"] == len(samples)
            browser = subprocess.Popen(("node", str(browser_script), origin, str(key_file), str(output),
                                        str(browser_clock)))

            def pending_in_browsers():
                assert browser.poll() is None, "browser assertions failed before worker start"
                return (key_file.parent / "browser-pending").exists()

            eventually(pending_in_browsers, "both browsers showing pending")

            request("/v1/activities", "POST", {"activities": [{
                "id": "fixture-gap-app", "start_ms": first + 60_000, "end_ms": first + 100_000,
                "app": "org.example.gap", "category": "learning",
            }]}, credential=device_key)
            docker("run", "-d", "--name", worker, *isolated, *network, *model_env, "-v", f"{config}:/config:ro",
                   "-e", "POCKETLOG_DAYFLOW_BATCHING=true", "--entrypoint", "pocketlog-worker", image)
            started = time.monotonic()
            previous_pending = len(samples)

            def queue_finished():
                nonlocal previous_pending
                assert browser.poll() is None, "browser exited before worker completion"
                count = request("/v1/status")["pending_context"]
                if count != previous_pending:
                    print(f"worker +{time.monotonic() - started:.1f}s pending={count}", flush=True)
                    previous_pending = count
                return count == 0

            # Three batches intentionally exceed the two-batch worker pass.
            # Record the old smoke deadline and keep the same worker running.
            assert not poll_until(queue_finished, timeout=20), "three batches drained inside one worker pass"
            print(f"worker +{time.monotonic() - started:.1f}s pending={previous_pending} at old deadline", flush=True)
            eventually(queue_finished, "worker queue drain", timeout=125)
            finished = request(f"/v1/timeline?{window}")
            cards = {card["title"]: card for card in finished["cards"] if card["source"] == "ai"}
            assert set(cards) == {TITLE, NEXT_TITLE}
            card = cards[TITLE]
            assert (card["start_ms"], card["end_ms"]) == (first, second + 40_000)
            assert card["capture_gaps"] == [
                {"start_ms": first + 10_000, "end_ms": second},
                {"start_ms": second + 10_000, "end_ms": second + 30_000},
            ]
            assert all(part in card["summary"] for part in ("核對合成庫存紀錄", "核對合成配送紀錄"))
            overview = request(f"/v1/overview?{window}")
            assert next(c for c in overview["categories"] if c["category"] == "work")["duration_ms"] == 30_000
            assert finished["context_pending"] is False
            assert any(c["id"] == "fixture-gap-app" for c in finished["cards"])
            path = replay_path(card, window)
            next_path = replay_path(cards[NEXT_TITLE], window)
            first_ids = [f"fixture-source-{index}" for index in range(3)]
            assert image_ids(request(path)) == first_ids
            assert image_ids(request(next_path)) == ["fixture-source-3"]
            try:
                request(path, authorized=False)
                raise AssertionError("replay scope accessible without authentication")
            except HTTPError as error:
                assert error.code == 401
            (key_file.parent / "worker-finished").touch()
            assert browser.wait(timeout=35) == 0, "browser refresh or replay assertions failed"
            request("/v1/cards", "POST", {"id": card["id"], "title": "手動校正合成標題",
                                          "summary": card["summary"], "category": card["category"]})
            assert image_ids(request(path)) == first_ids
            request("/v1/replay/fixture-source-0", "DELETE")
            assert image_ids(request(path)) == first_ids[1:]
            assert image_ids(request(next_path)) == ["fixture-source-3"]
            print("Same-page refresh passed: 30 s captured, 170 s and 20 s gaps, separate source sets")
        except Exception:
            for name in (provider, api, worker):
                subprocess.run(("docker", "logs", name), check=False)
            raise
        finally:
            if browser is not None and browser.poll() is None:
                browser.terminate()
                try:
                    browser.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    browser.kill()
                    browser.wait()
            subprocess.run(("docker", "rm", "-f", worker, api, provider), capture_output=True)
            docker("volume", "rm", project, config)


if __name__ == "__main__":
    if sys.argv[1:] == ["serve"]:
        ThreadingHTTPServer(("127.0.0.1", 18088), Model).serve_forever()
    elif sys.argv[1:] == ["--check-clock"]:
        check_clock()
    elif len(sys.argv) == 3:
        run(*sys.argv[1:])
    else:
        raise SystemExit("Usage: dayflow-journey.py IMAGE OUTPUT_DIR or --check-clock")
