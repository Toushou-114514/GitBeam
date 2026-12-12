#!/usr/bin/env python3
"""Fetch the Material 3 dependency closure and prepare it for aapt2/d8.

The Android SDK is used directly, so the jars and AAR resources that Gradle
would normally assemble are unpacked here:

  <out>/repo/          downloaded maven artifacts
  <out>/libs/          classes.jar files with their R classes removed
  <out>/libres/        per-AAR compiled resources (aapt2 compile)
  <out>/vendor_jars.txt
  <out>/vendor_packages.txt

Usage: python3 tools/fetch_deps.py --out .deps
"""
import argparse
import io
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
DEPS_FILE = os.path.join(HERE, "deps.txt")

MIRRORS = [
    "https://maven.aliyun.com/repository/google",
    "https://maven.aliyun.com/repository/public",
]

# These two jars only forward to kotlin-stdlib 1.8 and would duplicate classes.
SKIP_CLASSES = {"kotlin-stdlib-jdk7", "kotlin-stdlib-jdk8"}

R_CLASS = re.compile(r"(^|/)R(\$[A-Za-z0-9_]+)?\.class$")


def log(message):
    print(message, flush=True)


def read_deps():
    deps = []
    with open(DEPS_FILE, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            group, artifact, version, ext = line.split(":")
            deps.append((group, artifact, version, ext))
    return deps


def download(out, group, artifact, version, ext):
    rel = "%s/%s/%s/%s-%s.%s" % (group.replace(".", "/"), artifact, version,
                                 artifact, version, ext)
    local = os.path.join(out, "repo", rel)
    if os.path.exists(local):
        return local
    os.makedirs(os.path.dirname(local), exist_ok=True)
    error = None
    for attempt in range(2):
        for mirror in MIRRORS:
            try:
                with urllib.request.urlopen(mirror + "/" + rel, timeout=120) as response:
                    data = response.read()
                with open(local, "wb") as handle:
                    handle.write(data)
                return local
            except Exception as exc:  # try the next mirror
                error = exc
        time.sleep(2)
    raise RuntimeError("cannot download %s: %s" % (rel, error))


def aapt2_command():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") \
        or "/opt/android-sdk"
    binary = os.path.join(sdk, "build-tools", "34.0.0", "aapt2")
    if not os.path.exists(binary):
        raise SystemExit("aapt2 not found at " + binary)
    try:
        subprocess.run([binary, "version"], stdout=subprocess.DEVNULL,
                       stderr=subprocess.DEVNULL, check=True)
        return [binary]
    except Exception:
        qemu = shutil.which("qemu-x86_64-static")
        if not qemu:
            raise SystemExit("aapt2 is for another CPU and qemu-x86_64-static is missing")
        return [qemu, binary]


def extract_jar(aar, target):
    with zipfile.ZipFile(aar) as source:
        try:
            data = source.read("classes.jar")
        except KeyError:
            return False
    with zipfile.ZipFile(io.BytesIO(data)) as jar, zipfile.ZipFile(
            target, "w", zipfile.ZIP_DEFLATED) as dest:
        for item in jar.infolist():
            if not item.filename.endswith(".class"):
                continue
            if R_CLASS.search(item.filename):
                continue
            if item.filename.startswith("META-INF/"):
                continue
            dest.writestr(item, jar.read(item.filename))
    return True


def aar_package(aar):
    with zipfile.ZipFile(aar) as source:
        try:
            manifest = source.read("AndroidManifest.xml").decode("utf-8", "replace")
        except KeyError:
            return None
    match = re.search(r'package="([^"]+)"', manifest)
    return match.group(1) if match else None


def compile_resources(aapt2, aar, target):
    with zipfile.ZipFile(aar) as source:
        names = source.namelist()
        if not any(name.startswith("res/") for name in names):
            return False
        folder = target + ".dir"
        shutil.rmtree(folder, ignore_errors=True)
        for name in names:
            if name.startswith("res/") and not name.endswith("/"):
                source.extract(name, folder)
    subprocess.run(aapt2 + ["compile", "--dir", os.path.join(folder, "res"),
                            "-o", target], check=True)
    shutil.rmtree(folder, ignore_errors=True)
    return True


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default=".deps")
    args = parser.parse_args()

    out = os.path.abspath(args.out)
    os.makedirs(os.path.join(out, "repo"), exist_ok=True)
    for folder in ("libs", "libres"):
        shutil.rmtree(os.path.join(out, folder), ignore_errors=True)
        os.makedirs(os.path.join(out, folder))

    aapt2 = aapt2_command()
    jars = []
    packages = set()
    deps = read_deps()
    for index, (group, artifact, version, ext) in enumerate(deps, 1):
        log("[%d/%d] %s:%s:%s" % (index, len(deps), group, artifact, version))
        artifact_file = download(out, group, artifact, version, ext)
        if ext != "aar":
            if artifact in SKIP_CLASSES:
                continue
            target = os.path.join(out, "libs", "%s-%s.jar" % (artifact, version))
            shutil.copyfile(artifact_file, target)
            jars.append(target)
            continue

        jar = os.path.join(out, "libs", "%s-%s.jar" % (artifact, version))
        if extract_jar(artifact_file, jar):
            jars.append(jar)

        package = aar_package(artifact_file)
        if package:
            packages.add(package)
        res = os.path.join(out, "libres", "%s-%s.zip" % (artifact, version))
        if compile_resources(aapt2, artifact_file, res):
            pass
        else:
            try:
                os.remove(res)
            except FileNotFoundError:
                pass

    jars = sorted(set(jars))
    with open(os.path.join(out, "vendor_jars.txt"), "w", encoding="utf-8") as handle:
        handle.write("\n".join(jars) + "\n")
    with open(os.path.join(out, "vendor_packages.txt"), "w", encoding="utf-8") as handle:
        handle.write(":".join(sorted(packages)))

    log("jars: %d, resource packages: %d, compiled resource zips: %d" % (
        len(jars), len(packages), len(os.listdir(os.path.join(out, "libres")))))


if __name__ == "__main__":
    main()
