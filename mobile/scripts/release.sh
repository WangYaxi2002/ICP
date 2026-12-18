#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

# Keep both private keys outside the checkout and out of the web and API images.
signing=${ICP_ANDROID_SIGNING_DIR:-../../.icp-signing}
store="$signing/icp-release.p12"
password_file="$signing/icp-release-password.txt"
if [[ ! -s "$store" || ! -s "$password_file" ]]; then
  echo "Set ICP_ANDROID_SIGNING_DIR to the directory containing the release keystore and password file." >&2
  exit 1
fi

npm run build
password=$(<"$password_file")
for app in ledger weight; do
  ICP_ANDROID_KEYSTORE="$store" ICP_ANDROID_KEY_ALIAS="icp-$app" \
    ICP_ANDROID_STORE_PASS="$password" ICP_ANDROID_KEY_PASS="$password" \
    node scripts/package.mjs "$app"
done
unset password

# The unprivileged API sees only the read-only bind mount inside the private parent.
mkdir -p ../private/apks
chmod 700 ../private
chmod 711 ../private/apks
for app in ledger weight; do
  name="icp-$app.apk"
  staged=$(mktemp "../private/apks/.$name.XXXXXXXX")
  install -m 0644 "dist/$name" "$staged"
  mv -f "$staged" "../private/apks/$name"
done
