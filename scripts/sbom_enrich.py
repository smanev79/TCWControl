#!/usr/bin/env python3
"""Completes the CycloneDX SBOM from the Gradle plugin with the fields BSI TR-03183-2 asks for
(the detailed SBOM guideline usually taken as the reference for the EU Cyber Resilience Act):

- the shipped APK itself: file name and SHA-512;
- for every library: supplier, file name, SHA-512 of the file in the app, and the
  executable / archive / structured properties;
- the manufacturer's contact e-mail, and a statement that the dependency list is complete.

Usage: sbom_enrich.py BOM_JSON APK_FILE CONTACT_EMAIL [GRADLE_CACHE_DIR]
"""
import hashlib
import json
import os
import sys
from pathlib import Path

# Who publishes the libraries, by Maven group prefix (longest prefix wins).
SUPPLIERS = {
    "androidx": ("Google LLC (Android Open Source Project)", "https://developer.android.com/jetpack/androidx"),
    "com.google.android": ("Google LLC", "https://developer.android.com"),
    "com.google.code.gson": ("Google LLC", "https://github.com/google/gson"),
    "com.google.crypto.tink": ("Google LLC", "https://github.com/tink-crypto/tink-java"),
    "com.google.guava": ("Google LLC", "https://github.com/google/guava"),
    "com.google.errorprone": ("Google LLC", "https://errorprone.info"),
    "com.google.zxing": ("ZXing project", "https://github.com/zxing/zxing"),
    "com.journeyapps": ("JourneyApps", "https://github.com/journeyapps/zxing-android-embedded"),
    "com.squareup": ("Block, Inc. (Square)", "https://square.github.io"),
    "org.jetbrains": ("JetBrains s.r.o.", "https://www.jetbrains.com"),
    "org.jspecify": ("JSpecify", "https://jspecify.dev"),
    "sh.calvin.reorderable": ("Calvin Liang", "https://github.com/Calvin-LL/Reorderable"),
}

TERACOM = ("Teracom", "https://www.teracomsystems.com")


def supplier_for(group):
    best = None
    for prefix, value in SUPPLIERS.items():
        if (group == prefix or group.startswith(prefix + ".")) and (best is None or len(prefix) > len(best[0])):
            best = (prefix, value)
    return best[1] if best else None


def sha512(path):
    h = hashlib.sha512()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def cached_artifact(cache, group, name, version):
    """The .aar or .jar Gradle downloaded for these coordinates, or None (e.g. a Kotlin
    Multiplatform umbrella module, whose code ships in its platform variant)."""
    if cache is None:
        return None
    folder = cache / group / name / version
    if not folder.is_dir():
        return None
    files = [p for p in folder.glob("*/*") if p.suffix in (".aar", ".jar")
             and not p.name.endswith(("-sources.jar", "-javadoc.jar"))]
    files.sort(key=lambda p: (p.suffix != ".aar", len(p.name)))
    return files[0] if files else None


def set_props(component, values):
    props = [p for p in component.get("properties", []) if not p["name"].startswith("bsi:component:")]
    props += [{"name": "bsi:component:" + k, "value": v} for k, v in values.items()]
    component["properties"] = props


def main():
    bom_path, apk_path, email = Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3]
    cache = Path(sys.argv[4]) if len(sys.argv) > 4 else Path.home() / ".gradle/caches/modules-2/files-2.1"
    cache = cache if cache.is_dir() else None
    bom = json.loads(bom_path.read_text())
    meta = bom["metadata"]
    app = meta["component"]
    version = app["version"]

    manufacturer = meta.setdefault("manufacturer", {"name": TERACOM[0], "url": [TERACOM[1]]})
    manufacturer["contact"] = [{"name": "Teracom", "email": email}]
    meta["supplier"] = {"name": TERACOM[0], "url": [TERACOM[1]], "contact": [{"email": email}]}
    app["supplier"] = {"name": TERACOM[0], "url": [TERACOM[1]]}
    app["licenses"] = [{"license": {"name": "Proprietary", "url": TERACOM[1]}}]

    if apk_path.is_file():
        app["hashes"] = [{"alg": "SHA-512", "content": sha512(apk_path)}]
        set_props(app, {"filename": apk_path.name, "executable": "executable",
                        "archive": "archive", "structured": "structured"})
    else:
        print(f"warning: {apk_path} not found, the APK hash is not recorded", file=sys.stderr)

    no_file = []
    for c in bom.get("components", []):
        if c.get("purl", "").find("project_path=") >= 0:  # one of our own modules (:core)
            c["group"], c["version"] = "cc.teracom.app.android", version
            c["supplier"] = {"name": TERACOM[0], "url": [TERACOM[1]]}
            c["licenses"] = [{"license": {"name": "Proprietary", "url": TERACOM[1]}}]
            set_props(c, {"filename": "(compiled into the APK)", "executable": "executable",
                          "archive": "no archive", "structured": "structured"})
            continue
        sup = supplier_for(c.get("group", ""))
        if sup and "supplier" not in c:
            c["supplier"] = {"name": sup[0], "url": [sup[1]]}
        f = cached_artifact(cache, c.get("group", ""), c["name"], c.get("version", ""))
        if f is not None:
            digest = sha512(f)
            hashes = [h for h in c.get("hashes", []) if h["alg"] != "SHA-512"]
            known = {h["alg"]: h["content"] for h in c.get("hashes", [])}
            if "SHA-512" in known and known["SHA-512"] != digest:
                print(f"warning: SHA-512 differs for {c['name']}", file=sys.stderr)
            c["hashes"] = hashes + [{"alg": "SHA-512", "content": digest}]
            set_props(c, {"filename": f.name, "executable": "executable",
                          "archive": "archive", "structured": "structured"})
        elif not any(h["alg"] == "SHA-512" for h in c.get("hashes", [])):
            no_file.append(c["name"])
            set_props(c, {"filename": "(none: metadata module, code ships in its platform variant)",
                          "executable": "non-executable", "archive": "no archive",
                          "structured": "structured"})

    bom["compositions"] = [{"aggregate": "complete", "assemblies": [app["bom-ref"]],
                            "dependencies": [app["bom-ref"]]}]
    bom_path.write_text(json.dumps(bom, indent=2, ensure_ascii=False) + "\n")
    comps = bom.get("components", [])
    print(f"components: {len(comps)}, with supplier: {sum('supplier' in c for c in comps)}, "
          f"with SHA-512: {sum(any(h['alg'] == 'SHA-512' for h in c.get('hashes', [])) for c in comps)}, "
          f"metadata-only modules: {len(no_file)}")


if __name__ == "__main__":
    main()
