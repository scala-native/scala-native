#!/usr/bin/env python3
"""Stress Commix with its assertions enabled, without the Scala toolchain.

Finds races between marking, sweeping and allocating threads, so each scenario
runs in many short processes, more at a time than there are cores. Runs on
Linux; CC selects the Clang executable.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import os
from pathlib import Path
import shlex
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
NATIVE = ROOT / "nativelib/src/main/resources/scala-native"
DEFINES = {
    "GC_ASSERTIONS": 1,
    "SCALANATIVE_GC_COMMIX": 1,
    "SCALANATIVE_MULTITHREADING_ENABLED": 1,
    "SCALANATIVE_COMPACT_OBJECT_HEADER": 1,
    "SCALANATIVE_COMPACT_CLASS_REF_SHIFT": 32,
    "SCALANATIVE_GC_CONFIG_LOG_LEVEL": 2,
    "SCALANATIVE_GC_CONFIG_TIME_RATIO": 0.05,
    "SCALANATIVE_GC_CONFIG_FREE_RATIO": 0.5,
    "SCALANATIVE_GC_CONFIG_MAX_FREE_RATIO": 0.8,
    "SCALANATIVE_GC_CONFIG_SYNC_TIMEOUT_MS": 60000,
    "SCALANATIVE_GC_CONFIG_SYNC_WARNING_INTERVAL_MS": 10000,
    "SCALANATIVE_GC_CONFIG_STATS_ENABLED": 0,
    "SCALANATIVE_GC_CONFIG_METRICS_ENABLED": 1,
}
RUN_SECONDS = 4
PARALLEL = 4
MAX_FAILURES = 5


def build(executable):
    sources = [ROOT / "scripts/ci/commix-stress/stress.c"]
    for directory in ("commix", "immix_commix", "shared"):
        sources += sorted((NATIVE / "gc" / directory).rglob("*.c"))
    sources += [NATIVE / name for name in (
        "nativeThreadTLS.c", "externalThreadStack.c", "stackOverflowGuards.c",
        "ticksToNanos.c")]
    subprocess.run(
        shlex.split(os.environ.get("CC", "clang"))
        + ["-std=gnu11", "-O2", "-g", "-w", "-I", str(NATIVE),
           "-I", str(NATIVE / "gc")]
        + [f"-D{name}={value}" for name, value in DEFINES.items()]
        + [str(source) for source in sources]
        + ["-o", str(executable), "-lpthread", "-ldl", "-lm"],
        check=True, timeout=300)


def run(executable, scenario):
    """The error of a failed run, or None"""
    env = {**os.environ, "GC_NPROCS": "3", "GC_MAXIMUM_HEAP_SIZE": "512M"}
    try:
        result = subprocess.run([str(executable), scenario, str(RUN_SECONDS)],
                                env=env, capture_output=True, text=True,
                                errors="replace", timeout=60)
    except subprocess.TimeoutExpired:
        return "timed out"
    if result.returncode == 0:
        return None
    lines = result.stderr.strip().splitlines() or ["no output"]
    return f"exit code {result.returncode}: {lines[-1]}"


def stress(executable, scenario, runs):
    """Whether all runs passed. Stops after MAX_FAILURES."""
    finished = failed = 0
    with ThreadPoolExecutor(PARALLEL) as pool:
        pending = [pool.submit(run, executable, scenario) for _ in range(runs)]
        for future in as_completed(pending):
            error = future.result()
            finished += 1
            if error is not None:
                failed += 1
                print(f"  {error}", flush=True)
            if failed == MAX_FAILURES:
                pool.shutdown(wait=False, cancel_futures=True)
                break
    print(f"{scenario}: {failed} of {finished} runs failed", flush=True)
    return failed == 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runs", type=int, default=60,
                        help="processes started for each scenario")
    runs = parser.parse_args().runs
    with tempfile.TemporaryDirectory(prefix="commix-stress-") as temporary:
        executable = Path(temporary) / "stress"
        build(executable)
        results = [stress(executable, scenario, runs)
                   for scenario in ("sweep", "weak")]
    sys.exit(not all(results))


if __name__ == "__main__":
    main()
