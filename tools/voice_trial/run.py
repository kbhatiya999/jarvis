"""Typed trial of the few-family-doors design (docs/design-v2/5-voice.md). Run: mise run tilt:voice-trial [probe|run].

A: today's tools, picked by the live model. B: eight doors, then Gemini Decision picks the action.
C: eight doors whose action list is in the tool, one call.
D (mode "fair"): Decision alone on the doors C picked. Nothing in the app is touched; every tool call is only recorded.

The key comes from JARVIS_EVAL_KEY (the project's fnox environment) and is never printed or written.
"""
import asyncio
import json
import os
import statistics
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

import websockets

HERE = Path(__file__).parent
RESULTS = HERE / "results.jsonl"  # one line per sentence and arm; rerunning skips what is already there
HOST = "generativelanguage.googleapis.com"
LIVE_MODEL = os.environ.get("VOICE_TRIAL_LIVE_MODEL", "gemini-3.8-live")
DECISION_MODEL = "gemini-decision-2"
GAP_S = float(os.environ.get("VOICE_TRIAL_GAP_S", "3"))
KEY = os.environ.get("JARVIS_EVAL_KEY", "")

SYSTEM = (
    "You are Jarvis, a voice coach running one person's PARA and GTD system. When they ask for something a tool does, "
    "call that tool at once, before saying anything. Do not ask for confirmation first; the app does that. "
    "Call one tool, for the first request only."
)


def clean(text):
    return str(text).replace(KEY, "***") if KEY else str(text)


def rest(path, body=None):
    """(status, json) from the REST API; the key goes in a header, never in the address."""
    req = urllib.request.Request(
        f"https://{HOST}/v1beta/{path}",
        data=None if body is None else json.dumps(body).encode(),
        headers={"x-goog-api-key": KEY, "Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, json.load(resp)
    except urllib.error.HTTPError as e:
        return e.code, {"error": clean(e.read().decode(errors="replace"))[:600]}
    except (urllib.error.URLError, TimeoutError) as e:
        return 0, {"error": clean(e)[:300]}


async def live_call(text, tools, context=""):
    """One fresh live session, one typed turn. Returns the first tool call, or None if the model only talked."""
    url = f"wss://{HOST}/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    system = SYSTEM + (f"\nJust before this, they said: {context}" if context else "")
    setup = {"setup": {
        "model": f"models/{LIVE_MODEL}",
        "generationConfig": {"responseModalities": ["AUDIO"]},
        "systemInstruction": {"parts": [{"text": system}]},
        "tools": [{"functionDeclarations": [dict(t, behavior="BLOCKING") for t in tools]}],
    }}
    async with websockets.connect(url, additional_headers={"x-goog-api-key": KEY}, max_size=None) as ws:
        await ws.send(json.dumps(setup))
        first = json.loads(await asyncio.wait_for(ws.recv(), 20))
        if "setupComplete" not in first:
            raise RuntimeError(f"setup refused: {clean(first)[:300]}")
        sent = time.monotonic()
        await ws.send(json.dumps({"realtimeInput": {"text": text}}))
        while True:
            msg = json.loads(await asyncio.wait_for(ws.recv(), 30))
            calls = msg.get("toolCall", {}).get("functionCalls")
            if calls:
                return {"name": calls[0]["name"], "args": calls[0].get("args", {}), "ms": int((time.monotonic() - sent) * 1000)}
            if msg.get("serverContent", {}).get("turnComplete"):
                return {"name": None, "args": {}, "ms": int((time.monotonic() - sent) * 1000)}


def params(props, required=()):
    return {"type": "OBJECT", "properties": props, "required": list(required)}


def actions_of(door):
    return {name: desc for fam in door["families"] for name, desc in fam["actions"].items()}


def door_tools(doors, with_action):
    tools = []
    for door in doors:
        props = {"words": {"type": "STRING", "description": "What they said, in their words."}}
        props.update({k: {"type": "STRING", "description": v} for k, v in door.get("slots", {}).items() if k != "words"})
        required = ["words"]
        description = door["description"]
        if with_action or door["name"] == "session":
            acts = actions_of(door)
            props["action"] = {"type": "STRING", "enum": list(acts)}
            description += " Actions: " + "; ".join(f"{a} = {d}" for a, d in acts.items())
            required.append("action")
        tools.append({"name": door["name"], "description": description, "parameters": params(props, required)})
    return tools


def decide(door, text, context):
    """One Decision request: which family, and which action in each family (at most 8 plus none per question)."""
    questions = {}
    if len(door["families"]) > 1:
        questions["family"] = {"type": "choice", "instructions": "Which group of actions is the person asking for?",
                               "criteria": {f["id"]: f["description"] for f in door["families"]}}
    for fam in door["families"]:
        questions[fam["id"]] = {"type": "choice", "instructions": "Which one action is the person asking for, first request only?",
                                "criteria": dict(fam["actions"], none="none of these")}
    said = (f"Earlier they said: {context}\n" if context else "") + f"They said: {text}"
    start = time.monotonic()
    status, body = rest("decisions", {"model": DECISION_MODEL, "input": said, "questions": questions})
    ms = int((time.monotonic() - start) * 1000)
    if status != 200:
        raise RuntimeError(f"decision {status}: {body.get('error')}")
    answers = body["answers"]
    family = answers["family"]["choice"] if "family" in answers else door["families"][0]["id"]
    return {"action": answers[family]["choice"], "confidence": answers[family].get("confidence"), "ms": ms,
            "tokens": body.get("usage", {}).get("total_tokens")}


async def trial_one(arm, case, tools_today, doors):
    text, context = case["text"], case.get("context", "")
    if arm == "A":
        call = await live_call(text, tools_today, context)
        return {"pick": call["name"], "live_ms": call["ms"]}
    call = await live_call(text, door_tools(doors, with_action=arm == "C"), context)
    out = {"pick": call["name"], "live_ms": call["ms"], "action": call["args"].get("action")}
    door = next((d for d in doors if d["name"] == call["name"]), None)
    if arm == "B" and door and door["name"] != "session":
        d = decide(door, text, context)
        out.update(action=d["action"], decision_ms=d["ms"], confidence=d["confidence"], decision_tokens=d["tokens"])
    return out


def load():
    tools_today = json.loads((HERE / "tools_today.json").read_text())
    doors = json.loads((HERE / "doors.json").read_text())["doors"]
    cases = [json.loads(line) for line in (HERE / "sentences.jsonl").read_text().splitlines() if line.strip()]
    return tools_today, doors, cases


async def probe():
    status, body = rest("models?pageSize=200")
    names = [m["name"].split("/")[-1] for m in body.get("models", [])]
    print("models:", status, [n for n in names if "live" in n or "decision" in n or "flash-lite" in n] or body.get("error"))
    status, body = rest("decisions", {"model": DECISION_MODEL, "input": "They said: add milk to my list",
                                      "questions": {"q": {"type": "choice", "instructions": "Which?",
                                                          "criteria": {"add": "save something", "none": "other"}}}})
    print("decision:", status, clean(body)[:300])
    tool = {"name": "add", "description": "Save something new.", "parameters": params({"words": {"type": "STRING"}}, ["words"])}
    try:
        print("live:", await live_call("add milk to my list", [tool]))
    except Exception as e:  # the probe exists to show whatever goes wrong
        print("live failed:", type(e).__name__, clean(e)[:400])


async def run():
    tools_today, doors, cases = load()
    done = set()
    if RESULTS.exists():
        done = {(r["id"], r["arm"]) for r in map(json.loads, RESULTS.read_text().splitlines()) if "error" not in r}
    failures = 0
    total = len(cases) * 3
    # Arms interleave per sentence, so a quota stop leaves them comparable.
    for case in cases:
        for arm in "ABC":
            if (case["id"], arm) in done:
                continue
            row = {"id": case["id"], "arm": arm}
            for attempt in range(3):
                try:
                    row.update(await trial_one(arm, case, tools_today, doors))
                    row.pop("error", None)
                    failures = 0
                    break
                except Exception as e:  # quota and network errors: wait, retry, then record
                    row["error"] = clean(f"{type(e).__name__}: {e}")[:300]
                    print(f"#{case['id']} {arm} try {attempt + 1}: {row['error']}", flush=True)
                    await asyncio.sleep(20 * (attempt + 1))
            with RESULTS.open("a") as f:
                f.write(json.dumps(row) + "\n")
            if "error" in row:
                failures += 1
                if failures >= 5:
                    print("Stopped: five in a row failed (quota?). Run again later; finished ones are kept.")
                    return score()
            else:
                done.add((case["id"], arm))
                if len(done) % 30 == 0:
                    print(f"{len(done)}/{total} done", flush=True)
            await asyncio.sleep(GAP_S)
    score()


async def fair():
    """D: Decision alone, given the door the live model picked in C, so B's thinner door texts do not count against it."""
    _, doors, cases = load()
    rows = [json.loads(line) for line in RESULTS.read_text().splitlines()]
    picked = {r["id"]: r["pick"] for r in rows if r["arm"] == "C" and "error" not in r}
    done = {r["id"] for r in rows if r["arm"] == "D" and "error" not in r}
    for case in cases:
        door = next((d for d in doors if d["name"] == picked.get(case["id"])), None)
        if case["id"] in done or not door or door["name"] == "session":
            continue
        d = None
        for attempt in range(4):  # the API answers 403 now and then; a short wait clears it
            try:
                d = decide(door, case["text"], case.get("context", ""))
                break
            except Exception as e:
                print(f"#{case['id']} try {attempt + 1}: {clean(e)[:80]}")
                await asyncio.sleep(20 * (attempt + 1))
        if d is None:
            break
        with RESULTS.open("a") as f:
            f.write(json.dumps({"id": case["id"], "arm": "D", "pick": door["name"], "action": d["action"],
                                "decision_ms": d["ms"], "confidence": d["confidence"]}) + "\n")
        await asyncio.sleep(1)
    by_id = {c["id"]: c for c in cases}
    got = [r for r in map(json.loads, RESULTS.read_text().splitlines()) if r["arm"] == "D"]
    for group in ("all", "plain", "hinglish", "multi", "destructive"):
        part = [r for r in got if group == "all" or by_id[r["id"]]["group"] == group]
        ok = sum(r["action"] in {by_id[r["id"]]["action"], *by_id[r["id"]].get("also_ok", [])} for r in part)
        print(f"D {group:12} n={len(part):3}  right {ok / max(1, len(part)):.0%}")
    print("D answered none:", sum(r["action"] == "none" for r in got))
    sure = [r for r in got if (r["confidence"] or 0) >= 0.8]
    ok = sum(r["action"] in {by_id[r["id"]]["action"], *by_id[r["id"]].get("also_ok", [])} for r in sure)
    print(f"D when confidence >= 0.8: n={len(sure)}, right {ok / max(1, len(sure)):.0%}")


def pct(values, p):
    return sorted(values)[min(len(values) - 1, int(p * len(values)))] if values else None


def score():
    tools_today, doors, cases = load()
    by_id = {c["id"]: c for c in cases}
    door_of = {a: d["name"] for d in doors for a in actions_of(d)}
    rows = {}
    for r in map(json.loads, RESULTS.read_text().splitlines()):
        if "error" not in r:
            rows[(r["id"], r["arm"])] = r
    # Only sentences every arm finished, so the arms are compared on the same set.
    ids = sorted(i for i in by_id if all((i, a) in rows for a in "ABC"))
    print(f"\nScored {len(ids)} of {len(cases)} sentences (finished in all three arms). Live model: {LIVE_MODEL}")
    if not ids:
        return
    for arm in "ABC":
        print(f"\n== {arm}")
        for group in ("all", "plain", "hinglish", "multi", "destructive"):
            picked = [i for i in ids if group == "all" or by_id[i]["group"] == group]
            if not picked:
                continue
            door_ok = action_ok = 0
            for i in picked:
                c, r = by_id[i], rows[(i, arm)]
                if arm == "A":
                    action_ok += r["pick"] in c["today_ok"]
                else:
                    good = {c["action"], *c.get("also_ok", [])}
                    door_ok += r["pick"] in {door_of[a] for a in good if a in door_of}
                    action_ok += r.get("action") in good and r["pick"] is not None
            door = "" if arm == "A" else f"door {door_ok / len(picked):.0%}, "
            print(f"  {group:12} n={len(picked):3}  {door}right {action_ok / len(picked):.0%}")
        live = [rows[(i, arm)]["live_ms"] for i in ids]
        print(f"  no tool called: {sum(rows[(i, arm)]['pick'] is None for i in ids)}")
        print(f"  live pick ms: median {int(statistics.median(live))}, p95 {pct(live, .95)}")
        second = [rows[(i, arm)]["decision_ms"] for i in ids if "decision_ms" in rows[(i, arm)]]
        if second:
            tokens = [rows[(i, arm)].get("decision_tokens") or 0 for i in ids if "decision_ms" in rows[(i, arm)]]
            print(f"  second pick ms: median {int(statistics.median(second))}, p95 {pct(second, .95)}; tokens mean {int(statistics.mean(tokens))}")


if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else "probe"
    if mode == "score":
        score()
    elif not KEY or not os.environ.get("JARVIS_EVAL_MODEL", "").startswith("gemini:"):
        sys.exit("Needs JARVIS_EVAL_KEY and a gemini: JARVIS_EVAL_MODEL from the project's fnox environment.")
    else:
        asyncio.run({"probe": probe, "fair": fair}.get(mode, run)())
