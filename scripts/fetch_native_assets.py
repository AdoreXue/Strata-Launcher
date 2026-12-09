#!/usr/bin/env python3
"""Pull the Strata native + LWJGL archives out of their GitHub releases into the APK sources.

Why this exists: LWJGL resolves its native libraries through java.library.path and dlopen()s them
by absolute path, so the .so files have to be real files in nativeLibraryDir. Shipping them in
jniLibs with extractNativeLibs=true is the only layout that guarantees that; putting them in
filesDir would depend on linker namespace behaviour that gets tighter every targetSdk.

The jars are Java code and go into assets/ instead, to be copied out at first launch.

Layout expected inside the archives (the launcher does not care about the exact directory names,
it reads MANIFEST.json and copies by file name):

  strata-native-arm64-v8a.zip   lib/arm64-v8a/*.so (kernel: libstrata, libGL, libglfw, libc++_shared)
  strata-lwjgl-3.3.1-arm64-v8a.zip
                                libraries/org/lwjgl/**.jar (7 LWJGL modules)
                                natives/linux/arm64/*.so (5 LWJGL natives)

Every payload file is checked against MANIFEST.json (size + sha256); README.txt and MANIFEST.json
itself are documentation and are deliberately not hashed. Payload files that the manifest does not
list are an error, and so is a manifest entry missing from the archive: a release whose contents
drifted from its manifest must not reach an APK.

Both archives are optional while their releases are still being cut: a missing asset prints a
warning and exits 0 unless STRATA_REQUIRE_NATIVE is set, so the build stays green but CI already
verifies layout and checksums as soon as the assets exist.
"""

import hashlib
import io
import json
import os
import sys
import urllib.request
import zipfile

REPO = "AdoreXue/strata-runtime"
MIRROR = os.environ.get("GH_MIRROR", "https://ghfast.top/")
REQUIRED = os.environ.get("STRATA_REQUIRE_NATIVE") == "1"

JNI_DIR = "app-ui/src/main/jniLibs/arm64-v8a"
ASSET_DIR = "app-ui/src/main/assets/lwjgl"

# Documentation members: present in the archive, intentionally absent from MANIFEST.json files[].
DOCUMENTATION = {"README.txt", "MANIFEST.json"}

# Required library names per pack, so a renamed payload cannot slip through on counts alone.
REQUIRED_NATIVES = {
    "strata-native-arm64-v8a.zip": {
        "libstrata.so",
        "libGL.so",
        "libglfw.so",
        "libc++_shared.so",
    },
    "strata-lwjgl-3.3.1-arm64-v8a.zip": {
        "liblwjgl.so",
        "liblwjgl_opengl.so",
        "liblwjgl_stb.so",
        "liblwjgl_tinyfd.so",
        "libopenal.so",
    },
}

PACKS = [
    # (asset name, release tag, kind)
    ("strata-lwjgl-3.3.1-arm64-v8a.zip", "lwjgl-3.3.1", "lwjgl"),
    ("strata-native-arm64-v8a.zip", "native-0.3.0", "native"),
]


def log(message):
    print("[native-assets] " + message, flush=True)


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "strata-ci"})
    with urllib.request.urlopen(request, timeout=180) as response:
        return response.read()


def release_urls(tag, asset_name):
    """Direct download candidates: upstream first, the mirror only as a fallback.

    The mirror caches lazily and 404s on freshly published assets for a while, so it must never be
    the first attempt on a release we just cut.
    """
    url = "https://github.com/%s/releases/download/%s/%s" % (REPO, tag, asset_name)
    return [url, MIRROR + url]


def api_url(asset_name):
    """Fallback: ask the releases API, which covers a tag we guessed wrong."""
    try:
        releases = json.loads(fetch("https://api.github.com/repos/%s/releases?per_page=50" % REPO))
    except Exception as error:  # noqa: BLE001 - API limits are not a build failure
        log("cannot list releases: %s" % error)
        return None
    for release in releases:
        for asset in release.get("assets", []):
            if asset.get("name") == asset_name:
                return asset.get("browser_download_url")
    return None


def download(asset_name, tag):
    candidates = release_urls(tag, asset_name)
    fallback = api_url(asset_name)
    if fallback:
        candidates.append(fallback)
    last = None
    for url in candidates:
        try:
            data = fetch(url)
            log("downloaded %s (%d bytes)" % (asset_name, len(data)))
            return data
        except Exception as error:  # noqa: BLE001
            last = error
            log("download failed (%s): %s" % (url.split("/")[2], error))
    log("no download for %s: %s" % (asset_name, last))
    return None


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def read_manifest(archive):
    for info in archive.infolist():
        if info.filename.rsplit("/", 1)[-1] == "MANIFEST.json":
            return json.loads(archive.read(info).decode("utf-8"))
    return None


def write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as handle:
        handle.write(data)


def payload_kind(name):
    if name.endswith(".jar"):
        return "jar"
    if name.endswith(".so"):
        return "so"
    return None


def install(archive, asset_name):
    """Verify every payload file against MANIFEST.json, then place it by extension."""
    manifest = read_manifest(archive)
    if manifest is None:
        raise SystemExit(asset_name + " has no MANIFEST.json")

    members = {}
    for info in archive.infolist():
        if info.filename.endswith("/"):
            continue
        members[info.filename] = info

    listed = {}
    for entry in manifest.get("files", []):
        path = entry.get("path", "")
        if path:
            listed[path] = entry

    # 1. Everything the manifest promises must be there, byte for byte.
    for path, entry in sorted(listed.items()):
        info = members.get(path)
        if info is None:
            raise SystemExit("%s: MANIFEST.json lists %s but the archive has no such entry" % (asset_name, path))
        data = archive.read(info)
        expected_size = entry.get("size")
        expected_sha = (entry.get("sha256") or "").lower()
        if expected_size is not None and len(data) != expected_size:
            raise SystemExit("%s: size mismatch for %s: manifest %s, archive %d" % (asset_name, path, expected_size, len(data)))
        if expected_sha and sha256(data) != expected_sha:
            raise SystemExit("%s: sha256 mismatch for %s" % (asset_name, path))

    # 2. Nothing unlisted may look like payload: a drifted release must fail loudly.
    for path, info in sorted(members.items()):
        base = path.rsplit("/", 1)[-1]
        if base in DOCUMENTATION:
            continue
        if payload_kind(path) is not None and path not in listed:
            raise SystemExit("%s: %s is payload but MANIFEST.json does not list it" % (asset_name, path))

    # 3. Place the listed payload.
    jars = []
    natives = []
    for path in sorted(listed):
        kind = payload_kind(path)
        if kind is None:
            continue  # headers and other build-time extras stay out of the APK
        data = archive.read(members[path])
        base = path.rsplit("/", 1)[-1]
        if kind == "jar":
            write(os.path.join(ASSET_DIR, "jars", base), data)
            jars.append(base)
        else:
            write(os.path.join(JNI_DIR, base), data)
            natives.append(base)

    # The LWJGL pack's manifest ships next to the jars in assets: LwjglAssetInstaller reads it at
    # first launch to re-verify what it copies out of the APK, so a tampered or truncated asset
    # fails there instead of halfway into a launch.
    if asset_name == "strata-lwjgl-3.3.1-arm64-v8a.zip":
        for path in sorted(members):
            if path.rsplit("/", 1)[-1] == "MANIFEST.json":
                write(os.path.join(ASSET_DIR, "MANIFEST.json"), archive.read(members[path]))
                break

    required = REQUIRED_NATIVES.get(asset_name, set())
    missing = sorted(required - set(natives))
    if missing:
        raise SystemExit("%s: manifest is missing required native libraries: %s" % (asset_name, ", ".join(missing)))
    log("%s: %d jars -> %s, %d natives -> %s (every hash verified)" % (asset_name, len(jars), ASSET_DIR, len(natives), JNI_DIR))
    return jars, natives


def main():
    totals = {"jar": 0, "so": 0}
    missing_assets = []
    for asset_name, tag, _kind in PACKS:
        payload = download(asset_name, tag)
        if payload is None:
            missing_assets.append(asset_name)
            continue
        with zipfile.ZipFile(io.BytesIO(payload)) as archive:
            jars, natives = install(archive, asset_name)
        totals["jar"] += len(jars)
        totals["so"] += len(natives)

    if missing_assets:
        message = "missing release assets: " + ", ".join(missing_assets)
        if REQUIRED:
            raise SystemExit(message)
        log("WARNING " + message + " (set STRATA_REQUIRE_NATIVE=1 to make this fatal)")
        return 0

    # The APK cannot run Minecraft without the whole set: 7 LWJGL jars and 9 native libraries
    # (5 LWJGL + 4 kernel). Counts come from the manifests, never from a hardcoded file list.
    if totals["jar"] != 7:
        raise SystemExit("expected 7 LWJGL jars in the manifests, placed %d" % totals["jar"])
    if totals["so"] != 9:
        raise SystemExit("expected 9 native libraries in the manifests, placed %d" % totals["so"])
    log("ok: %d jars in assets, %d native libraries in jniLibs" % (totals["jar"], totals["so"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
