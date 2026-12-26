#!/usr/bin/env python3
"""Compile and run the RwValidator JVM regression harness.

Usage:
  python tools/rw_selftest/run.py [RustedWarfare.apk | <code dir> ...]

With no arguments it runs the 77 crafted positive/negative fixtures. Passing
an APK extracts its built-in unit/template/mod-info files to a temp directory
and additionally requires every official Rusted Warfare 1.15 code file to
validate with zero issues. Directories (e.g. an unzipped `assets/units`) are
passed straight to the harness as well.
"""
import glob
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TSV = ROOT / "app" / "src" / "main" / "assets" / "rw_codes.tsv"
SPECS = ROOT / "app" / "src" / "main" / "assets" / "rw_field_specs.tsv"
MAIN = ROOT / "app" / "src" / "main" / "java" / "com" / "endmce" / "app" / "ui"
HARNESS = Path(__file__).resolve().parent / "RwRegression.kt"


def find_jar(pattern):
    home = Path.home()
    hits = glob.glob(str(home / ".gradle" / "caches" / "modules-2" / "files-2.1" / pattern))
    if not hits:
        raise SystemExit(f"missing cached jar: {pattern}")
    hits.sort()
    return hits[-1]


def find_android_jar():
    candidates = []
    props = ROOT / "local.properties"
    if props.exists():
        for line in props.read_text(encoding="utf-8").splitlines():
            if line.startswith("sdk.dir="):
                candidates.append(Path(line.split("=", 1)[1].strip()))
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(env):
            candidates.append(Path(os.environ[env]))
    local = os.environ.get("LOCALAPPDATA")
    if local:
        candidates.append(Path(local) / "Android" / "Sdk")
    candidates.append(Path.home() / "AppData" / "Local" / "Android" / "Sdk")
    for sdk in candidates:
        for api in ("android-36", "android-36.1", "android-37.1", "android-35", "*"):
            hits = sorted(glob.glob(str(sdk / "platforms" / api / "android.jar")))
            if hits:
                return hits[-1]
    raise SystemExit("missing android.jar (set ANDROID_HOME or local.properties sdk.dir)")


def extract_apk(apk, dest):
    with zipfile.ZipFile(apk) as zf:
        for info in zf.infolist():
            name = info.filename
            low = name.lower()
            if info.is_dir():
                continue
            if not (low.startswith("assets/units/") or low.startswith("assets/builtin_mods/")):
                continue
            if not low.endswith((".ini", ".template", ".txt")):
                continue
            out = dest / name
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_bytes(zf.read(info))
    dirs = []
    for sub in ("assets/units", "assets/builtin_mods"):
        d = dest / sub
        if d.exists():
            dirs.append(str(d))
    return dirs


def main():
    args = sys.argv[1:]
    compiler = find_jar("org.jetbrains.kotlin/kotlin-compiler-embeddable/2.0.21/*/kotlin-compiler-embeddable-2.0.21.jar")
    stdlib = find_jar("org.jetbrains.kotlin/kotlin-stdlib/2.0.21/*/kotlin-stdlib-2.0.21.jar")
    reflect = find_jar("org.jetbrains.kotlin/kotlin-reflect/1.6.10/*/kotlin-reflect-1.6.10.jar")
    script = find_jar("org.jetbrains.kotlin/kotlin-script-runtime/2.0.21/*/kotlin-script-runtime-2.0.21.jar")
    trove = find_jar("org.jetbrains.intellij.deps/trove4j/1.0.20200330/*/trove4j-1.0.20200330.jar")
    annotations = find_jar("org.jetbrains/annotations/13.0/*/annotations-13.0.jar")
    coroutines = find_jar("org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.6.4/*/kotlinx-coroutines-core-jvm-1.6.4.jar")
    android_jar = find_android_jar()
    cp = os.pathsep.join([compiler, stdlib, reflect, script, trove, annotations, coroutines])
    target_cp = os.pathsep.join([stdlib, android_jar])

    temp_apk = None
    targets = []
    for a in args:
        p = Path(a)
        if p.suffix.lower() == ".apk" and p.is_file():
            temp_apk = tempfile.TemporaryDirectory(prefix="rw_apk_assets_")
            targets.extend(extract_apk(p, Path(temp_apk.name)))
        else:
            targets.append(str(p))

    out_dir = Path(tempfile.mkdtemp(prefix="rw_selftest_"))
    try:
        out_jar = out_dir / "rw_selftest.jar"
        sources = [
            str(MAIN / "RwCompletion.kt"),
            str(MAIN / "RwUnitCatalog.kt"),
            str(MAIN / "RwPathResolver.kt"),
            str(MAIN / "RwMemory.kt"),
            str(MAIN / "RwFieldSpecs.kt"),
            str(MAIN / "RwDocIndex.kt"),
            str(MAIN / "RwColorCode.kt"),
            str(MAIN / "RwAnnotations.kt"),
            str(MAIN / "RwUnitTemplate.kt"),
            str(MAIN / "RwRegenCalc.kt"),
            str(MAIN / "RwFieldFill.kt"),
            str(MAIN / "RwValidator.kt"),
            str(HARNESS),
        ]
        cmd = [
            "java", "-Dfile.encoding=UTF-8", "-cp", cp,
            "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
            "-no-stdlib", "-no-reflect", "-classpath", target_cp,
            "-d", str(out_jar), *sources,
        ]
        r = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
        if r.returncode != 0 or not out_jar.exists():
            print(r.stdout)
            raise SystemExit(f"Kotlin compile failed ({r.returncode})")
        run_cp = os.pathsep.join([str(out_jar), stdlib, android_jar])
        cmd = [
            "java", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-cp", run_cp,
            "com.endmce.app.ui.RwRegressionKt", str(TSV), str(SPECS), *targets,
        ]
        r = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
        print(r.stdout, end="")
        raise SystemExit(r.returncode)
    finally:
        shutil.rmtree(out_dir, ignore_errors=True)
        if temp_apk is not None:
            temp_apk.cleanup()


if __name__ == "__main__":
    main()
