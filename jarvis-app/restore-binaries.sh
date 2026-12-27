#!/bin/sh
set -eu
cd "$(dirname "$0")"
base64 -d app/src/main/assets/everyday-speech.bin.b64 > app/src/main/assets/everyday-speech.bin
base64 -d gradle/wrapper/gradle-wrapper.jar.b64 > gradle/wrapper/gradle-wrapper.jar
