"""Observe a dedicated local QA share, or press Home during a release APK upload on an emulator."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree


PKG = "com.sambasync.tool"
SOURCE = re.compile(r"release-[0-9a-f-]{36}\.qasource")
STAGE = re.compile(r"\.sambasync-[0-9a-f-]{36}\.part")


def file_hash(path):
    digest = hashlib.sha256()
    with path.open("rb") as src:
        for block in iter(lambda: src.read(64 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def observe(args):
    seen = {}
    with args.events.open("x", encoding="utf-8", buffering=1) as out:
        while not args.stop.exists():
            current = {}
            for entry in args.share.iterdir():
                if not (STAGE.fullmatch(entry.name) or SOURCE.fullmatch(entry.name)):
                    continue
                try:
                    if entry.is_symlink() or not entry.is_file():
                        continue
                    n = entry.stat().st_size
                    current[entry.name] = n
                    if seen.get(entry.name) != n:
                        digest = file_hash(entry) if SOURCE.fullmatch(entry.name) else "-"
                        print(time.time_ns(), entry.name, n, digest, sep="\t", file=out, flush=True)
                except FileNotFoundError:
                    pass
            seen = current
            time.sleep(0.1)


def until(read, timeout, reason, interval=0.18):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = read()
        if value:
            return value
        time.sleep(interval)
    raise RuntimeError(reason)


def exercise(args):
    if not re.fullmatch(r"emulator-\d+", args.serial) or not SOURCE.fullmatch(args.name):
        raise ValueError("An emulator and a unique releaseSmokeFixture source are required")
    if args.size <= 0 or not re.fullmatch(r"[a-f0-9]{64}", args.sha256):
        raise ValueError("A positive expected size and a SHA-256 checksum are required")

    def adb(*parts):
        p = subprocess.run([str(args.adb), "-s", args.serial, *parts], stdout=subprocess.PIPE,
                           stderr=subprocess.PIPE, timeout=35, check=True)
        return p.stdout.decode("utf-8", errors="replace")

    if adb("emu", "avd", "name").splitlines()[0].strip() != args.avd:
        raise ValueError("The selected emulator is not the requested QA AVD")
    package = adb("shell", "dumpsys", "package", PKG)
    flags = re.findall(r"^\s*(?:pkgFlags|flags)=\[(.+?)\]", package, re.M)
    if not flags or any("DEBUGGABLE" in flag for flag in flags):
        raise ValueError("Install the non-debuggable release APK before this check")

    def element(key, enabled=False):
        xml = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        if "<hierarchy" not in xml or "</hierarchy>" not in xml:
            return None
        tree = ElementTree.fromstring(xml[xml.index("<hierarchy"):xml.index("</hierarchy>") + 12])
        return next((n.attrib for n in tree.iter("node") if
                     key in (n.get("resource-id", "").rsplit("/", 1)[-1], n.get("text"), n.get("content-desc"))
                     and (not enabled or n.get("enabled") == "true")), None)

    def tap(node):
        x, y, x2, y2 = map(int, re.findall(r"\d+", node["bounds"]))
        adb("shell", "input", "tap", str((x + x2) // 2), str((y + y2) // 2))

    def rows(offset):
        with args.events.open("rb") as file:
            file.seek(offset)
            lines = file.read().decode("utf-8").splitlines()
        result = []
        for line in lines:
            fields = line.split("\t")
            if len(fields) == 4 and fields[2].isdigit():
                result.append((fields[1], int(fields[2]), fields[3]))
        return result

    def resumed_package():
        for line in adb("shell", "dumpsys", "activity", "activities").splitlines():
            if "topResumedActivity=" in line or "mResumedActivity:" in line:
                match = re.search(r"\bu\d+\s+([\w.]+)/", line)
                if match:
                    return match.group(1)
        return None

    home = adb("shell", "cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN",
               "-c", "android.intent.category.HOME").strip().splitlines()[-1].split("/")[0]
    if "." not in home or home == PKG:
        raise RuntimeError("Could not identify the launcher")
    adb("shell", "am", "start", "-W", "-n", PKG + "/.ui.MainActivity")
    tap(until(lambda: element("QA 发布版首次同步，预览变更"), 45, "QA task card not visible"))
    execute = until(lambda: element("execute"), 40, "No preview")
    if execute.get("enabled") != "true":
        scan = element("scan", enabled=True)
        if scan:
            tap(scan)
    execute = until(lambda: element("execute", enabled=True), 100, "Preview was not executable")
    start = args.events.stat().st_size
    tap(execute)
    def partial():
        return next((r for r in reversed(rows(start)) if STAGE.fullmatch(r[0]) and 0 < r[1] < args.size), None)
    stage, initial, _ = until(partial, 160, "No in-progress server-side write; use the throttled QA share")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    until(lambda: resumed_package() == home, 15, "The Android launcher did not take the foreground")
    before = rows(start)
    at_home = max((r[1] for r in before if r[0] == stage), default=initial)
    if at_home >= args.size:
        raise RuntimeError("File had finished writing before Home was confirmed; use a slower or larger fixture")
    service = adb("shell", "dumpsys", "activity", "services", PKG)
    if not any("SystemForegroundService" in record and re.search(r"\bisForeground=true\b", record)
               for record in re.split(r"\n\s*\* ServiceRecord", service)):
        raise RuntimeError("No active WorkManager foreground service")
    samples, start_time = 0, time.monotonic()
    while time.monotonic() - start_time < 240:
        if resumed_package() != home:
            raise RuntimeError("The launcher lost the foreground before remote publication")
        samples += 1
        snapshot = rows(start)
        if any(STAGE.fullmatch(r[0]) and r[0] != stage or SOURCE.fullmatch(r[0]) and r[0] != args.name
               for r in snapshot):
            raise RuntimeError("Another transfer appeared on the test share during observation")
        if any(r[0] == args.name for r in snapshot):
            if (args.name, args.size, args.sha256) not in snapshot:
                raise RuntimeError("Published size or SHA-256 does not match the original")
            increments = {r[1] for r in snapshot if r[0] == stage and r[1] > at_home}
            if not increments:
                raise RuntimeError("No server-side file growth after pressing Home")
            result = dict(sourceBytes=args.size, bytesAtHome=at_home, additionalBytes=args.size-at_home,
                          serverGrowthSamples=len(increments), publishedSha256=args.sha256, launcher=home,
                          foregroundService=True, launcherChecks=samples,
                          secondsOnHomeToPublication=round(time.monotonic()-start_time, 2))
            args.output.write_text(json.dumps(result, indent=2), encoding="utf-8")
            print(json.dumps(result), flush=True)
            return
        time.sleep(0.6)
    raise RuntimeError("The target was not published while the app was in the background")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    watch = commands.add_parser("observe", help="Run on the host of an isolated, disposable test share")
    for name in ("share", "events", "stop"):
        watch.add_argument("--" + name, type=Path, required=True)
    watch.set_defaults(action=observe)
    test = commands.add_parser("exercise", help="Run with releaseSmokeFixture prepared and the release installed")
    for name in ("serial", "avd", "name", "sha256"):
        test.add_argument("--" + name, required=True)
    for name in ("events", "output", "adb"):
        test.add_argument("--" + name, type=Path, required=True)
    test.add_argument("--size", type=int, required=True)
    test.set_defaults(action=exercise)
    arguments = parser.parse_args()
    arguments.action(arguments)
