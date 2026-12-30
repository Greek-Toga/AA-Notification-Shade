#!/usr/bin/env python3
"""Resolve an Android library's runtime dependency graph from Google Maven + Maven Central
using Gradle module metadata (falls back to POMs). Highest version wins, constraints applied.
Usage: resolve.py OUTDIR group:artifact:version [...]"""
import json, os, re, sys, urllib.request, urllib.error, xml.etree.ElementTree as ET

REPOS = ["https://dl.google.com/android/maven2/", "https://repo1.maven.org/maven2/"]
cache = {}

def fetch(path):
    if path in cache: return cache[path]
    for r in REPOS:
        for attempt in range(4):
            try:
                with urllib.request.urlopen(r + path, timeout=60) as f:
                    cache[path] = f.read(); return cache[path]
            except urllib.error.HTTPError as e:
                if e.code == 404: break      # not in this repository
            except Exception:
                pass                         # network hiccup: try again
    cache[path] = None
    return None

def gpath(g, a, v, fname): return f"{g.replace('.', '/')}/{a}/{v}/{fname}"

def vkey(v):
    m = re.match(r"([\d.]+)(?:-([a-z]+)(\d*))?", v)
    nums = [int(x) for x in m.group(1).strip('.').split('.')] if m else [0]
    nums += [0] * (4 - len(nums))
    rank = {"alpha": 0, "beta": 1, "rc": 2}.get(m.group(2), 3) if m and m.group(2) else 3
    return (nums, rank, int(m.group(3)) if m and m.group(3) else 0)

def pick_variant(mod):
    vs = mod.get("variants", [])
    def score(v):
        at = v.get("attributes", {}); s = 0
        if at.get("org.gradle.usage") == "java-runtime": s += 10
        elif at.get("org.gradle.usage") == "java-api": s += 2
        else: return -1
        p = at.get("org.jetbrains.kotlin.platform.type")
        if p == "androidJvm": s += 5
        elif p == "jvm": s += 3
        elif p: return -1
        if at.get("org.gradle.category", "library") != "library": return -1
        if "sources" in v["name"].lower() or "javadoc" in v["name"].lower(): return -1
        return s
    best = max(vs, key=score, default=None)
    return best if best and score(best) >= 0 else None

def pom_info(g, a, v):
    data = fetch(gpath(g, a, v, f"{a}-{v}.pom"))
    if not data: return None, []
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    root = ET.fromstring(data)
    pk = root.find("m:packaging", ns)
    deps = []
    for d in root.findall("m:dependencies/m:dependency", ns):
        sc = (d.findtext("m:scope", "compile", ns) or "compile").strip()
        if sc not in ("compile", "runtime") or (d.findtext("m:optional", "", ns) or "").strip() == "true":
            continue
        dv = (d.findtext("m:version", "", ns) or "").strip().strip("[]").split(",")[0]
        deps.append((d.findtext("m:groupId", "", ns).strip(), d.findtext("m:artifactId", "", ns).strip(), dv))
    return (pk.text.strip() if pk is not None else "jar"), deps

def info(g, a, v):
    """returns (file_url_path or None, deps[(g,a,v)], constraints[(g,a,v)], redirect (g,a,v) or None)"""
    data = fetch(gpath(g, a, v, f"{a}-{v}.module"))
    if data:
        mod = json.loads(data); var = pick_variant(mod)
        if var is None: return None, [], [], None
        if "available-at" in var:
            av = var["available-at"]; return None, [], [], (av["group"], av["module"], av["version"])
        deps = [(d["group"], d["module"], d["version"].get("requires") or d["version"].get("strictly") or d["version"].get("prefers"))
                for d in var.get("dependencies", []) if d.get("version")]
        cons = [(d["group"], d["module"], d["version"].get("requires") or d["version"].get("strictly"))
                for d in var.get("dependencyConstraints", []) if d.get("version")]
        files = [f["url"] for f in var.get("files", []) if f["url"].endswith((".aar", ".jar"))]
        return (gpath(g, a, v, files[0]) if files else None), deps, cons, None
    pk, deps = pom_info(g, a, v)
    if pk is None: return None, [], [], None
    ext = "aar" if pk == "aar" else "jar"
    p = gpath(g, a, v, f"{a}-{v}.{ext}")
    if ext == "jar" and fetch(p) is None:
        p = gpath(g, a, v, f"{a}-{v}.aar")
    return p, deps, [], None

def main():
    out = sys.argv[1]; os.makedirs(out, exist_ok=True)
    want = {}; cons = {}
    queue = []
    def request(g, a, v):
        if not v: return
        cur = want.get((g, a))
        if cur is None or vkey(v) > vkey(cur):
            want[(g, a)] = v; queue.append((g, a))
    for c in sys.argv[2:]:
        g, a, v = c.split(":"); request(g, a, v)
    files = {}
    while queue:
        g, a = queue.pop(0); v = want[(g, a)]
        if (g, a) in cons and vkey(cons[(g, a)]) > vkey(v):
            v = cons[(g, a)]; want[(g, a)] = v
        f, deps, cs, redir = info(g, a, v)
        for cg, ca, cv in cs:
            if cv and (cg, ca) not in cons or (cv and vkey(cv) > vkey(cons[(cg, ca)])):
                cons[(cg, ca)] = cv
                if (cg, ca) in want and vkey(cv) > vkey(want[(cg, ca)]):
                    request(cg, ca, cv)
        if redir:
            files.pop((g, a), None); request(*redir); continue
        if f: files[(g, a)] = (v, f)
        for d in deps: request(*d)
    for (g, a), (v, f) in sorted(files.items()):
        if want[(g, a)] != v: continue
        data = fetch(f)
        if data is None:
            print("MISSING", g, a, v, f); continue
        name = f"{g}__{a}-{v}.{f.rsplit('.', 1)[1]}"
        open(os.path.join(out, name), "wb").write(data)
        print(name)

main()
