#!/usr/bin/env python3
"""Disposable Dayflow refresh, replay, and legacy upgrade fixtures.

Reuse FIXTURE_NOW_MS across A/B runs for identical timestamps. Set
FIXTURE_SOURCE_RUNS to time source expansion in fresh Chromium contexts.
"""
import base64
from datetime import datetime, timedelta, timezone
import gzip
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import secrets
import sqlite3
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
BASELINE = "72e9a54943c7d5b9d2743f2f0690a35186ec370e"
LEGACY_AUTO = "合成舊卡：庫存盤點"
LEGACY_MANUAL = "手動保留的合成摘要"
LEGACY_NEW = "合成新卡：校對隔日排程"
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
            frame = json.loads(evidence[1]["text"])
            if frame["text"].startswith("legacy-"):
                title, descriptions, continued, category = legacy_draft(context, frame["text"])
                summary = descriptions[0]
            else:
                first_app = frame["app"]
                descriptions = {
                    APPS[0]: ["核對合成庫存紀錄"],
                    APPS[1]: ["核對合成配送紀錄", "更新合成配送紀錄"],
                    NEXT_APP: ["核對合成排程"],
                }[first_app]
                continued = first_app == APPS[1]
                assert context["elapsed_ms"] == ([0, 30_000] if continued else [0])
                if continued:
                    assert context["previous_card"]["title"] == TITLE
                title = NEXT_TITLE if first_app == NEXT_APP else TITLE
                category = "learning" if first_app == NEXT_APP else "work"
                summary = "在兩個 App 核對合成出貨清單。" if continued else descriptions[0]
            result = {
                "cards": [{
                    "first_frame": 0, "last_frame": len(descriptions) - 1,
                    "title": title,
                    "summary": summary,
                    "category": category,
                    "continue_previous": continued,
                    "task_key": title,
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


def legacy_draft(context, sample):
    previous = context["previous_card"]
    if sample == "legacy-auto":
        assert previous is None and context["elapsed_ms"] == [0, 30_000]
        return LEGACY_AUTO, ["盤點第一批", "盤點第二批"], False, "work"
    if sample == "legacy-auto-next":
        assert previous["title"] == LEGACY_AUTO and previous["duration_ms"] == 40_000
        assert previous["gap_ms"] == 140_000 and context["elapsed_ms"] == [0, 30_000]
        return LEGACY_AUTO, ["續接庫存盤點", "完成第三批"], True, "work"
    assert context["elapsed_ms"] == [0]
    if sample == "legacy-manual-next":
        assert previous is None, "the intervening manual edit must block continuation"
        return LEGACY_NEW, ["校對新一批排程"], False, "learning"
    assert sample == "legacy-manual"
    return "合成舊卡：排程", ["整理原排程"], False, "learning"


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


def check_legacy(request, upload, start_baseline_worker, switch_to_candidate, start_candidate_worker, wait_for_queue, now):
    stamp = now - 36 * MINUTE
    manual_at = stamp + 12 * MINUTE
    later = 180_000
    window = f"from_ms={stamp - 1}&to_ms={now}"

    def capture(name, app, at, color, *, compressed=False):
        upload(f"{name}-{at - stamp}", at, app, name, color, compressed=compressed)

    def cards():
        return request(f"/v1/timeline?{window}")["cards"]

    assert "observation_gzip" not in request("/v1/status")["api"]["capabilities"]
    try:
        capture("legacy-auto", APPS[0], stamp, "blue", compressed=True)
        raise AssertionError("baseline unexpectedly accepted gzip")
    except HTTPError as error:
        assert error.code == 400
    capture("legacy-auto", APPS[0], stamp, "blue")
    capture("legacy-auto", APPS[0], stamp + 30_000, "red")
    capture("legacy-manual", NEXT_APP, manual_at, "green")
    assert request("/v1/status")["pending_context"] == 3
    start_baseline_worker()
    wait_for_queue("baseline")
    assert request("/v1/status")["pending_context"] == 0
    auto, manual = cards()
    assert auto["title"] == LEGACY_AUTO and auto["end_ms"] == stamp + 40_000
    assert not auto.get("capture_gaps"), "baseline must save the old duration"
    assert manual["source"] == "ai"
    request("/v1/cards", "POST", {
        "id": manual["id"], "title": LEGACY_MANUAL, "summary": "保留原有手動文字", "category": "rest",
    })
    manual = cards()[1]
    assert manual["title"] == LEGACY_MANUAL and manual["source"] == "user"

    # Leave an upload queued in the old database and keep the same config and data volumes.
    switch_to_candidate(lambda: capture("legacy-auto-next", APPS[1], stamp + later, "yellow"))
    eventually(lambda: request("/v1/status")["pending_context"] == 1, "candidate opens old database")
    assert cards() == [auto, manual], "upgrade changed a saved card before analysis"
    assert "observation_gzip" in request("/v1/status")["api"]["capabilities"]
    capture("legacy-auto-next", APPS[1], stamp + later + 30_000, "orange", compressed=True)
    capture("legacy-manual-next", NEXT_APP, manual_at + later, "purple")
    assert request("/v1/status")["pending_context"] == 3
    start_candidate_worker()
    wait_for_queue("candidate")
    assert request("/v1/status")["pending_context"] == 0

    extended, retained, separate = cards()
    assert extended["id"] == auto["id"] and extended["title"] == LEGACY_AUTO
    assert (extended["start_ms"], extended["end_ms"]) == (stamp, stamp + later + 40_000)
    assert extended["capture_gaps"] == [
        {"start_ms": stamp + 40_000, "end_ms": stamp + later},
        {"start_ms": stamp + later + 10_000, "end_ms": stamp + later + 30_000},
    ]
    overview = request(f"/v1/overview?{window}")
    assert next(c for c in overview["categories"] if c["category"] == "work")["duration_ms"] == 60_000
    assert "續接庫存盤點" in extended["summary"]
    assert not extended.get("replay_linked"), "a partial source map would hide earlier frames"
    replay = f"/v1/replay?from_ms={stamp}&to_ms={extended['end_ms']}"
    assert image_ids(request(replay)) == ["legacy-auto-0", "legacy-auto-30000",
                                         "legacy-auto-next-180000", "legacy-auto-next-210000"]
    assert retained == manual, "the edited card must stay intact"
    manual_replay = f"/v1/replay?from_ms={manual_at}&to_ms={manual['end_ms']}"
    assert image_ids(request(manual_replay)) == ["legacy-manual-720000"]
    assert separate["title"] == LEGACY_NEW and separate["id"] != manual["id"]
    assert separate["start_ms"] == manual_at + later and separate["app"] == manual["app"]
    assert image_ids(request(replay_path(separate, window))) == ["legacy-manual-next-900000"]
    print("Legacy upgrade passed: baseline worker saved both old cards; candidate drained old and new uploads.")
    print("Old server rejected gzip with HTTP 400; upgraded server accepted both gzip and old-client JSON.")
    print("Auto card kept ID, 40 s stored coverage and 20 s new coverage, with 140 s and 20 s gaps.")
    print("Manual title, text, category, time and replay preserved; same-app capture got a separate card and scoped source.")


def probe_status_queue(request, phase):
    started = time.monotonic()
    previous = None
    old_deadline = False
    probes = 0
    while time.monotonic() - started < 130:
        probes += 1
        try:
            count = request("/v1/status")["pending_context"]
        except URLError as error:
            print(f"{phase} HTTP probe {probes}: {getattr(error, 'code', type(error).__name__)}", flush=True)
        else:
            elapsed = time.monotonic() - started
            if count != previous:
                print(f"{phase} +{elapsed:.2f}s HTTP probe {probes}: pending={count}", flush=True)
                previous = count
            if not count:
                return
            if elapsed >= 20 and not old_deadline:
                print(f"{phase} +{elapsed:.2f}s: pending={count} at former 20s limit", flush=True)
                old_deadline = True
        time.sleep(.5)
    raise AssertionError(f"{phase}: pending after 130s of status probes")


def seed_focus(request, clock):
    start = clock - 6 * MINUTE
    samples = [
        ("reader", "org.example.reader", "work", 0, 20),
        ("maps", "org.example.maps", "learning", 60, 30),
        ("notes", "org.example.notes", "rest", 120, 15),
        ("music-first", "org.example.music", "learning", 180, 20),
        ("music-second", "org.example.music", "rest", 240, 30),
        ("mail", "org.example.mail", "work", 300, 25),
    ]
    samples.extend((f"dense-{index}", f"org.example.dense{index}", "work", 326 + index, 1)
                   for index in range(24))
    request("/v1/activities", "POST", {"activities": [{
        "id": sample, "app": app, "category": category,
        "start_ms": start + offset * 1000, "end_ms": start + (offset + duration) * 1000,
    } for sample, app, category, offset, duration in samples]})


def run(image, output=None, baseline=None, focus=False, status_probes=False):
    if baseline:
        label = '{{index .Config.Labels "org.opencontainers.image.revision"}}'
        assert docker("image", "inspect", "--format", label, baseline) == BASELINE
    else:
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
            def start_api(tag):
                docker("run", "-d", "--name", api, *isolated, *network, *model_env, "-v", f"{config}:/config",
                       "-e", "POCKETLOG_PRIVATE_HTTP=true", "-v", f"{key_file}:/run/secrets/owner_token:ro", tag)

            def start_worker(tag):
                docker("run", "-d", "--name", worker, *isolated, *network, *model_env, "-v", f"{config}:/config:ro",
                       "-e", "POCKETLOG_DAYFLOW_BATCHING=true", "--entrypoint", "pocketlog-worker", tag)

            start_api(baseline or image)

            def request(path, method="GET", data=None, authorized=True, credential=token, compressed=False):
                headers = {"Content-Type": "application/json"}
                if authorized:
                    headers["Authorization"] = f"Bearer {credential}"
                raw = json.dumps(data).encode() if data is not None else None
                if compressed:
                    headers["Content-Encoding"] = "gzip"
                    raw = gzip.compress(raw)
                req = Request(origin + path, data=raw, headers=headers, method=method)
                with opener.open(req, timeout=3) as response:
                    raw = response.read()
                    return json.loads(raw) if raw else None

            workspace = eventually(lambda: request("/v1/workspace"), "API startup")
            request("/v1/workspace", "PUT", {**workspace, "onboarding_version": 1})
            now = int(os.environ.get("FIXTURE_NOW_MS", time.time_ns() // 1_000_000))
            if focus:
                clock = fixture_clock(now)
                seed_focus(request, clock)
                subprocess.run(("node", str(script.with_name("dayflow-focus.cjs")), origin,
                                str(key_file), str(output), str(clock)), check=True)
                return
            provider_id = request("/v1/ai", "PUT", {
                "protocol": "openai", "endpoint": "http://127.0.0.1:18088/v1/chat/completions",
                "model": "journey-fixture", "image_support": True, "response_format": "json_schema",
            })["provider_id"]
            request("/v1/ai/auto", "PUT", {"provider_id": provider_id, "enabled": True})
            device_key = request("/v1/devices", "POST", {
                "label": "合成裝置", "scope": "journal", "days": 1,
            })["token"]

            def upload(sample_id, at, app, sample, color, *, compressed=False):
                request("/v1/observations", "POST", {
                    "id": sample_id, "at_ms": at, "app": app, "text": sample,
                    "analysis_consent": True, "image_consent": True, "replay_consent": True,
                    "screenshot": {"format": "jpeg", "base64": synthetic_jpeg(color)},
                }, credential=device_key, compressed=compressed)

            if baseline:
                def switch_to_candidate(queue_before):
                    docker("rm", "-f", worker)
                    queue_before()
                    docker("rm", "-f", api)
                    start_api(image)

                def wait_for_queue(phase):
                    if status_probes:
                        try:
                            probe_status_queue(request, phase)
                        finally:
                            print(f"{phase} worker log:", flush=True)
                            subprocess.run(("docker", "logs", worker), check=True)
                        return
                    # Status requests also run retention writes. Observe the worker
                    # through an independent SQLite reader, then verify the HTTP projection.
                    docker("run", "--rm", *isolated, "--network", "none", "-v", f"{project}:/data:ro",
                           "-v", f"{script}:/fixture.py:ro", "python:3.14-slim",
                           "python", "/fixture.py", "--wait-for-queue")

                check_legacy(request, upload, lambda: start_worker(baseline),
                             switch_to_candidate, lambda: start_worker(image), wait_for_queue, now)
                return
            browser_clock = fixture_clock(now)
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
                upload(f"fixture-source-{index}", at, app, f"合成來源 {index}", color)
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
            start_worker(image)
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
    elif sys.argv[1:] == ["--wait-for-queue"]:
        with sqlite3.connect("file:/data/pocketlog.sqlite?mode=ro", uri=True) as db:
            eventually(lambda: db.execute("SELECT COUNT(*) FROM observations WHERE processed=0").fetchone()[0] == 0,
                       "worker queue on the disposable volume")
    elif len(sys.argv) == 4 and sys.argv[1] in ("--legacy", "--legacy-http"):
        run(sys.argv[3], baseline=sys.argv[2], status_probes=sys.argv[1] == "--legacy-http")
    elif len(sys.argv) == 4 and sys.argv[1] == "--focus":
        run(sys.argv[2], sys.argv[3], focus=True)
    elif len(sys.argv) == 3:
        run(*sys.argv[1:])
    else:
        raise SystemExit("Usage: dayflow-journey.py IMAGE OUTPUT_DIR | --focus IMAGE OUTPUT_DIR | "
                         "--legacy[\u002dhttp] BASELINE_IMAGE IMAGE | --check-clock")
