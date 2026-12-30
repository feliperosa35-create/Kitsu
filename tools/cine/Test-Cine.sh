#!/usr/bin/env bash
# Teste local do motor de cinema (sem Android). Precisa de Kotlin CLI 1.9.x e JDK 17+ no PATH.
set -e
P=app/src/main/java/com/example/procam
T=$(mktemp -d)
python3 - "$P" "$T" <<'PY'
import sys
p, t = sys.argv[1], sys.argv[2]
s = open(p + '/FilmLut.kt', encoding='utf-8').read()
s = s[:s.index('/** LUTs importadas')].replace('import android.content.Context\n', '')
open(t + '/FilmLutPart.kt', 'w', encoding='utf-8').write(s)
PY
cp $P/NativeFilmTable.kt $P/FilmGrades.kt $P/CineGrade.kt $P/Obsidiana.kt $P/Toned.kt tools/cine/CineTest.kt tools/cine/LutColorStub.kt "$T"/
kotlinc "$T"/*.kt -include-runtime -d "$T/cine.jar" 2>&1 | grep -E "error" && exit 1
java -jar "$T/cine.jar"
