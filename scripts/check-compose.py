#!/usr/bin/env python3
"""Fail when a Compose service declares no bound on what it may take.

    scripts/check-compose.py              check docker-compose.yml as Compose resolves it
    scripts/check-compose.py --self-test  plant two violations, and require both to be reported

Every service must carry a memory limit and a CPU limit under `deploy.resources.limits`, and
rotate its logs: a `max-size` and a `max-file` in its logging options. The service list is read
out of `docker compose config` with every profile enabled, never from a list kept here, so a
service added later is checked without anybody remembering to name it — a list would be
satisfied by exactly the service missing from it.

Hermetic: Compose resolves the file without building or pulling anything. The one required
interpolation is given a placeholder where the environment holds none, since what is checked
here is the shape of the file and not a secret.
"""

from __future__ import annotations

import copy
import json
import os
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent


def resolved() -> dict:
    env = dict(os.environ)
    env.setdefault("POSTGRES_PASSWORD", "placeholder")
    out = subprocess.run(
        ["docker", "compose", "--profile", "*", "config", "--format", "json"],
        cwd=ROOT, env=env, check=True, capture_output=True, text=True,
    )
    return json.loads(out.stdout)


def unbounded(config: dict) -> list[str]:
    """Every missing bound, one line each, naming the service and what it lacks."""
    services = config.get("services") or {}
    if not services:
        return ["Compose reported no services, so nothing could be checked"]
    found = []
    for name in sorted(services):
        service = services[name] or {}
        limits = ((service.get("deploy") or {}).get("resources") or {}).get("limits") or {}
        options = (service.get("logging") or {}).get("options") or {}
        for key, what in (("memory", "a memory limit"), ("cpus", "a CPU limit")):
            if not limits.get(key):
                found.append(f"{name}: lacks {what} (deploy.resources.limits.{key})")
        for key in ("max-size", "max-file"):
            if not options.get(key):
                found.append(f"{name}: lacks log rotation (logging.options.{key})")
    return found


def self_test(config: dict) -> int:
    """Remove one bound and add one unbounded service; both must turn the check red."""
    if unbounded(config):
        print("self-test cannot run: the file itself is already unbounded", file=sys.stderr)
        return 1
    planted = copy.deepcopy(config)
    victim = sorted(planted["services"])[0]
    del planted["services"][victim]["deploy"]["resources"]["limits"]["memory"]
    planted["services"]["planted-unbounded"] = {"image": "busybox"}
    found = unbounded(planted)
    wanted = [f"{victim}: lacks a memory limit", "planted-unbounded: lacks a memory limit"]
    missed = [w for w in wanted if not any(line.startswith(w) for line in found)]
    if missed:
        print("self-test FAILED: the check did not report " + "; ".join(missed), file=sys.stderr)
        return 1
    print(f"self-test passed: a removed memory limit on {victim} and an unbounded sixth service "
          "were both reported")
    return 0


def main() -> int:
    try:
        config = resolved()
    except (OSError, subprocess.CalledProcessError) as exc:
        detail = getattr(exc, "stderr", "") or str(exc)
        print(f"could not resolve docker-compose.yml: {detail.strip()}", file=sys.stderr)
        return 1
    if sys.argv[1:] == ["--self-test"]:
        return self_test(config)
    found = unbounded(config)
    for line in found:
        print(line, file=sys.stderr)
    if found:
        return 1
    print(f"every service is bounded: {', '.join(sorted(config['services']))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
