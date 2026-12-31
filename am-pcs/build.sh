#!/usr/bin/env bash
set -euo pipefail
android=$1
d8=$2
javac -encoding UTF-8 --release 8 -d out/test am-pcs/src/Engine.java am-pcs/src/Adapter.java am-pcs/tests/*.java
java -cp out/test org.pcs.am.EngineTest
java -cp out/test org.pcs.am.AdapterTest
if [[ ! -e am-pcs/src/Plugin.java ]]; then exit 0; fi
javac -encoding UTF-8 --release 8 -cp "$android:out/api.jar" -d out/plugin am-pcs/src/*.java
jar cf out/plugin.jar -C out/plugin .
"$d8" --release --min-api 26 --lib "$android" --classpath out/api.jar --output out/dex out/plugin.jar
(cd out/dex && zip -q ../code.jar classes*.dex)
cp am-pcs/plugin.json out/
(cd out && zip -q AM-PCS.zip plugin.json code.jar && sha256sum AM-PCS.zip)
python3 - <<'PY'
import json, zipfile, io
with zipfile.ZipFile("out/AM-PCS.zip") as z:
    assert set(z.namelist())=={"plugin.json","code.jar"} and z.testzip() is None
    p=json.loads(z.read("plugin.json"))
    with zipfile.ZipFile(io.BytesIO(z.read("code.jar"))) as jar:
        d=jar.read("classes.dex")
        assert d.startswith(b"dex\n") and ("L"+p["entryClass"].replace(".","/")+";").encode() in d
        assert b"Lorg/pcs/am/EngineTest;" not in d
        print("PASS plugin layout, DEX and entry class", p["versionName"], len(d))
PY
