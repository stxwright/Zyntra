#!/usr/bin/env python3
"""Small CLI for the ZYNTRA debug automation ContentProvider.

This is a reference bridge for an external emulator/LLM controller. It uses only adb and the
Android ContentProvider already in the app; there is no network service and no extra runtime.

Usage:
  python3 tools/automation/zyntra_automation.py status
  python3 tools/automation/zyntra_automation.py inspect --no-elements
  python3 tools/automation/zyntra_automation.py execute --actions-file /tmp/actions.json
  python3 tools/automation/zyntra_automation.py screenshot --format jpeg
  python3 tools/automation/zyntra_automation.py coverage
  python3 tools/automation/zyntra_automation.py measure
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shlex
import subprocess
import sys
import tempfile
import time
import uuid
from pathlib import Path
from typing import Any

PACKAGE = os.environ.get("ZYNTRA_PACKAGE", "com.aistudio.notecraft.k7m4x2")
AUTHORITY = f"{PACKAGE}.automation"
ADB = os.environ.get("ADB", os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb")
                     if os.environ.get("ANDROID_HOME") else "adb")
SERIAL = os.environ.get("ZYNTRA_SERIAL")
INLINE = os.environ.get("ZYNTRA_INLINE") == "1"


def adb(*args: str, binary: bool = False) -> bytes | str:
    command = [ADB]
    if SERIAL:
        command.extend(["-s", SERIAL])
    command.extend(args)
    result = subprocess.run(command, capture_output=True)
    if result.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {result.stderr.decode(errors='replace')}")
    return result.stdout if binary else result.stdout.decode(errors="replace")


def launch() -> None:
    adb("shell", "am", "start", "-n", f"{PACKAGE}/com.example.MainActivity")
    # Wait for the process to settle without a coordinate tap or arbitrary UI sleep loop.
    deadline = time.time() + 15
    while time.time() < deadline:
        out = adb("shell", "dumpsys", "activity", "activities")
        if "com.example.MainActivity" in out and "ResumedActivity" in out:
            return
        time.sleep(0.25)
    raise RuntimeError("ZYNTRA MainActivity did not become resumed")


def rpc(request: dict[str, Any]) -> dict[str, Any]:
    payload = json.dumps(request, separators=(",", ":"))
    command = (
        f"content call --uri content://{AUTHORITY} --method rpc "
        f"--arg {shlex.quote(payload)}"
    )
    raw = adb("shell", command)
    # Prefer the inline response. It avoids host/guest path translation when the CLI is
    # driving a Windows emulator through adb.exe from WSL.
    inline_at = raw.find("json=")
    if inline_at >= 0:
        try:
            value, _ = json.JSONDecoder().raw_decode(raw[inline_at + 5:].lstrip())
            return value
        except json.JSONDecodeError:
            pass
    if INLINE:
        raise RuntimeError(f"No inline JSON response:\n{raw}")
    path_match = re.search(r"path=([^,}\]]+)", raw)
    if path_match:
        remote = path_match.group(1).strip()
        local = Path(tempfile.gettempdir()) / f"zyntra_{request.get('requestId', uuid.uuid4())}.json"
        adb("pull", remote, str(local))
        try:
            return json.loads(local.read_text())
        finally:
            local.unlink(missing_ok=True)
    if "error=" in raw:
        raise RuntimeError(raw.strip())
    raise RuntimeError(f"Could not parse content call output:\n{raw}")


def request(method: str, **kwargs: Any) -> dict[str, Any]:
    return {
        "version": 1,
        "requestId": uuid.uuid4().hex[:12],
        "method": method,
        **kwargs,
    }


def status() -> dict[str, Any]:
    return rpc(request("status"))


def inspect(max_elements: int = 60, elements: bool = True, notes: bool = True) -> dict[str, Any]:
    return rpc(request(
        "inspect",
        inspect={
            "includeElements": elements,
            "includeNotes": notes,
            "maxElements": max_elements,
        },
    ))


def execute(actions: list[dict[str, Any]], *, include_state: bool = False,
            idempotency_key: str | None = None, timeout_ms: int = 20000) -> dict[str, Any]:
    return rpc(request(
        "execute",
        timeoutMs=timeout_ms,
        idempotencyKey=idempotency_key,
        execute={
            "actions": actions,
            "stopOnFailure": True,
            "includeState": include_state,
        },
    ))


def screenshot(fmt: str = "jpeg", max_width: int = 720) -> dict[str, Any]:
    return rpc(request("screenshot", screenshot={
        "format": fmt, "maxWidth": max_width, "quality": 80,
    }))


def print_json(value: Any) -> None:
    json.dump(value, sys.stdout, indent=2)
    sys.stdout.write("\n")


def compact(result: dict[str, Any]) -> str:
    return (
        f"ok={result.get('ok')} screen={result.get('screen')} "
        f"rev={result.get('revision')} ms={result.get('durationMs')} "
        f"summary={result.get('summary')}"
    )


def coverage() -> None:
    """Report authored-id coverage for the current screen (no screenshots, no mutation)."""
    r = inspect(max_elements=120, elements=True)
    state = r.get("state") or {}
    elements = state.get("elements") or []
    ids = [e["id"] for e in elements]
    counts: dict[str, int] = {}
    for e in elements:
        counts[e.get("kind", "unknown")] = counts.get(e.get("kind", "unknown"), 0) + 1
    derived = [e["id"] for e in elements if e.get("stable") is False]
    duplicates = sorted({i for i in ids if ids.count(i) > 1})
    print_json({
        "screen": state.get("screen"),
        "revision": state.get("revision"),
        "elementCount": len(elements),
        "authoredOrTestTag": len(elements) - len(derived),
        "derived": len(derived),
        "derivedIds": derived[:40],
        "duplicateIds": duplicates,
        "byKind": counts,
        "truncated": state.get("truncated", False),
    })


def measure() -> None:
    """Measure the app-side layer. This is NOT an LLM end-to-end benchmark."""
    adb("shell", "am", "force-stop", PACKAGE)
    launch()
    status()
    stamp = time.strftime("%H%M%S")
    report: dict[str, Any] = {
        "environment": "Android emulator, debug APK, app-side automation only",
        "note": "No external LLM/emulator controller exists in ZYNTRA; these timings exclude LLM latency.",
        "workflows": {},
    }

    # Low-level UI path: inspect between steps, exactly what an LLM tends to do by default.
    low_calls = 0
    low_bytes = 0
    low_shots = 0
    started = time.time()
    try:
        r = inspect(elements=True)
        low_calls += 1
        low_bytes += len(json.dumps(r))
        close_id = next(
            (e["id"] for e in (r.get("state", {}).get("elements") or [])
             if e.get("label") in ("Skip", "Skip onboarding")),
            None,
        )
        if close_id:
            r = execute([{"type": "tap", "id": close_id}], include_state=True)
            low_calls += 1
            low_bytes += len(json.dumps(r))
            if not r.get("ok"):
                raise RuntimeError(r.get("summary"))
        r = execute([{"type": "tap", "id": "project.create"}], include_state=True)
        low_calls += 1
        low_bytes += len(json.dumps(r))
        if not r.get("ok"):
            raise RuntimeError(r.get("summary"))
        r = execute([{"type": "setText", "id": "project.name", "text": f"Low {stamp}"}])
        low_calls += 1
        low_bytes += len(json.dumps(r))
        if not r.get("ok"):
            raise RuntimeError(r.get("summary"))
        r = execute([
            {"type": "tap", "id": "project.create.confirm"},
            {"type": "waitFor", "condition": {"type": "screenIs", "screen": "session"}, "timeoutMs": 8000},
        ], include_state=True)
        low_calls += 1
        low_bytes += len(json.dumps(r))
        if not r.get("ok"):
            raise RuntimeError(r.get("summary"))
        r = execute([{"type": "domain", "operation": {"type": "project.save"}}])
        low_calls += 1
        low_bytes += len(json.dumps(r))
        if not r.get("ok"):
            raise RuntimeError(r.get("summary"))
        r = inspect(elements=True)
        low_calls += 1
        low_bytes += len(json.dumps(r))
        if not r.get("ok"):
            raise RuntimeError(r.get("summary"))
    except Exception as error:  # noqa: BLE001
        report["workflows"]["low_level_ui"] = {"error": str(error)}
    else:
        report["workflows"]["low_level_ui"] = {
            "rpc_calls": low_calls,
            "screenshots": low_shots,
            "response_bytes": low_bytes,
            "elapsed_s": round(time.time() - started, 3),
            "success": True,
        }

    # Batched domain path: one request replaces the UI choreography.
    high_calls = 0
    high_bytes = 0
    started = time.time()
    try:
        r = execute([
            {"type": "domain", "operation": {
                "type": "project.create", "name": f"Batch {stamp}", "bpm": 124,
            }},
            {"type": "waitFor", "condition": {"type": "screenIs", "screen": "session"}, "timeoutMs": 8000},
            {"type": "domain", "operation": {"type": "project.save"}},
        ], include_state=True, idempotency_key=f"measure-create-save-{stamp}")
        high_calls += 1
        high_bytes += len(json.dumps(r))
        if not r.get("ok"):
            raise RuntimeError(compact(r))
        r = inspect(elements=True)
        high_calls += 1
        high_bytes += len(json.dumps(r))
    except Exception as error:  # noqa: BLE001
        report["workflows"]["batched_domain"] = {"error": str(error)}
    else:
        report["workflows"]["batched_domain"] = {
            "rpc_calls": high_calls,
            "screenshots": 0,
            "response_bytes": high_bytes,
            "elapsed_s": round(time.time() - started, 3),
            "success": True,
        }

    print_json(report)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)

    sub.add_parser("status", help="Report host/screen/revision")
    p_inspect = sub.add_parser("inspect", help="Read structured UI state")
    p_inspect.add_argument("--max-elements", type=int, default=60)
    p_inspect.add_argument("--no-elements", action="store_true")
    p_inspect.add_argument("--no-notes", action="store_true")

    p_exec = sub.add_parser("execute", help="Run one batch of semantic actions")
    p_exec.add_argument("--actions", help="Inline JSON array")
    p_exec.add_argument("--actions-file", help="Path to a JSON array")
    p_exec.add_argument("--idempotency-key")
    p_exec.add_argument("--timeout-ms", type=int, default=20000)
    p_exec.add_argument("--include-state", action="store_true")

    p_shot = sub.add_parser("screenshot", help="Explicit visual fallback")
    p_shot.add_argument("--format", choices=["png", "jpeg"], default="jpeg")
    p_shot.add_argument("--max-width", type=int, default=720)

    sub.add_parser("launch", help="Launch ZYNTRA and wait for MainActivity")
    sub.add_parser("coverage", help="Report stable/derived element IDs on the current screen")
    sub.add_parser("measure", help="Measure app-side low-level vs batched workflows")

    args = parser.parse_args()
    if args.command == "launch":
        launch()
        return 0
    if args.command == "status":
        print_json(status())
    elif args.command == "inspect":
        print_json(inspect(args.max_elements, not args.no_elements, not args.no_notes))
    elif args.command == "execute":
        if args.actions_file:
            actions = json.loads(Path(args.actions_file).read_text())
        elif args.actions:
            actions = json.loads(args.actions)
        else:
            p_exec.error("provide --actions or --actions-file")
            return 2
        if not isinstance(actions, list):
            p_exec.error("actions must be a JSON array")
            return 2
        print_json(execute(actions, include_state=args.include_state,
                           idempotency_key=args.idempotency_key,
                           timeout_ms=args.timeout_ms))
    elif args.command == "screenshot":
        print_json(screenshot(args.format, args.max_width))
    elif args.command == "coverage":
        coverage()
    elif args.command == "measure":
        measure()
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:  # noqa: BLE001
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(1)
