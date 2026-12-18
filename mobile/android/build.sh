#!/usr/bin/env bash
set -euo pipefail

usage() {
  cat <<'HELP'
Usage: build.sh MANIFEST RES_DIR JAVA_DIR OUTPUT.apk [--assets ASSETS_DIR] [JAVA_DIR ...]

Requires JDK 17+, Android SDK Platform 35, Build Tools 35.0.0, Python 3 and zip.
Set ANDROID_HOME (or ANDROID_SDK_ROOT) and optionally JAVA_HOME.
ANDROID_COMPILE_SDK and ANDROID_BUILD_TOOLS_VERSION override the SDK versions.
For a repeatable signing identity, set ICP_ANDROID_KEYSTORE, ICP_ANDROID_KEY_ALIAS
and ICP_ANDROID_STORE_PASS. ICP_ANDROID_KEY_PASS defaults to the store password.
With no keystore, each build generates and discards a temporary test signing key.
HELP
}
die() { echo "Android build: $*" >&2; exit 1; }
[[ ${1:-} != --help && ${1:-} != -h ]] || { usage; exit 0; }
[[ $# -ge 4 ]] || { usage >&2; exit 2; }
manifest=$1; resources=$2; source_dirs=("$3"); output=$4
shift 4
assets=()
while [[ $# -gt 0 ]]; do
  case $1 in
    --assets)
      [[ $# -ge 2 && -d $2 ]] || die "--assets requires an existing directory"
      [[ ${#assets[@]} -eq 0 ]] || die "only one assets directory is supported"
      assets=(-A "$2"); shift 2 ;;
    -*) die "unknown option: $1" ;;
    *) source_dirs+=("$1"); shift ;;
  esac
done
[[ -f $manifest && -d $resources ]] || die "manifest or resource directory missing"
for dir in "${source_dirs[@]}"; do [[ -d $dir ]] || die "source directory missing: $dir"; done
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
[[ -n $sdk ]] || die "set ANDROID_HOME to an installed Android SDK"
tools=$sdk/build-tools/${ANDROID_BUILD_TOOLS_VERSION:-35.0.0}
android_jar=$sdk/platforms/android-${ANDROID_COMPILE_SDK:-35}/android.jar
[[ -r $android_jar ]] || die "missing SDK platform: $android_jar"
for tool in aapt2 d8 zipalign apksigner; do
  [[ -x $tools/$tool ]] || die "missing Build Tools executable: $tools/$tool"
done
[[ -z ${JAVA_HOME:-} ]] || export PATH="$JAVA_HOME/bin:$PATH"
for tool in javac keytool jar python3 zip; do command -v "$tool" >/dev/null || die "missing $tool"; done

min_sdk=$(python3 - "$manifest" <<'PY'
import sys
import xml.etree.ElementTree as ET
uses = ET.parse(sys.argv[1]).find("uses-sdk")
value = uses.get("{http://schemas.android.com/apk/res/android}minSdkVersion") if uses is not None else None
if value is None or not value.isdigit() or int(value) < 1:
    sys.exit("Android build: manifest needs a numeric minSdkVersion")
print(value)
PY
)
work=$(mktemp -d)
staged=''
cleanup() {
  rm -rf "$work"
  if [[ -n $staged ]]; then rm -f "$staged"; fi
}
trap cleanup EXIT
mkdir -p "$work/gen" "$work/classes" "$work/dex"
"$tools/aapt2" compile --dir "$resources" -o "$work/res.zip"
"$tools/aapt2" link --manifest "$manifest" -I "$android_jar" --java "$work/gen" \
  -o "$work/resources.apk" "${assets[@]}" "$work/res.zip"

sources=()
while IFS= read -r -d '' file; do sources+=("$file"); done < <(
  find "${source_dirs[@]}" "$work/gen" -name '*.java' -type f -print0
)
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$tools/core-lambda-stubs.jar:$android_jar" \
  -d "$work/classes" "${sources[@]}"
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --release --min-api "$min_sdk" --lib "$android_jar" \
  --output "$work/dex" "$work/classes.jar"
zip -q -j "$work/resources.apk" "$work/dex/"*.dex
"$tools/zipalign" -f 4 "$work/resources.apk" "$work/aligned.apk"

keystore=${ICP_ANDROID_KEYSTORE:-}
if [[ -n $keystore ]]; then
  [[ -f $keystore && -n ${ICP_ANDROID_KEY_ALIAS:-} && -n ${ICP_ANDROID_STORE_PASS:-} ]] ||
    die "external signing requires a keystore file, ICP_ANDROID_KEY_ALIAS and ICP_ANDROID_STORE_PASS"
  export ICP_ANDROID_KEY_PASS=${ICP_ANDROID_KEY_PASS:-$ICP_ANDROID_STORE_PASS}
else
  keystore=$work/test.p12
  ICP_ANDROID_KEY_ALIAS=icp-test
  ICP_ANDROID_STORE_PASS=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
  export ICP_ANDROID_STORE_PASS ICP_ANDROID_KEY_PASS=$ICP_ANDROID_STORE_PASS
  keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$keystore" \
    -alias "$ICP_ANDROID_KEY_ALIAS" -storepass:env ICP_ANDROID_STORE_PASS \
    -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=ICP Local Test'
  echo "Using a temporary test certificate for this APK." >&2
fi
"$tools/apksigner" sign --ks "$keystore" --ks-key-alias "$ICP_ANDROID_KEY_ALIAS" \
  --ks-pass env:ICP_ANDROID_STORE_PASS --key-pass env:ICP_ANDROID_KEY_PASS \
  --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
"$tools/zipalign" -c 4 "$work/signed.apk"
"$tools/apksigner" verify --verbose --print-certs "$work/signed.apk"
mkdir -p "$(dirname "$output")"
staged=$(mktemp "$(dirname "$output")/.icp-apk.XXXXXXXX")
cp "$work/signed.apk" "$staged"
mv -f "$staged" "$output"
staged=''
echo "Built $output"
