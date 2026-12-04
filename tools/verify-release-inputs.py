"""Check the release toolchain and pinned dependencies against their upstream repositories."""
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from pathlib import Path
import argparse
import json
import re
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
GOOGLE = "https://dl.google.com/dl/android/maven2"
CENTRAL = "https://repo.maven.apache.org/maven2"
PLUGINS = "https://plugins.gradle.org/m2"


def download(url):
    request = Request(url, headers={"User-Agent": "SambaSync release input verification"})
    for attempt in range(3):
        try:
            with urlopen(request, timeout=45) as stream:
                digest = sha256()
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(chunk)
                return digest.hexdigest()
        except HTTPError as error:
            if error.code not in (429, 500, 502, 503, 504) or attempt == 2:
                raise
        except (URLError, OSError):
            if attempt == 2:
                raise
        time.sleep(1 + attempt)


def verify_wrapper():
    props = (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text()
    version = re.search(r"gradle-([\d.]+)-bin\.zip", props).group(1)
    base = f"https://services.gradle.org/distributions/gradle-{version}"
    jar = (ROOT / "gradle/wrapper/gradle-wrapper.jar").read_bytes()
    expected = re.search(r"^distributionSha256Sum=([a-f0-9]{64})$", props, re.M).group(1)
    for url, actual in [(base + "-bin.zip.sha256", expected), (base + "-wrapper.jar.sha256", sha256(jar).hexdigest())]:
        with urlopen(url, timeout=35) as response:
            if actual != response.read().decode().strip():
                raise ValueError(f"Wrapper checksum mismatch: {url}")
    print(f"Gradle {version} binary distribution pin and Wrapper JAR verified", flush=True)


def artifacts():
    root = ET.parse(ROOT / "gradle/verification-metadata.xml").getroot()
    ns = {"v": root.tag.split("}")[0][1:]}
    for component in root.findall(".//v:component", ns):
        group, name, version = (component.attrib[k] for k in ("group", "name", "version"))
        for artifact in component.findall("v:artifact", ns):
            digests = {s.attrib["value"] for s in artifact.findall("v:sha256", ns)}
            if not digests or any(not re.fullmatch(r"[a-f0-9]{64}", d) for d in digests):
                raise ValueError(f"Missing SHA-256 for {name}")
            yield group, name, version, artifact.attrib["name"], digests


def verify_artifact(item):
    group, name, version, filename, expected = item
    path = "/".join((group.replace(".", "/"), name, version, filename))
    if (group, name) == ("com.github.chrisbanes", "PhotoView"):
        repos = ["https://jitpack.io"]
    elif group.startswith(("androidx.", "com.android", "com.google.android", "com.google.testing")):
        repos = [GOOGLE, CENTRAL, PLUGINS]
    else:
        repos = [CENTRAL, GOOGLE, PLUGINS]
    failures = []
    for repo in repos:
        try:
            try:
                digest = download(f"{repo}/{path}")
            except HTTPError as error:
                # Gradle metadata can give an artifact a display name differing from its published URL.
                if error.code == 404 and "-metadata-" in filename:
                    directory = f"{repo}/{path.rsplit('/', 1)[0]}/"
                    with urlopen(f"{directory}{name}-{version}.module", timeout=35) as stream:
                        module = json.load(stream)
                    aliases = {f["url"] for v in module["variants"] for f in v.get("files", []) if f["name"] == filename}
                    if len(aliases) != 1:
                        raise
                    alias = aliases.pop()
                    if "/" in alias or not alias.endswith(".jar"):
                        raise ValueError(f"Unexpected Gradle variant URL for {path}")
                    digest = download(directory + alias)
                else:
                    raise
            if digest not in expected:
                return f"MISMATCH {path} ({repo})"
            return ""
        except (HTTPError, URLError, TimeoutError, OSError) as error:
            failures.append(f"{repo}: {error}")
    return f"UNVERIFIED {path}: {' | '.join(failures)}"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--all", action="store_true", help="download and independently hash every pinned artifact")
    options = parser.parse_args()
    verify_wrapper()
    items = list(artifacts())
    print(f"{len(items)} dependency artifacts have SHA-256 pins", flush=True)
    if not options.all:
        return 0
    with ThreadPoolExecutor(max_workers=12) as pool:
        errors = []
        for index, result in enumerate(pool.map(verify_artifact, items), 1):
            if result:
                print(result, flush=True)
                errors.append(result)
            if index % 100 == 0:
                print(f"Checked {index}/{len(items)}", flush=True)
    print(f"Verified {len(items) - len(errors)}/{len(items)} upstream artifacts", flush=True)
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
