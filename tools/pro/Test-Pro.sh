#!/bin/sh
# Testa as contas (Kelvin, falsa cor, forma de onda, timecode, tempo restante). Precisa de kotlinc.
set -e
cd "$(dirname "$0")/../.."
P=app/src/main/java/com/example/procam
T=$(mktemp -d)
kotlinc $P/WhiteBalance.kt $P/Monitor.kt tools/pro/ProTest.kt -include-runtime -d "$T/t.jar"
java -cp "$T/t.jar" ProTestKt
