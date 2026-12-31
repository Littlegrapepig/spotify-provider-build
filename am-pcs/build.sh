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

javac -encoding UTF-8 --release 8 -d out/test am-pcs/bridge/Schema.java am-pcs/check/SchemaTest.java
java -cp out/test org.pcs.ambridge.SchemaTest
bt=$(dirname "$d8")
mkdir -p out/bridge out/bridge-dex
javac -encoding UTF-8 --release 8 -cp "$android" -d out/bridge am-pcs/bridge/*.java
jar cf out/helper.jar -C out/bridge .
"$d8" --release --min-api 28 --lib "$android" --output out/bridge-dex out/helper.jar
"$bt/aapt2" link -I "$android" --manifest am-pcs/bridge/AndroidManifest.xml -o out/bare.apk
(cd out/bridge-dex && zip -q ../bare.apk classes*.dex)
"$bt/zipalign" -f 4 out/bare.apk out/aligned.apk
# Per-run ephemeral preview signing key. Never upload this file.
key=$(mktemp -d)
trap 'rm -f "$key/test.p12"; rmdir "$key"' EXIT
export EPHEMERAL=$(openssl rand -hex 24)
keytool -genkeypair -noprompt -keystore "$key/test.p12" -alias preview -keyalg RSA -keysize 3072 -validity 3650 -storepass:env EPHEMERAL -dname "CN=PCS Bridge Preview"
"$bt/apksigner" sign --ks "$key/test.p12" --ks-pass env:EPHEMERAL --out out/PCS-Bridge.apk out/aligned.apk
"$bt/apksigner" verify --verbose out/PCS-Bridge.apk
"$bt/aapt2" dump permissions out/PCS-Bridge.apk
sha256sum out/PCS-Bridge.apk
