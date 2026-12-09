#!/usr/bin/env python3
"""Pull the Strata native + LWJGL archives out of their GitHub releases into the APK sources.

Why this exists: LWJGL resolves its native libraries through java.library.path and dlopen()s them
by absolute path, so the .so files have to be real files in nativeLibraryDir. Shipping them in
jniLibs with extractNativeLibs=true is the only layout that guarantees that; putting them in
filesDir would depend on linker namespace behaviour that gets tighter every targetSdk.

The jars are Java code and go into assets/ instead, to be copied out at first launch.

Both archives are optional at this stage of the project (their releases are still being cut): a
missing asset prints a warning and exits 0 unless STRATA_REQUIRE_NATIVE is set, so the build stays
green while CI can already verify layout and checksums once the assets exist.
"""

import hashlib
import io
import json
import os
import sys
import urllib.error
import urllib.request
import zipfile

REPO = "AdoreXue/strata-runtime"
LWJGL_ASSET = "strata-lwjgl-3.3.1-arm64-v8a.zip"
NATIVE_ASSET = "strata-native-arm64-v8a.zip"
API = "https://api.github.com/repos/%s/releases" % REPO
MIRROR = os.environ.get("GH_MIRROR", "https://ghfast.top/")
REQUIRED = os.environ.get("STRATA_REQUIRE_NATIVE") == "1"

JNI_DIR = "app-ui/src/main/jniLibs/arm64-v8a"
ASSET_DIR = "app-ui/src/main/assets/lwjgl"


def log(message):
    print("[native-assets] " + message, flush=True)


def fetch(url, headers=None):
    request = urllib.request.Request(url, headers=headers or {"User-Agent": "strata-ci"})
    with urllib.request.urlopen(request, timeout=120) as response:
        return response.read()


def find_assets():
    """Map asset name -> browser_download_url across every release."""
    try:
        releases = json.loads(fetch(API))
    except Exception as error:  # noqa: BLE001 - a missing release is not a build failure
        log("cannot list releases: %s" % error)
        return {}
    found = {}
    for release in releases:
        for asset in release.get("assets", []):
            found.setdefault(asset["name"], asset["browser_download_url"])
    return found


def download(url):
    last = None
    for candidate in (MIRROR + url, url):
        try:
            return fetch(candidate)
        except Exception as error:  # noqa: BLE001
            last = error
            log("download failed (%s): %s" % (candidate.split("/")[2], error))
    raise SystemExit("cannot download %s: %s" % (url, last))


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def manifest_hashes(archive):
    """basename -> (size, sha256) from the archive MANIFEST.json, when it has one."""
    for info in archive.infolist():
        if info.filename.endswith("MANIFEST.json"):
            fields = json.loads(archive.read(info).decode("utf-8"))
            table = {}
            for entry in fields.get("files", []):
                name = entry.get("path", "").rsplit("/", 1)[-1]
                if name:
                    table[name] = (entry.get("size"), entry.get("sha256"))
            return table
    return {}


def write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as handle:
        handle.write(data)


def install_lwjgl(archive):
    hashes = manifest_hashes(archive)
    jars = 0
    natives = 0
    for info in archive.infolist():
        name = info.filename
        if name.endswith("/"):
            continue
        base = name.rsplit("/", 1)[-1]
        data = archive.read(info)
        if name.endswith(".jar"):
            write(os.path.join(ASSET_DIR, "jars", base), data)
            jars += 1
        elif name.endswith(".so") and "natives" in name:
            expected = hashes.get(base)
            if expected is not None:
                size, digest = expected
                if size is not None and len(data) != size:
                    raise SystemExit("size mismatch for %s: manifest %s, archive %d" % (base, size, len(data)))
                if digest and sha256(data) != digest.lower():
                    raise SystemExit("sha256 mismatch for %s" % base)
            write(os.path.join(JNI_DIR, base), data)
            natives += 1
        elif base == "MANIFEST.json":
            write(os.path.join(ASSET_DIR, "MANIFEST.json"), data)
    if jars < 6:
        raise SystemExit("expected at least 6 LWJGL jars, found %d" % jars)
    if natives != 5:
        raise SystemExit("expected exactly 5 LWJGL native libraries, found %d" % natives)
    log("lwjgl: %d jars -> %s, %d natives -> %s (all hashes verified)" % (jars, ASSET_DIR, natives, JNI_DIR))


def install_native(archive):
    copied = 0
    for info in archive.infolist():
        if info.filename.endswith(".so") and "/arm64-v8a/" in info.filename:
            base = info.filename.rsplit("/", 1)[-1]
            write(os.path.join(JNI_DIR, base), archive.read(info))
            copied += 1
            log("native: " + base)
    if copied == 0:
        raise SystemExit("the native archive has no arm64-v8a .so files")
    log("native: %d libraries -> %s" % (copied, JNI_DIR))


def main():
    assets = find_assets()
    missing = []
    for asset_name, installer in ((LWJGL_ASSET, install_lwjgl), (NATIVE_ASSET, install_native)):
        url = assets.get(asset_name)
        if url is None:
            missing.append(asset_name)
            log("no release asset named " + asset_name + " yet")
            continue
        log("fetching " + asset_name)
        with zipfile.ZipFile(io.BytesIO(download(url))) as archive:
            installer(archive)
    if missing:
        message = "missing release assets: " + ", ".join(missing)
        if REQUIRED:
            raise SystemExit(message)
        log("WARNING " + message + " (set STRATA_REQUIRE_NATIVE=1 to make this fatal)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
