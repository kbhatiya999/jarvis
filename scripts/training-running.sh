#!/usr/bin/env bash
# 147/1.12 Succeeds while a voice training (or the export of one) runs. The one check behind every "stop" that must not end it.
# Matches how tools/persona_studio/core/distill.py starts them; the bare word "piper" also matched open logs and searches.
# Not anchored to the start: the path to Python may hold spaces, and missing a real training is the worse mistake.
pgrep -f '[Pp]ython[0-9.]* .*distill_piper\.py (train|export)' >/dev/null 2>&1
