"""Builds the Windows quick-update file list for a release (see AppUpdater.kt).

Unpacks the release's MSI (an administrative install: nothing is installed) and lists every file of
the app with its SHA-256 and size. Each file also gets a download URL when a quick update may fetch
it: new files (the app's jars have their content hash in their names, so changed code means new
names) and the launcher's .cfg, which lists the jars. Files the previous release already hosted
keep that URL. Anything else that changed (the Java runtime, libmpv, the launcher) gets no URL,
so installs that need it take the full installer instead.

Usage:
    python quick_update_files.py <msi> <tag> <out dir> [<previous list file>]

(Testing: a previous list file instead of the latest release's, and QUICK_URL_BASE in the
environment for download URLs other than the GitHub release.)

Writes <out dir>/PlexReforged-Windows-files.json and copies the files to upload into
<out dir>/upload/ (named as their release assets). Upload everything in that folder with the MSI.
"""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request

REPO = "penwal/shield-media"
LIST_NAME = "PlexReforged-Windows-files.json"
CFG_ASSET = "PlexReforged-Windows.cfg"
APP_FOLDER = "Plex Reforged"


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def previous_list():
    """The file list of the latest published release, or None if it has none."""
    url = f"https://github.com/{REPO}/releases/latest/download/{LIST_NAME}"
    try:
        with urllib.request.urlopen(url, timeout=60) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise


def unpack(msi, into):
    code = subprocess.run(["msiexec", "/a", msi, "/qn", f"TARGETDIR={into}"]).returncode
    root = os.path.join(into, APP_FOLDER)
    if code != 0 or not os.path.isfile(os.path.join(root, APP_FOLDER + ".exe")):
        sys.exit(f"Couldn't unpack {msi} (msiexec exit {code})")
    return root


def main():
    msi, tag, out = sys.argv[1], sys.argv[2], sys.argv[3]
    upload = os.path.join(out, "upload")
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(upload)
    if len(sys.argv) > 4:
        with open(sys.argv[4], encoding="utf-8") as f:
            previous = json.load(f)
    else:
        previous = previous_list()
    url_base = os.environ.get("QUICK_URL_BASE") or f"https://github.com/{REPO}/releases/download/{tag}/"
    before = {f["path"]: f for f in previous["files"]} if previous else None

    with tempfile.TemporaryDirectory() as tmp:
        root = unpack(os.path.abspath(msi), tmp)
        files = []
        for dirpath, _, names in os.walk(root):
            for name in names:
                full = os.path.join(dirpath, name)
                path = os.path.relpath(full, root).replace(os.sep, "/")
                # The launcher (Plex Reforged.exe) changes every version only because jpackage
                # stamps the version into it. It's left off the list, so quick updates keep the
                # installed one: the app reads its version from the .cfg, which is updated.
                if "/" not in path and path.lower().endswith(".exe"):
                    continue
                entry = {"path": path, "sha256": sha256(full), "size": os.path.getsize(full), "url": None}
                old = before.get(path) if before is not None else None
                if old and old["sha256"] == entry["sha256"]:
                    entry["url"] = old.get("url")
                elif before is not None and (old is None or path.endswith(".cfg")):
                    asset = CFG_ASSET if path.endswith(".cfg") else name
                    if os.path.exists(os.path.join(upload, asset)):
                        sys.exit(f"Two files would upload as {asset}")
                    shutil.copy2(full, os.path.join(upload, asset))
                    entry["url"] = url_base + asset
                files.append(entry)

    files.sort(key=lambda f: f["path"])
    with open(os.path.join(out, LIST_NAME), "w", encoding="utf-8") as f:
        json.dump({"version": tag.lstrip("v"), "files": files}, f, indent=1)
    hosted = [f for f in files if f["url"]]
    changed = [f for f in files if before is not None and (before.get(f["path"]) or {}).get("sha256") != f["sha256"]]
    no_url = [f["path"] for f in changed if not f["url"]]
    print(f"{len(files)} files; {len(os.listdir(upload))} to upload "
          f"({sum(os.path.getsize(os.path.join(upload, n)) for n in os.listdir(upload)) / 1048576:.1f} MB); "
          f"{len(hosted)} downloadable")
    if previous is None:
        print("No earlier file list: this release is the base (it updates with the installer).")
    elif no_url:
        print("Changed without a download (installs from before this take the installer):", *no_url, sep="\n  ")


if __name__ == "__main__":
    main()
