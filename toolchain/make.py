#!/usr/bin/env python3
"""Monta o pacote de ferramentas offline.

make.py common                 bibliotecas, DEX e recursos, iguais em todas as arquiteturas
make.py zip aarch64|x86_64     junta o Java e o aapt2 do Termux e cria toolchain/out/ferramentas-ARQ.zip
make.py jdk aarch64|x86_64     o Java completo de que o Gradle precisa: toolchain/out/jdk-ARQ.zip

O android.jar fica de fora: a app descarrega-o da Google.
"""
import glob, hashlib, io, os, re, shutil, subprocess, sys, urllib.request, zipfile
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = f"{ROOT}/toolchain/out"
KIT = f"{OUT}/kit"
SDK = os.environ.get("ANDROID_HOME", "")
A = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", A)


def sh(*a, **k):
    print("+", " ".join(a)[:200], flush=True)
    subprocess.run(a, check=True, **k)


def latest(p):
    return sorted(glob.glob(p), key=lambda x: [int(n) for n in re.findall(r"\d+", os.path.basename(x))])[-1]


def common():
    shutil.rmtree(KIT, ignore_errors=True)
    for d in ("bin", "tools", "libs", "dex", "res"):
        os.makedirs(f"{KIT}/{d}")
    for f in glob.glob(f"{OUT}/tools/*.jar"):
        shutil.copy(f, f"{KIT}/tools/")
    shutil.copy(f"{SDK}/platforms/android-35/android.jar", f"{KIT}/android.jar")
    shutil.copy(f"{ROOT}/app/debug.keystore", KIT)
    bt = latest(f"{SDK}/build-tools/35*")
    shutil.copy(f"{bt}/aapt2", f"{KIT}/bin/aapt2")  # do PC; substituído pelo de Android em zip()
    deps = sorted(set(open(f"{OUT}/deps.txt").read().split("\n")))
    coords, packages, services, res = [], [], {}, {}
    manifest = ET.Element("manifest")
    app = ET.SubElement(manifest, "application")
    for line in deps:
        coord, path = line.split("|")
        g, n, v = coord.split(":")
        coords.append(f"{g}:{n}")
        name = re.sub(r"[^\w.\-]", "_", f"{g}.{n}")
        jars = []
        if path.endswith(".aar"):
            tmp = f"{OUT}/aar/{name}"
            shutil.rmtree(tmp, ignore_errors=True)
            zipfile.ZipFile(path).extractall(tmp)
            jars = [f"{tmp}/classes.jar"] + glob.glob(f"{tmp}/libs/*.jar")
            m = ET.parse(f"{tmp}/AndroidManifest.xml").getroot()
            merge(m, manifest, app)
            if os.path.exists(f"{tmp}/R.txt"):
                packages.append(m.get("package"))
            if glob.glob(f"{tmp}/res/*/*"):
                sh(f"{bt}/aapt2", "compile", "--dir", f"{tmp}/res", "-o", f"{KIT}/res/{name}.zip")
        elif path.endswith(".jar"):
            jars = [path]
        for i, j in enumerate(x for x in jars if os.path.exists(x)):
            with zipfile.ZipFile(j) as z:
                if any(x.endswith(".class") for x in z.namelist()):
                    shutil.copy(j, f"{KIT}/libs/{name}{'-' + str(i) if i else ''}.jar")
                for x in z.namelist():
                    if x.endswith((".class", "/")) or x.startswith("META-INF/") and not x.startswith("META-INF/services/"):
                        continue
                    b = z.read(x)
                    if x.startswith("META-INF/services/"):
                        res[x] = res.get(x, b"") + b + b"\n"
                    elif not x.endswith((".pro", ".proto", ".txt", ".md")):
                        res[x] = b
    with zipfile.ZipFile(f"{KIT}/resources.zip", "w", zipfile.ZIP_DEFLATED) as z:
        for k, b in res.items():
            z.writestr(k, b)
    # BOM e variantes multiplataforma (ex.: ui e ui-android) contam como disponíveis
    extra = [re.sub(r"-(android|jvm)$", "", c) for c in coords] + ["androidx.compose:compose-bom"]
    open(f"{KIT}/coordinates.txt", "w").write("\n".join(sorted(set(coords + extra))))
    open(f"{KIT}/packages.txt", "w").write(":".join(sorted(set(packages))))
    ET.ElementTree(manifest).write(f"{KIT}/manifest.xml", encoding="utf-8", xml_declaration=True)
    r8 = glob.glob(f"{KIT}/tools/r8-*.jar")[0]
    sh("java", "-Xmx4g", "-cp", r8, "com.android.tools.r8.D8", "--release", "--min-api", "24", "--lib", f"{KIT}/android.jar", "--output", f"{KIT}/dex", *sorted(glob.glob(f"{KIT}/libs/*.jar")))
    print(open(f"{KIT}/manifest.xml").read())


def merge(m, manifest, app):
    def key(e):
        return e.tag, e.get(f"{{{A}}}name")

    def clean(e):
        for x in e.iter():
            for k in [k for k in x.attrib if "schemas.android.com/tools" in k]:
                del x.attrib[k]
        return e

    def put(c, parent):
        old = next((x for x in parent if key(x) == key(c)), None)
        if old is None or c.tag == "queries":
            parent.append(c)
        else:
            for k in list(c):
                put(k, old)

    for c in m:
        if c.tag in ("uses-permission", "permission", "queries"):
            put(clean(c), manifest)
        elif c.tag == "application":
            f = c.get(f"{{{A}}}appComponentFactory")
            if f:
                app.set(f"{{{A}}}appComponentFactory", f)
            for k in c:
                put(clean(k), app)


# ---- binários de Android, do repositório do Termux ----

REPO = "https://packages.termux.dev/apt/termux-main/"
SYSTEM = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libz.so", "libOpenSLES.so", "libEGL.so", "libGLESv2.so", "ld-android.so"}
MODULES = "java.base,java.compiler,java.desktop,java.instrument,java.logging,java.management,java.naming,java.prefs,java.xml,jdk.compiler,jdk.unsupported,jdk.zipfs"


def get(u):
    return urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "forja-ci"}), timeout=300).read()


def termux(arch, names):
    idx = {}
    for p in get(f"{REPO}dists/stable/main/binary-{arch}/Packages").decode().split("\n\n"):
        f = dict(re.findall(r"(?m)^([\w-]+): (.*)$", p))
        if "Package" in f:
            idx[f["Package"]] = f
    root = f"{OUT}/termux-{arch}"
    shutil.rmtree(root, ignore_errors=True)
    todo, done = list(names), set()
    while todo:
        n = todo.pop()
        if n in done or n not in idx:
            continue
        done.add(n)
        f = idx[n]
        b = get(REPO + f["Filename"])
        assert hashlib.sha256(b).hexdigest() == f["SHA256"], n
        print(n, f["Version"], len(b), flush=True)
        open(f"{OUT}/p.deb", "wb").write(b)
        subprocess.run(["dpkg-deb", "-x", f"{OUT}/p.deb", root], check=True)
        todo += [re.split(r"[ (|]", d.strip())[0] for d in f.get("Depends", "").split(",") if d.strip()]
    return f"{root}/data/data/com.termux/files/usr"


def needed(f):
    o = subprocess.run(["readelf", "-d", f], capture_output=True, text=True).stdout
    return re.findall(r"\(NEEDED\).*\[(.+?)\]", o)


def pack(arch):
    usr = termux(arch, ["openjdk-17", "openjdk-17-x", "aapt2"])
    jdk = next(d for d in glob.glob(f"{usr}/lib/jvm/*") + glob.glob(f"{usr}/opt/openjdk*") if os.path.exists(f"{d}/lib/modules") or os.path.exists(f"{d}/jmods"))
    print("JDK", jdk, os.listdir(jdk), flush=True)
    jre = f"{KIT}/jre"
    shutil.rmtree(jre, ignore_errors=True)
    if os.path.exists(f"{jdk}/jmods/java.base.jmod"):
        sh("jlink", "--module-path", f"{jdk}/jmods", "--add-modules", MODULES, "--output", jre, "--strip-java-debug-attributes", "--no-header-files", "--no-man-pages")
    else:
        os.makedirs(f"{jre}/bin")
        shutil.copy(f"{jdk}/bin/java", f"{jre}/bin/java")
        shutil.copytree(f"{jdk}/lib", f"{jre}/lib", ignore=shutil.ignore_patterns("src.zip", "ct.sym"))
        shutil.copytree(f"{jdk}/conf", f"{jre}/conf")
    # o compilador refere classes de java.desktop, mas nunca desenha nada
    for f in glob.glob(f"{jre}/lib/*.so"):
        if re.match(r"lib(awt|jawt|font|freetype|javajpeg|jsound|lcms|mlib|splash)", os.path.basename(f)):
            os.remove(f)
    shutil.copy(f"{usr}/bin/aapt2", f"{KIT}/bin/aapt2")
    nat = f"{KIT}/native"
    shutil.rmtree(nat, ignore_errors=True)
    os.makedirs(nat)
    own = {os.path.basename(x) for x in glob.glob(f"{jre}/lib/**/*.so", recursive=True)}
    have = {}
    for f in glob.glob(f"{usr}/lib/**/*.so*", recursive=True):
        if "/jvm/" not in f and os.path.exists(f):
            have.setdefault(os.path.basename(f), f)
    todo = [f"{KIT}/bin/aapt2", f"{jre}/bin/java", f"{jre}/lib/server/libjvm.so"] + [f"{jre}/lib/{x}" for x in own if os.path.exists(f"{jre}/lib/{x}")]
    seen = set()
    while todo:
        for n in needed(todo.pop()):
            if n in seen or n in own:
                continue
            seen.add(n)
            if n in have:
                shutil.copy(os.path.realpath(have[n]), f"{nat}/{n}")
                todo.append(f"{nat}/{n}")
            elif n not in SYSTEM:
                print("AVISO: biblioteca em falta:", n)
    print("nativas:", sorted(os.listdir(nat)))
    for f in glob.glob(f"{jre}/**/*.debuginfo", recursive=True):
        os.remove(f)
    dest = f"{OUT}/ferramentas-{arch}.zip"
    total = 0
    with zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for d, _, fs in sorted(os.walk(KIT)):
            for f in sorted(fs):
                p = os.path.join(d, f)
                r = os.path.relpath(p, KIT)
                if r == "android.jar":
                    continue
                total += os.path.getsize(p)
                # lidos muitas vezes e já comprimidos por dentro
                z.write(p, r, zipfile.ZIP_STORED if f.endswith((".jar", ".zip")) else zipfile.ZIP_DEFLATED)
    for d in sorted(os.listdir(KIT)):
        p = f"{KIT}/{d}"
        s = os.path.getsize(p) if os.path.isfile(p) else sum(os.path.getsize(os.path.join(a, f)) for a, _, fs in os.walk(p) for f in fs)
        print(f"{d:20} {s / 1e6:8.1f} MB")
    print("FERRAMENTAS", arch, hashlib.sha256(open(dest, "rb").read()).hexdigest(), os.path.getsize(dest), total, flush=True)


# o que falta ao Java das ferramentas: as cifras dos servidores, SQL, e o jlink e o jmod que o plugin do Android chama
FULL = "java.se,jdk.charsets,jdk.compiler,jdk.crypto.cryptoki,jdk.crypto.ec,jdk.httpserver,jdk.jartool,jdk.jdeps,jdk.jlink,jdk.management,jdk.naming.dns,jdk.net,jdk.security.auth,jdk.unsupported,jdk.xml.dom,jdk.zipfs"


def jdk(arch):
    """Java para correr o Gradle. Fica à parte das ferramentas: só o descarrega quem quer o Gradle."""
    usr = termux(arch, ["openjdk-17", "openjdk-17-x"])
    home = next(d for d in glob.glob(f"{usr}/lib/jvm/*") + glob.glob(f"{usr}/opt/openjdk*") if os.path.exists(f"{d}/jmods/java.base.jmod"))
    top = f"{OUT}/jdk-{arch}"
    shutil.rmtree(top, ignore_errors=True)
    os.makedirs(f"{top}/native")
    jre = f"{top}/jdk"
    sh("jlink", "--module-path", f"{home}/jmods", "--add-modules", FULL, "--output", jre, "--strip-java-debug-attributes", "--no-header-files", "--no-man-pages", "--compress", "1")
    for f in glob.glob(f"{jre}/**/*.debuginfo", recursive=True):
        os.remove(f)
    # os certificados do Termux são um atalho para outra pasta
    ca = f"{jre}/lib/security/cacerts"
    if os.path.lexists(ca):
        os.remove(ca)
    shutil.copy(os.path.join(os.environ["JAVA_HOME"], "lib/security/cacerts"), ca)
    # sem ecrã: as bibliotecas gráficas pediam o X11
    for f in glob.glob(f"{jre}/lib/*.so"):
        if re.match(r"lib(awt_xawt|jawt|jsound|splash|awt\.|awt_headless|font|freetype|lcms|mlib|javajpeg)", os.path.basename(f)):
            os.remove(f)
    own = {os.path.basename(x) for x in glob.glob(f"{jre}/lib/**/*.so", recursive=True)}
    have = {}
    for f in glob.glob(f"{usr}/lib/**/*.so*", recursive=True):
        if "/jvm/" not in f and os.path.exists(f):
            have.setdefault(os.path.basename(f), f)
    todo = glob.glob(f"{jre}/bin/*") + glob.glob(f"{jre}/lib/**/*.so", recursive=True)
    seen = set()
    while todo:
        for n in needed(todo.pop()):
            if n in seen or n in own or n in SYSTEM:
                continue
            seen.add(n)
            if n in have:
                shutil.copy(os.path.realpath(have[n]), f"{top}/native/{n}")
                todo.append(f"{top}/native/{n}")
            else:
                print("AVISO: biblioteca em falta:", n)
    # o das build-tools do SDK: as classes de que o javac precisa para lambdas com Java 8 e que o android.jar não tem
    m = open(f"{home}/jmods/java.base.jmod", "rb").read()
    with zipfile.ZipFile(io.BytesIO(m[m.index(b"PK"):])) as j, zipfile.ZipFile(f"{top}/core-lambda-stubs.jar", "w", zipfile.ZIP_DEFLATED) as z:
        for n in ("LambdaMetafactory", "SerializedLambda"):
            z.writestr(f"java/lang/invoke/{n}.class", j.read(f"classes/java/lang/invoke/{n}.class"))
    print("nativas:", sorted(os.listdir(f"{top}/native")))
    print("programas:", sorted(os.listdir(f"{jre}/bin")))
    dest = f"{OUT}/jdk-{arch}.zip"
    total = 0
    with zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for d, _, fs in sorted(os.walk(top)):
            for f in sorted(fs):
                p = os.path.join(d, f)
                total += os.path.getsize(p)
                z.write(os.path.realpath(p), os.path.relpath(p, top))
    print("JDK", arch, hashlib.sha256(open(dest, "rb").read()).hexdigest(), os.path.getsize(dest), total, flush=True)


if sys.argv[1] == "common":
    common()
elif sys.argv[1] == "jdk":
    jdk(sys.argv[2])
else:
    pack(sys.argv[2])
