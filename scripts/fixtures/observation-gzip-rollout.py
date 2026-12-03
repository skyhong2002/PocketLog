#!/usr/bin/env python3
"""Check a cached observation upload across three API images and one disposable journal."""
import argparse
import gzip
import json
from pathlib import Path
import secrets
import subprocess
import tempfile
import time
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener


def docker(*args):
    return subprocess.check_output(("docker", *args), text=True).strip()


def check_rollout(main, candidate, pre_gzip):
    name = f"pocketlog-gzip-{secrets.token_hex(6)}"
    token = secrets.token_hex(32)
    opener = build_opener(ProxyHandler({}))
    now = time.time_ns() // 1_000_000
    origin = None

    def request(path, body=None, compressed=False):
        headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
        if compressed:
            headers["Content-Encoding"] = "gzip"
        try:
            with opener.open(Request(origin + path, data=body, headers=headers), timeout=3) as response:
                raw = response.read()
                return response.status, json.loads(raw) if raw else None
        except HTTPError as error:
            with error:
                return error.code, None

    def switch(image):
        nonlocal origin
        if origin is not None:
            docker("rm", "-f", name)
            origin = None
        docker("run", "-d", "--name", name, "--pull", "never", "--read-only",
               "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--cpus", "2",
               "--memory", "256m", "-p", "127.0.0.1::8080", "-v", f"{name}:/data",
               "-v", f"{token_file}:/run/secrets/owner_token:ro", image)
        port = docker("port", name, "8080/tcp").rsplit(":", 1)[1]
        origin = f"http://127.0.0.1:{port}"
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            try:
                if request("/healthz")[0] == 200:
                    return
            except OSError:
                pass
            time.sleep(.2)
        subprocess.run(("docker", "logs", name), check=False)
        raise AssertionError(f"{image} did not become healthy")

    def status(advertises, count):
        code, state = request("/v1/status")
        assert code == 200, code
        assert ("observation_gzip" in state["api"]["capabilities"]) == advertises
        assert state["pending_context"] == count, state["pending_context"]

    def observation(identifier):
        # Upload validates opaque image bytes; this transport test runs without a worker.
        return json.dumps({"id": identifier, "at_ms": now, "app": "org.example.rollout",
                           "text": "Synthetic observation", "analysis_consent": True,
                           "image_consent": True, "jpeg_base64": "Aa0/" * 3000}).encode()

    def upload(body, code=204, *, compressed=True):
        actual, _ = request("/v1/observations", body, compressed)
        assert actual == code, f"expected {code}, got {actual} (gzip={compressed})"

    label = '{{.Id}} {{index .Config.Labels "org.opencontainers.image.revision"}}'
    for phase, image in (("Main", main), ("Candidate", candidate), ("Pre-gzip", pre_gzip)):
        print(f"{phase} image: {docker('image', 'inspect', '--format', label, image)}", flush=True)

    with tempfile.TemporaryDirectory(prefix="pocketlog-gzip-") as temporary:
        token_file = Path(temporary) / "owner_token"
        token_file.write_text(token)
        token_file.chmod(0o444)
        docker("volume", "create", name)
        try:
            first = gzip.compress(observation("cached-main"), mtime=0)
            forward = gzip.compress(observation("cached-forward"), mtime=0)
            rollback = gzip.compress(observation("cached-rollback"), mtime=0)
            older = observation("pre-gzip-fallback")
            older_compressed = gzip.compress(older, mtime=0)

            switch(main)
            status(True, 0)
            upload(first)
            status(True, 1)
            print("Main: advertised gzip; cached request returned HTTP 204.", flush=True)

            switch(candidate)
            upload(first)
            upload(forward)
            status(True, 2)
            print("Roll-forward: replay and fresh cached gzip both returned HTTP 204.", flush=True)

            switch(main)
            upload(forward)
            upload(rollback)
            status(True, 3)
            print("Rollback to gzip-capable main: replay and fresh cached gzip both returned HTTP 204.", flush=True)

            switch(pre_gzip)
            status(False, 3)
            upload(older_compressed, 400)
            status(False, 3)
            upload(older, compressed=False)
            status(False, 4)
            print("Rollback to pre-gzip: cached gzip returned HTTP 400; identical plain JSON returned HTTP 204.", flush=True)

            switch(candidate)
            upload(rollback)
            upload(older_compressed)
            status(True, 4)
            upload(gzip.compress(observation("cached-recovery"), mtime=0))
            status(True, 5)
            print("Roll-forward again: replay stayed idempotent and fresh gzip returned HTTP 204.", flush=True)
        finally:
            subprocess.run(("docker", "rm", "-f", name), stdout=subprocess.DEVNULL,
                           stderr=subprocess.DEVNULL, check=False)
            docker("volume", "rm", name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("main")
    parser.add_argument("candidate")
    parser.add_argument("pre_gzip")
    args = parser.parse_args()
    check_rollout(args.main, args.candidate, args.pre_gzip)
