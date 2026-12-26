#!/usr/bin/env python3
"""Verify Android-style ICU regex syntax against the host's native ICU library.
This catches the unmatched closing brace accepted by Java's regex but rejected by ICU.
Run from any directory on a Linux host with libicui18n.
"""
import ctypes as C
import ctypes.util
import json
from pathlib import Path
import re

root = Path(__file__).resolve().parents[2]
source = (root / "app/src/main/java/com/example/procam/TranslationCatalog.kt").read_text()
entries = json.loads((root / "app/src/main/assets/kitsu_en.json").read_text())
libname = ctypes.util.find_library("icui18n")
if not libname:
    raise RuntimeError("Install the native ICU library before running this check.")
lib = C.CDLL(libname)
version = re.search(r"\.so\.(\d+)", libname)
def fn(name):
    return getattr(lib, name + "_" + version.group(1)) if version else getattr(lib, name)
open_rx = fn("uregex_open")
open_rx.argtypes = [C.POINTER(C.c_uint16), C.c_int32, C.c_uint32, C.c_void_p, C.POINTER(C.c_int32)]
open_rx.restype = C.c_void_p
close_rx = fn("uregex_close")
close_rx.argtypes = [C.c_void_p]
set_text = fn("uregex_setText")
set_text.argtypes = [C.c_void_p, C.POINTER(C.c_uint16), C.c_int32, C.POINTER(C.c_int32)]
match_rx = fn("uregex_matches")
match_rx.argtypes = [C.c_void_p, C.c_int32, C.POINTER(C.c_int32)]
match_rx.restype = C.c_int8

def utf16(text):
    b = text.encode("utf-16-le")
    return (C.c_uint16 * (len(b)//2)).from_buffer_copy(b)

def check(pattern, sample=None, should_fail=False):
    pattern_chars = utf16(pattern)
    error = C.c_int32(0)
    rx = open_rx(pattern_chars, len(pattern_chars), 0, None, C.byref(error))
    try:
        if should_fail:
            assert not rx or error.value > 0, (pattern, "expected ICU rejection")
            return
        assert rx and error.value <= 0, (pattern, error.value)
        if sample is not None:
            text = utf16(sample)
            set_text(rx, text, len(text), C.byref(error))
            result = match_rx(rx, -1, C.byref(error))
            assert result and error.value <= 0, (pattern, sample, error.value)
    finally:
        if rx:
            close_rx(rx)

# Extract direct patterns from the current Kotlin implementation.
tokens = re.search(r'private val tokens = Regex\("""(.*?)"""\)', source).group(1)
separator = re.search(r'private val separator = Regex\("""(.*?)"""\)', source).group(1)
check(r"\{(\d+)}", should_fail=True)
check(tokens, "{42}")
check(separator, " · ")
print("Confirmed: former unescaped } rejected; current token and separator accepted.")

def quote(text):
    # java.util.regex.Pattern.quote, also used by Kotlin Regex.escape.
    return r"\Q" + text.replace(r"\E", r"\E\\E\Q") + r"\E"

count = 0
for key, value in entries.items():
    matches = list(re.finditer(tokens, key))
    if not matches:
        continue
    fixed = re.sub(tokens, "", key)
    if sum(c.isalpha() for c in fixed) < 3:
        continue
    pattern = "^"
    end = 0
    for match in matches:
        pattern += quote(key[end:match.start()]) + r"([\s\S]*?)"
        end = match.end()
    pattern += quote(key[end:]) + "$"
    sample = re.sub(tokens, lambda m: "sample" + m.group(1), key)
    check(pattern, sample)
    count += 1
print(f"PASS: {count} generated template patterns, {len(entries)} catalog entries; {libname}.")
