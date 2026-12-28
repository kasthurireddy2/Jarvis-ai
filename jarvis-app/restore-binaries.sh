#!/bin/sh
set -eu
cd "$(dirname "$0")"
base64 -d app/src/main/assets/everyday-speech.bin.b64 > app/src/main/assets/everyday-speech.bin
base64 -d gradle/wrapper/gradle-wrapper.jar.b64 > gradle/wrapper/gradle-wrapper.jar
for f in $(find app/src/main/res -name '*.png.b64'); do
  base64 -d "$f" > "${f%.b64}"
done
