"""The six kb scenarios (docs/usecases) replayed against the PARA-close schema, plus a PARA lifecycle scenario.

Each scenario seeds its extra state, then walks kb's messages: writes through Para, reads through Reads, asserts the
behaviour the docs (and their gap fixes G1..G25) expect. t.file() counts what was filed; a fork is an item with more than
one defensible home or type. Home rule used throughout: it advances a live Project -> IN the Project; else the most
specific Area whose charter fits; else a Resource; else the inbox. An Obstacle goes IN the Project it blocks only if it
would end with that Project; a recurring pattern about kb himself goes IN an Area.
"""
import datetime as dt

from harness import D, Run
from model import Para
from reads import Reads
from seed import EVERY_DAY

SCENARIOS = []


def scenario(title, start):
    def deco(fn):
        SCENARIOS.append((fn.__name__, title, start, fn))
        return fn
    return deco


def titles(rows, key="title"):
    return [r[key] for r in rows]


# ============================================================================ 01 a day that went sideways
@scenario("A day that went sideways", "2026-11-30 13:55")
def s01(t: Run, P: Para, R: Reads):
    P.project("t4102", "PROJ-4102 JSON log format check", "Log format check done", serves="office", key="PROJ-4102")
    P.obstacle("o-logs", "Unclear whether the logging ask is client side or server side", "t4102", blocks=["t4102"], event="seed")
    P.project("t4151", "PROJ-4151 Python 3.14 upgrade", "Upgrade merged and released", serves="office", key="PROJ-4151", criticality=2)
    P.obstacle("o-pydantic", "A dependency pins Pydantic v1", "t4151", blocks=["t4151"], event="seed")
    P.routine("jira", "Keep tickets updated: blockers and time", "office", days=EVERY_DAY, win_end=1110)

    with t.step("1 the vent", "2026-11-30 13:55"):
        P.event("said", "I woke up around 10:30, washed my face, brushed, and didn't have breakfast. It's two already and I haven't "
                "started work. Office stuff is what's really stopping me.", id="e1")
        for slot, value in [("location", "home"), ("day_mode", "wfh_day"), ("energy", "stressed"), ("activity", "free")]:
            P.state(slot, value)
        t.eq(len(t.q("MATCH (e:Event {type: 'observation'}) RETURN e")), 0, "nothing archived: every slot was idle")
        P.event("transition", "woke up", id="e2", value="wake", when_from=D("2026-11-30 10:30"))
        P.attempt("morning", "partial", "face and teeth, no ball, no water")
        P.attempt("breakfast", "missed")
        t.eq(R.similar("release timelines stuck tickets", labels=["Obstacle"], area="office"), [], "dedupe: no similar office obstacle")
        t.file("obstacle: no overview of release dates")
        P.obstacle("o-overview", "No overview of release dates and stuck tickets", "office", blocks=["jira"], event="e1", severity=2)
        t.file("obstacle: timesheets three weeks behind")
        P.obstacle("o-ts", "Timesheets three weeks behind", "office", blocks=["timesheet"], event="e1", severity=2)
        t.file("obstacle: local setup not run")
        P.obstacle("o-setup-stale", "Local setup not run for a month", "office", event="e1", severity=1)
        t.file("task: backfill timesheets")
        P.task("backfill", "Backfill timesheets 13-27 Nov", "office", event="e1", criticality=2,
               due_at=D("2026-12-04 18:00"), due_kind="soft")
        P.link("backfill", "RESOLVES", "o-ts")
        s = R.slipping()["essentials"]
        t.has(s, ["Drink 2 L of water", "Morning routine (partly done)"], "slipping essentials: water, and the partly done morning", "G2")
        t.lacks(s, ["Breakfast"], "a recorded miss is not 'slipping'")
        t.has(titles(R.missed(), "t"), ["Breakfast"], "what did I miss lists a recorded miss", "G3")
        t.eq(R.opens("breakfast"), D("2026-11-30 11:30"), "breakfast opens 60 min after the real wake time, not the report time", "G1")
        work = titles(R.office_work(["office", "work"]))
        t.has(work, ["PROJ-4151 Python 3.14 upgrade", "PROJ-4102 JSON log format check", "Backfill timesheets 13-27 Nov"], "office work")

    with t.step("2 the release rhythm", "14:20"):
        P.event("said", "I asked my colleague Kabir. Releases happen every Monday, UAT Thu-Fri before. Next release is 7 December.", id="e3")
        t.eq(R.person("Kabir"), {}, "Kabir is new")
        P.person("kabir", "Kabir", relation="colleague")
        P.link("e3", "ABOUT", "kabir")
        t.file("world rule: a release every Monday")
        P.dynamic("d-release", "A release is planned for a Monday; UAT runs Thu and Fri before; stories dev-done and tested by Wednesday",
                  "office", event="e3", scope="world", status="active", rrule="FREQ=WEEKLY;BYDAY=MO")
        t.file("appointment: UAT 3-4 Dec")  # a fixed block kb attends: the test makes it an Appointment, never a Project
        P.appointment("uat", "UAT for 7 Dec release", "office", event="e3", starts_at=D("2026-12-03 10:00"), ends_at=D("2026-12-04 18:00"))
        t.file("appointment: Release 7 Dec")
        P.appointment("rel7", "Release 7 Dec", "office", event="e3", starts_at=D("2026-12-07 10:00"))
        P.set("t4151", due_at=D("2026-12-02 18:00"), due_kind="hard", lead_days=2)
        P.link("uat", "DEPENDS_ON", "t4151")
        P.link("rel7", "DEPENDS_ON", "t4151")
        P.step("t4151", "Pair with the dependency owner on the Pydantic pin", D("2026-12-01 11:00"))
        breaks = titles(t.q("MATCH (d:Want)-[:DEPENDS_ON]->(:Project {id: 't4151'}) RETURN d.title AS t"), "t")
        t.has(breaks, ["UAT for 7 Dec release", "Release 7 Dec"], "if 4151 slips, UAT and the release break")
        t.eq(R.needs_a_step(), [], "4151 has a planned step")

    with t.step("3 'I always forget my tickets'", "14:40"):
        P.event("said", "I want to add an intention: always keep my tickets up to date with blockers and time spent.", id="e4")
        hit = R.similar("tickets up to date blockers time", labels=["Routine"], area="office")
        t.eq(hit[:1], ["Keep tickets updated: blockers and time"], "dedupe finds the existing routine")
        P.set("jira", body="Also keep a list of my ticket numbers handy", event="e4")
        t.eq(t.q("MATCH (r:Routine) WHERE r.title CONTAINS 'tickets' RETURN count(r) AS c").first("c"), 1, "no second routine was created")
        t.has(R.area_items("office"), ["Keep tickets updated: blockers and time", "PROJ-4151 Python 3.14 upgrade"][:1], "CQ10: standing things in an area")

    with t.step("4 the scrolling urge", "15:30"):
        P.event("said", "I'm working, and suddenly I want to scroll reels. The goal isn't to be productive, it's to skip this urge.", id="e5")
        P.state("activity", "working")
        old = t.q("MATCH (e:Event {type: 'observation', slot: 'activity', value: 'free'}) RETURN e.ended_at AS x").first("x")
        t.eq(old, D("2026-11-30 14:55"), "the old moment ended when it expired (60 min), not when it was overwritten")
        t.file("the reels urge, the goal 'skip it'", [])  # a pattern about kb himself: Obstacle + Principle in Area self, no Project
        P.obstacle("o-scroll", "Urge to scroll reels mid-work", "self", blocks=["t4151"], event="e5", severity=2)
        P.principle("pr-urge", "The goal is skipping the urge, not being productive", "self", event="e5", kind="preference")
        P.dynamic("d-scroll", "kb has been working a while and an urge to scroll reels appears", "self", event="e5",
                  scope="self", status="hypothesis", when_slots=["activity=working"], confidence=0.3, confirmed=False)

    with t.step("5 brief", "18:10"):
        t.eq(P.lapse_sweep(), [], "nothing past due")
        t.eq(R.needs_a_step(), [], "every hard item has a planned step")
        tiers = R.today()
        t.has(tiers[1], ["Drink 2 L of water", "Khichdi dinner", "Morning routine (partly done)"], "tier 1: essentials not finished")
        t.eq(tiers[2], ["PROJ-4151 Python 3.14 upgrade"], "tier 2: the hard ticket inside its lead time")
        t.has(tiers[4], ["Wash dishes nightly", "Keep tickets updated: blockers and time"], "tier 4: the other routines")
        t.has(tiers[5], ["PROJ-4102 JSON log format check", "Backfill timesheets 13-27 Nov"], "tier 5: soft work")
        flat = [x for v in tiers.values() for x in v]
        t.lacks(flat, ["Breakfast", "Go to office", "Submit weekly timesheet"], "recorded misses and not-due-today stay off the list")

    with t.step("6 check in", "19:30"):
        P.event("said", "check in. I've had two glasses of water. 4151 code is done, PR raised; UAT next.", id="e6")
        P.attempt("water", "partial", "2 glasses")
        P.attempt("jira", "done")
        t.eq(titles(R.checkin(8)),
             ["PROJ-4151 Python 3.14 upgrade", "Backfill timesheets 13-27 Nov", "Khichdi dinner", "Drink 2 L of water", "Morning routine",
              "PROJ-4102 JSON log format check", "Wash dishes nightly"],
             "ranked by score; ties broken by due date, essential, then title", "G4")
        three = R.checkin(3)
        for r in three:  # G5: every item Jarvis chooses to raise leaves a Move, which starts the cooldown
            P.move(r["id"], "check-in", "prompted", "raised in the 19:30 check-in")
        t.lacks(titles(R.checkin(3)), titles(three), "the same three are not asked again", "G5")


# ============================================================================ 02 from the bed trap to a clean kitchen
def _steps_dish(fourth="soak sticky pots in the left sink"):
    return ["clear the slab and make a landing area", "empty the right sink into the left", "scrape food from everything into the bin",
            fourth, "wash glass first, then steel, then pots", "rinse and rack"]


@scenario("From the bed trap to a clean kitchen", "2026-12-01 18:50")
def s02(t: Run, P: Para, R: Reads):
    P.thing("th-kitchen", "Kitchen", "place")
    for id, title, kind in [("sink-l", "Left sink", "place"), ("sink-r", "Right sink", "place"), ("rack", "Black drying rack", "tool")]:
        P.thing(id, title, kind)
        P.link(id, "PART_OF", "th-kitchen")
    P.thing("scrub", "Scrub sponge", "tool", spec_sides="soft, green abrasive")
    P.thing("drona", "Drona box", "tool")
    P.thing("basket", "Laundry basket", "tool")
    P.routine("reset", "Return-home reset", "clothes", anchor="return_home", offset_min=0, win_end=1260, days=EVERY_DAY)
    P.protocol("pr-reset", "Return-home reset", ["bag on hook", "shoes on rack", "outerwear: repeat-wear chair or laundry basket", "socks to basket"],
               "clothes", event="seed", status="working")
    P.link("pr-reset", "GUIDES", "reset")
    P.link("pr-reset", "USES", "drona", role="tool")
    P.link("pr-reset", "USES", "basket", role="tool")
    P.obstacle("o-sequence", "No sequence for dishwashing; it takes too long", "kitchen", blocks=["dishes"], event="seed")
    P.protocol("pr-dish", "Dishwashing", _steps_dish(), "kitchen", event="seed", status="trying")
    P.link("pr-dish", "GUIDES", "dishes")
    P.link("pr-dish", "RESOLVES", "o-sequence")
    for th in ["sink-l", "sink-r", "rack", "scrub"]:
        P.link("pr-dish", "USES", th, role="tool")
    P.move("dishes", "rescue", "prompted", "Feet on the floor first, then one glass of water", outcome="acted",
           snapshot=["activity=in_bed"], id="m-old")
    P.w("MATCH (m:Move {id: 'm-old'}) SET m.at = $at", at=D("2026-11-22 22:00"))

    with t.step("1 home", "2026-12-01 18:50"):
        P.event("said", "Just got back from the office. Bag, shoes, hoodie, jeans still on. What repeats, what goes to laundry?", id="e1")
        P.event("transition", "got home", id="e2", value="return_home", when_from=t.now)
        P.state("location", "home")
        P.state("activity", "free")
        t.has(R.today()[4], ["Return-home reset"], "the reset is on today's list")
        t.eq(R.opens("reset"), D("2026-12-01 18:50"), "its window opens when kb got home")
        p = R.protocol_for("reset")
        t.eq(len(p["steps"]), 4, "the reset protocol has 4 steps")
        t.has(p["setup"], ["Drona box", "Laundry basket"], "setup lists the real things")
        P.state("focus", "Return-home reset", protocol_id="pr-reset", routine_id="reset", step=1)
        t.at("18:56")
        P.attempt("reset", "done")
        P.state("focus", None)
        t.eq(t.q("MATCH (e:Event {type: 'observation', slot: 'focus', routine_id: 'reset'}) RETURN e.ended_at AS x").first("x"),
             D("2026-12-01 18:56"), "the focus step ended when kb said done")

    with t.step("2 the bed trap", "21:40"):
        P.event("said", "I'm lying in bed on a call with a friend, neck on the headboard. I know I'll lie here till 2 or 3 and skip dinner.", id="e3")
        P.link("e3", "ABOUT", "bed-trap")
        P.state("activity", "in_bed")
        P.state("company", "on_call", note="with a friend")
        P.state("energy", "tired")
        why = R.speak_or_hold("dishes")
        t.expect(any(w.startswith("dynamic:") for w in why), "the bed-trap Dynamic matches (its window crosses midnight)", "G6")
        t.expect("on a call" in why, "the call is a second reason to hold", "G6")
        P.move("dishes", "hold", "noticed", "bed trap active; on a call", snapshot=["activity=in_bed", "company=on_call"])
        t.eq(titles(R.helped_before(), "reason")[:1], ["Feet on the floor first, then one glass of water"], "what helped in a similar moment (J4)")
        P.move("bed-trap", "rescue", "prompted", "last time feet-first worked", id="m2",
               snapshot=["activity=in_bed", "company=on_call", "energy=tired"])
        t.has(titles(R.checkin(12)), ["Wash dishes nightly"], "a hold does not start the cooldown")

    with t.step("3 up", "22:15"):
        P.event("said", "Call's over, I got up. No clean utensils left, I have to wash. What now?", id="e4")
        P.move_outcome("m2", "acted")
        P.state("activity", "chores")
        P.state("company", "alone")
        P.state("energy", "stressed")
        t.eq(t.q("MATCH (e:Event {type: 'observation', slot: 'company', value: 'on_call'}) RETURN e.ended_at AS x").first("x"),
             D("2026-12-01 22:15"), "the call is archived with the time it really ran")
        p = R.protocol_for("dishes")
        t.eq((p["title"], p["version"], len(p["steps"])), ("Dishwashing", 1, 6), "the dishwashing protocol")
        t.has(p["setup"], ["Left sink", "Right sink", "Black drying rack", "Scrub sponge"], "setup lists the sinks, rack and scrub")
        t.has(p["hurdles"], ["No sequence for dishwashing; it takes too long", "Lying in bed delays everything"], "hurdles in the way")
        t.eq((p["rules"], p["lessons"]), ([], []), "no rules or lessons yet")
        P.state("focus", "Dishwashing", protocol_id="pr-dish", routine_id="dishes", step=1)

    with t.step("4 fixing the setup first", "22:20"):
        P.event("said", "Before we start, should I change anything? Also, do I trap water in a sink? The left one doesn't hold water; the plug is broken.", id="e5")
        P.set("sink-l", spec_holds_water=False)
        t.eq(R.similar("left sink plug water", labels=["Obstacle"], area="kitchen"), [], "dedupe: no similar kitchen obstacle")
        t.file("obstacle: left sink can't hold water")
        P.obstacle("o-plug", "Left sink can't hold water (broken plug)", "kitchen", blocks=["dishes"], event="e5", severity=1)
        P.thing("stopper", "Sink stopper (universal, 8 cm drain)", "item", category="home/kitchen/sink")
        t.file("task: buy a stopper")
        P.task("buy-stopper", "Buy a sink stopper", "supplies", event="e5", qty="1")
        P.link("buy-stopper", "USES", "stopper", role="item")
        P.link("buy-stopper", "RESOLVES", "o-plug")
        P.set("pr-dish", steps=_steps_dish("soak sticky pots in a bowl of hot soapy water on the left side"))
        t.eq(R.protocol_for("dishes")["version"], 1, "the approach did not change: refined in place, no supersede")

    with t.step("5 one step at a time", "22:30"):
        for hhmm, step in [("22:30", 2), ("22:34", 3), ("22:48", 5), ("22:52", 5)]:
            t.at(hhmm)
            P.state("focus", "Dishwashing", protocol_id="pr-dish", routine_id="dishes", step=step)
        P.set("scrub", spec_steel_side="green abrasive")
        t.at("23:00")
        P.event("said", "Note down for Jarvis design: I have to keep exaggerating to get step-by-step answers. I'm tired of exaggerating.", id="e6")
        P.principle("pr-handbyhand", "Guide chores hand by hand: one physical move per step", "self", event="e6", kind="preference", strength=0.9)
        P.link("pr-handbyhand", "GOVERNS", "dishes")
        P.task("atomic", "Make guided steps atomic by default", "jarvis", event="e6")
        t.has(R.protocol_for("dishes")["rules"], ["Guide chores hand by hand: one physical move per step"], "the preference reaches every later guide")
        timings = {r["step"]: r["avg_s"] for r in R.step_timings("pr-dish")}
        t.eq(timings.get(1), 900.0, "step 1 took 15 minutes (22:15 to 22:30)", "G7")

    with t.step("6 measuring for a stool", "23:05"):
        P.event("said", "My reach is limited. Floor to counter is about 85 cm. Floor to my bent elbow is about 104 cm. The right sink is 38 wide, 40 deep, 24 high inside. Do I need a stool?", id="e7")
        P.set("sink-r", spec_width_cm=38, spec_depth_cm=40, spec_inner_height_cm=24, spec_drain_cm="8x8")
        P.thing("counter", "Kitchen counter", "place", spec_height_cm=85)
        P.link("counter", "PART_OF", "th-kitchen")
        P.set("me", spec_elbow_height_cm=104)
        P.obstacle("o-reach", "Reach to the back of the sink is limited", "kitchen", blocks=["dishes"], event="e7")
        P.thing("stool-a", "IKEA one-step stool", "item", category="home/furniture/stool", spec_height_cm=20)
        P.thing("stool-b", "Folding step stool, 23 cm", "item", category="home/furniture/stool", spec_height_cm=23)
        P.thing("ikea", "IKEA", "place")
        P.thing("market", "Marketplace", "place")
        P.quote("q-a", "stool-a", "ikea", price=1290)
        P.quote("q-b", "stool-b", "market", price=899)
        P.task("buy-stool", "Buy the folding step stool", "supplies", event="e7")
        P.link("buy-stool", "USES", "stool-b", role="item")
        P.link("buy-stool", "RESOLVES", "o-reach")
        t.eq([r["item"] for r in R.price_items("home/furniture/stool")], ["IKEA one-step stool", "Folding step stool, 23 cm"][::-1],
             "both stools with their cheapest quote first")
        s = R.solved_by("stool-b")
        t.eq((s["solves"], s["unblocks"]), (["Reach to the back of the sink is limited"], ["Wash dishes nightly"]),
             "buying it solves the reach hurdle and unblocks the dishes (CQ15)")

    with t.step("7 done, and what it taught", "23:25"):
        P.event("said", "All done! Once I knew the process I slowed down on purpose and the stress just went away. I want to remember this.", id="e8")
        P.attempt("dishes", "done")
        P.state("focus", None)
        P.state("activity", "free")
        P.state("energy", "ok")
        t.file("lesson: slowing down made a stressful chore calm")
        P.lesson("l-slow", "Slowing down on purpose makes a stressful chore calm", "self", event="e8", happened_at=t.now,
                 feeling="calm", context_slots=["activity=chores", "energy=stressed"])
        P.link("l-slow", "ABOUT", "dishes")
        P.dynamic("d-slow", "kb deliberately slows down during a chore and stress drops", "self", event="e8", scope="self",
                  status="hypothesis", when_slots=["activity=chores"], confidence=0.3, confirmed=False)
        P.link("d-slow", "FROM", "l-slow")
        P.set("pr-dish", status="working")
        t.eq(R.protocol_for("dishes")["version"], 1, "still version 1")
        shown = {r["id"]: r for r in R.show(["pr-dish", "l-slow"])}  # CQ24: show kb how it is stored
        t.has(shown["pr-dish"]["out"], ["GUIDES -> Wash dishes nightly", "RESOLVES -> No sequence for dishwashing; it takes too long"],
              "show: the protocol and what it is linked to")
        t.has(shown["l-slow"]["inn"], ["FROM <- kb deliberately slows down during a chore and stress drops"], "show: the lesson and what came from it")
        ev = {d["title"]: d for d in R.dynamics()}  # J6: what new belief, and is it supported
        t.eq(ev["kb deliberately slows down during a chore and stress drops"]["status"], "hypothesis", "a new pattern starts as a hypothesis")
        t.expect(ev["kb deliberately slows down during a chore and stress drops"]["evidence"] < 3, "with less than the three pieces of evidence it needs")
        t.expect(any(d["status"] == "active" and d["evidence"] >= 3 for d in ev.values()), "while the bed-trap pattern has earned 'active'")
        t.has(R.recall("slowing stressful chore"), ["Slowing down on purpose makes a stressful chore calm"], "CQ18 and CQ23: did we record it, what did I learn")

    with t.step("8 next evening", "2026-12-02 21:30"):
        P.state("activity", "chores")
        P.state("energy", "stressed")
        cur = [f"{k}={v}" for k, v in R.state_now().items()]
        got = R.lessons_for(cur)
        t.eq((got[0]["lesson"], got[0]["overlap"]), ("Slowing down on purpose makes a stressful chore calm", 2),
             "the lesson comes back by situation, not by keyword")


# ============================================================================ 03 a critical ticket
@scenario("A critical ticket, from assignment to release", "2026-12-02 11:00")
def s03(t: Run, P: Para, R: Reads):
    P.project("t4102", "PROJ-4102 JSON log format check", "Log format check done", serves="office", key="PROJ-4102")
    P.project("t4151", "PROJ-4151 Python 3.14 upgrade", "Upgrade merged and released", serves="office", key="PROJ-4151", criticality=2)
    P.appointment("rel7", "Release 7 Dec", "office", event="seed", starts_at=D("2026-12-07 10:00"))
    P.link("rel7", "DEPENDS_ON", "t4151")
    P.dynamic("d-release", "A release is planned for a Monday; UAT runs Thu and Fri before", "office", event="seed", scope="world",
              status="active", rrule="FREQ=WEEKLY;BYDAY=MO")

    with t.step("1 a new critical", "2026-12-02 11:00"):
        P.event("said", "New critical on my plate: PROJ-4410, assigned right now. Dev done by Friday 4th evening. We need a high-level plan by tomorrow. Approach with Ravi.", id="e1")
        t.eq(R.person("Ravi"), {}, "Ravi is new")
        P.person("ravi", "Ravi", relation="colleague")
        P.link("e1", "ABOUT", "ravi")
        t.eq(R.similar("PROJ-4410", labels=["Project"], area="office"), [], "dedupe: no existing 4410")
        P.project("t4410", "PROJ-4410 dev done", "Dev complete, testing included", serves="office", event="e1", key="PROJ-4410",
                  criticality=3, due_at=D("2026-12-04 18:00"), due_kind="hard", lead_days=2, done_criteria="dev complete, testing included")
        P.link("t4410", "INVOLVES", "ravi", role="with")
        t.file("task: the high-level plan")  # advances a live Project: IN the Project, no fork
        P.task("plan", "High-level plan for PROJ-4410", "t4410", event="e1", criticality=3, due_at=D("2026-12-03 18:00"),
               due_kind="hard", lead_days=1)
        P.link("plan", "INVOLVES", "ravi", role="with")
        P.step("plan", "Book 45 min with Ravi today", D("2026-12-02 15:00"))
        P.step("t4410", "Start dev right after plan sign-off", D("2026-12-03 10:00"))

    with t.step("2 release target and blocker", "11:10"):
        P.event("said", "21st December release is the target for 4410. One blocker: my local setup isn't done, and it has to be from the develop branch.", id="e2")
        P.appointment("rel21", "Release 21 Dec", "office", event="e2", starts_at=D("2026-12-21 10:00"))
        P.link("rel21", "DEPENDS_ON", "t4410")
        t.file("obstacle: local setup not done (ends with the ticket)")
        P.obstacle("o-setup", "Local setup not done (must be from develop)", "t4410", blocks=["t4410"], event="e2", severity=2)
        P.task("setup", "Set up local env from develop", "t4410", event="e2", due_at=D("2026-12-02 18:00"), due_kind="soft")
        P.link("setup", "RESOLVES", "o-setup")
        t.eq(t.q("MATCH (:Task {id: 'setup'})-[:RESOLVES]->(:Obstacle {id: 'o-setup'}) RETURN count(*) AS c").first("c"), 1,
             "an action is linked to the obstacle it clears when it is created", "G9")

    with t.step("3 my office work and any hurdles", "13:00"):
        rows = R.office_work(["office", "work"])
        t.eq(titles(rows)[:4], ["High-level plan for PROJ-4410", "PROJ-4410 dev done", "PROJ-4151 Python 3.14 upgrade", "Set up local env from develop"],
             "critical first, then by due date")
        t.eq([r for r in rows if r["title"] == "PROJ-4410 dev done"][0]["blockers"], ["Local setup not done (must be from develop)"],
             "4410 shows its blocker")
        pj = R.project("t4410")  # CQ7 and CQ8: the state of a project, and when it is done
        t.eq((pj["status"], pj["due"], pj["outcome"], pj["area"]), ("active", D("2026-12-04 18:00"), "Dev complete, testing included", ["office"]),
             "the state of a project: status, deadline, what done means, which Area it serves")
        t.eq(sorted(pj["items"]), ["Obstacle: Local setup not done (must be from develop)", "Task: High-level plan for PROJ-4410",
                                    "Task: Set up local env from develop"], "what is in the project: its tasks and its own obstacle")
        t.eq(pj["blockers"], ["Local setup not done (must be from develop)"], "and what is in its way")
        t.has(titles(rows), ["Release 7 Dec", "Release 21 Dec"], "appointments are included")
        ad = {a["title"]: a for a in R.adherence(14)}  # CQ9: routines on track (the seed has no history yet)
        t.expect(ad["Submit weekly timesheet"]["done"] == 0 and ad["Wash dishes nightly"]["expected"] >= 1, "routines on track: due days and done days per routine")

    with t.step("4 one on hold, one in UAT", "13:05"):
        P.event("said", "4102 is blocked and assigned to Neha, so it's on temporary hold. 4151 is already in UAT; sign-off is tomorrow. One review session tomorrow midday.", id="e3")
        P.person("neha", "Neha", relation="colleague")
        P.wait("t4102", "Neha unblocks it", D("2026-12-05 10:00"), person="neha")
        P.wait("t4151", "UAT sign-off", D("2026-12-03 17:00"))
        P.appointment("review", "Midday review", "office", event="e3", starts_at=D("2026-12-03 13:00"), ends_at=D("2026-12-03 13:30"))

    with t.step("5 brief", "2026-12-03 09:30"):
        t.eq(P.lapse_sweep(), [], "nothing hard is past due")
        t.eq(R.needs_a_step(), ["High-level plan for PROJ-4410"], "the plan's first step passed with nothing after it (A1 guard)")
        P.step("plan", "Plan sign-off with Ravi at 12:00", D("2026-12-03 11:30"))
        m = [r for r in R.missed() if r["t"] == "Set up local env from develop"]
        t.eq((m[0]["why"], m[0]["threatens"], m[0]["breaks"]), ("overdue", ["PROJ-4410 dev done"], []), "the missed setup threatens the ticket")
        t.eq(R.slipping()["hard"], [], "both hard items have a plan or a recent move")
        t.eq(R.criticals(), ["High-level plan for PROJ-4410", "PROJ-4410 dev done"], "the criticals")
        tiers = R.today()
        t.eq(tiers[0], ["Midday review"], "tier 0: the appointment")
        t.eq(tiers[2], ["High-level plan for PROJ-4410", "PROJ-4410 dev done"], "tier 2: both inside their lead time")
        t.has(tiers[5], ["Set up local env from develop"], "tier 5: the soft setup")
        t.eq(R.probes(), [], "nothing to probe yet")

    with t.step("6 plan done; nothing on me", "12:40"):
        P.event("said", "Plan's agreed with Ravi. 4151: UAT signed off. After that nothing's on me; it stays open till the 7th release. Don't keep asking me about it. Check-ins should be a few things at a time.", id="e4")
        P.attempt("plan", "done")
        P.wait("t4151", "Release 7 Dec", D("2026-12-07 12:00"), probe_every_days=3)
        P.principle("pr-checkin", "Check-ins: a few items at a time; waiting items only occasionally", "jarvis", event="e4", kind="preference")
        P.attempt("setup", "done")
        t.has(titles(R.blockers("t4410"), "obstacle"), ["Local setup not done (must be from develop)"], "before Jarvis asks: the blocker still shows")
        P.obstacle_status("o-setup", "resolved")  # Jarvis asked "is the blocker gone?"; kb said yes
        t.eq(R.blockers("t4410"), [], "a resolved obstacle no longer blocks", "G10")

    with t.step("7 the deadline passes", "2026-12-04 19:00"):
        t.eq(P.lapse_sweep(), ["t4410"], "4410 lapses: hard, past due, not done")
        late = [r for r in R.missed() if r["t"] == "PROJ-4410 dev done"][0]
        t.eq((late["why"], late["breaks"]), ("lapsed", ["Release 21 Dec"]), "the lapse shows what it breaks")
        t.has(R.criticals(), ["PROJ-4410 dev done"], "a lapsed critical stays in the criticals", "G11")
        P.event("said", "90% there. I'll finish Monday morning; Ravi knows.", id="e5")
        P.reopen("t4410")
        P.set("t4410", due_at=D("2026-12-07 13:00"), progress=90, progress_target=100, progress_unit="percent")
        P.step("t4410", "Finish 4410 first thing Monday", D("2026-12-07 09:30"))
        t.eq(t.q("MATCH (e:Event {type: 'missed'})-[:ABOUT]->(:Project {id: 't4410'}) RETURN count(e) AS c").first("c"), 1,
             "the lapse stays on record")

    with t.step("8 check in on release day", "2026-12-07 09:30"):
        t.eq(titles(R.checkin(1)), ["PROJ-4410 dev done"], "4410 is the top check-in item")
        t.eq(R.probes(), ["PROJ-4102 JSON log format check", "PROJ-4151 Python 3.14 upgrade"], "4151 is due a probe, 4102 woke up")
        P.wait("t4151", "Release 7 Dec", D("2026-12-07 12:00"))
        t.eq(t.q("MATCH (p:Project {id: 't4151'}) RETURN p.probe_every_days AS d").first("d"), 3,
             "re-waiting keeps the probe interval", "G12")
        for w in ["t4151", "t4102"]:
            mv = P.move(w, "check-in", "prompted", "waiting-item probe")
            P.move_outcome(mv, "acted")
        P.attempt("t4410", "done")
        P.attempt("t4151", "done")
        P.wait("t4102", "Neha unblocks it", D("2026-12-10 10:00"), person="neha")
        t.eq(R.probes(), [], "everything is quiet again")


# ============================================================================ 04 prices, a cafeteria lunch and the electricity bill
@scenario("Prices, a cafeteria lunch and the electricity bill", "2026-11-17 12:00")
def s04(t: Run, P: Para, R: Reads):
    P.thing("cafe", "Office cafeteria", "place")
    for i in (1, 2, 3):
        P.thing(f"ctr{i}", f"Counter {i}", "place")
        P.link(f"ctr{i}", "PART_OF", "cafe")
    menu = [("eggs", "Boiled eggs x2", 30, "ctr1", ["protein", "light"]), ("bhurji", "Egg bhurji + 2 roti", 70, "ctr1", ["protein", "light"]),
            ("paneer", "Paneer roll", 90, "ctr2", ["protein", "heavy"]), ("chole", "Chole bhature", 110, "ctr2", ["heavy"]),
            ("curd", "Curd rice", 50, "ctr3", ["light"])]
    for id, title, price, ctr, tags in menu:  # quotes of 17 Nov
        P.thing(id, title, "item", category="food/meal", tags=tags)
        P.quote(f"q-{id}", id, ctr, price=price)
    P.principle("pr-lunch", "At lunch, prefer light, easy-to-digest food", "food", event="seed", kind="preference", scope_category="food/meal")
    P.thing("blend", "Brand K five-spice blend", "item", category="food/spice/blend", owned=True)
    P.principle("pr-taste", "Spices with a regional home-style taste; Brand K's blend beat the big brands", "food", event="seed",
                kind="preference", scope_category="food/spice", strength=0.9)
    P.project("grocery", "Next grocery order", "Groceries ordered", serves="supplies")
    P.routine("garbage", "Take the garbage out", "home", days=EVERY_DAY, target_per_period="4/week")
    P.task("elec", "Pay electricity bill", "cards", due_at=D("2026-11-25 20:00"), due_kind="hard")

    with t.step("1 late lunch", "2026-11-24 14:30"):
        P.event("said", "I'm in the cafeteria and I'm late. What should I buy right now? Under 100, digestion-friendly, as much protein as possible.", id="e1")
        P.state("location", "office")
        P.state("activity", "eating")
        t.eq([r["item"] for r in R.menu("cafe", 100, ["protein", "light"])],
             ["Boiled eggs x2", "Egg bhurji + 2 roti", "Curd rice", "Paneer roll"], "ranked by fit, then price; over budget is out")
        t.eq(titles(R.rules_for_category("food/meal"), "title"), ["At lunch, prefer light, easy-to-digest food"], "the lunch preference applies by category", "G13")

    with t.step("2 sold out, and a price change", "14:34"):
        P.event("said", "No boiled eggs today. And egg bhurji is 75 now.", id="e2")
        P.quote("q-out", "eggs", "ctr1", available=False)
        P.quote("q-bhurji2", "bhurji", "ctr1", price=75, unit="plate")
        got = [(r["item"], r["price"]) for r in R.menu("cafe", 100, ["protein", "light"])]
        t.eq(got[0], ("Egg bhurji + 2 roti", 75), "the latest priced quote wins")
        t.lacks([g[0] for g in got], ["Boiled eggs x2"], "today's outage hides the eggs")
        t.at("2026-11-25 14:30")
        t.has([r["item"] for r in R.menu("cafe", 100, ["protein", "light"])], ["Boiled eggs x2"], "the eggs are back tomorrow, at their last price")
        t.at("2026-11-24 14:34")

    with t.step("3 does the brand matter?", "20:30"):
        P.event("said", "For the five-spice blend the brand mattered a lot. Now I need Kashmiri red chilli. Does the brand matter here too?", id="e3")
        t.eq(titles(R.rules_for_category("food/spice/chilli"), "title"), ["Spices with a regional home-style taste; Brand K's blend beat the big brands"],
             "the spice preference applies through its parent path")
        t.eq(R.rules_for_category("food/spiceland"), [], "the slash guard: 'spice' never matches 'spiceland'")
        P.thing("chA", "Brand A Kashmiri chilli powder", "item", category="food/spice/chilli")
        P.thing("chB", "Brand B Kashmiri chilli powder", "item", category="food/spice/chilli")
        P.thing("quick", "QuickApp", "place")
        P.thing("big", "BigApp", "place")
        P.quote("q-chA", "chA", "quick", price=120, qty=200, unit="g", base_unit="100g", qty_in_base=2)
        P.quote("q-chB", "chB", "big", price=95, qty=100, unit="g", base_unit="100g", qty_in_base=1)
        t.eq([(r["item"], r["unit_price"]) for r in R.price_items("food/spice/chilli")],
             [("Brand A Kashmiri chilli powder", 60.0), ("Brand B Kashmiri chilli powder", 95.0)], "compared by price per 100 g")

    with t.step("4 onto the list, with the reason", "20:40"):
        P.event("said", "Add chilli A to the next grocery order, one pack. And rubber bands for the garbage bags; they spill otherwise. Not a note, the next grocery order.", id="e4")
        t.eq(R.similar("next grocery order", labels=["Project"]), ["Next grocery order"], "the open order is found, not duplicated")
        t.file("task: buy chilli A (the next grocery order)")  # advances a live Project: IN the Project
        P.task("buy-chA", "Buy Brand A Kashmiri chilli powder", "grocery", event="e4", qty="1 pack")
        P.link("buy-chA", "USES", "chA", role="item")
        t.file("obstacle: garbage bags spill")
        P.obstacle("o-spill", "Garbage bags spill without a band", "home", blocks=["garbage"], event="e4")
        P.thing("bands", "Rubber bands (for bin bags)", "item", category="home/cleaning")
        P.task("buy-bands", "Buy rubber bands", "grocery", event="e4")
        P.link("buy-bands", "USES", "bands", role="item")
        P.link("buy-bands", "RESOLVES", "o-spill")
        lst = R.shopping_list("grocery")
        t.eq([(r["title"], r["qty"], r["best_unit_price"], r["place"], r["solves"]) for r in lst],
             [("Buy Brand A Kashmiri chilli powder", "1 pack", 60.0, "QuickApp", []),
              ("Buy rubber bands", None, None, None, ["Garbage bags spill without a band"])],
             "the shopping list is the open Project: each buy with its best price and the hurdle it solves")

    with t.step("5 the bill isn't really due; which card?", "2026-11-26 10:00"):
        P.event("said", "check in. Electricity bill isn't exactly due; that's just the date I usually pay it, around the 27th every month. I want maximum benefit. Which card gives the most?", id="e5")
        t.file("the bill changes shape: a monthly routine, superseding the one-off task")
        P.routine("elec-m", "Pay electricity bill", "cards", rrule="FREQ=MONTHLY;BYMONTHDAY=27", next_due_at=D("2026-11-27 10:00"), due_kind="soft")
        P.supersede("elec-m", "elec")
        t.eq(t.q("MATCH (:Routine {id: 'elec-m'})-[:SUPERSEDES]->(:Task {id: 'elec'}) RETURN count(*) AS c").first("c"), 1,
             "a changed shape is a new node that supersedes the old one, never an in-place scale change", "G14")
        t.eq(t.q("MATCH (:Task {id: 'elec'})-[r:IN]->(:Archive) RETURN r.from AS f").first("f"), "cards", "the old task moved to the Archive, remembering where it lived")
        cards = ["bob", "hdfc", "coral", "axis", "yes", "idfc", "indus"]
        for c in cards:
            P.thing(f"card-{c}", f"{c.upper()} card", "card", owned=True)
            t.file(f"note: {c} card's benefit on bills")  # supports a responsibility (paying bills well): Area cards, not a Resource
            P.note(f"f-{c}", f"{c.upper()} card: benefit on utility bills (unconfirmed)", "cards", event="e5", source="jarvis", confidence=0.6)
            P.link(f"f-{c}", "ABOUT", f"card-{c}")
        P.obstacle("o-card", "Unsure which card maximises value on bills", "cards", blocks=["elec-m"], event="e5")
        P.protocol("pr-bills", "Pay utilities", ["use the best card via its app", "check the monthly cap first", "fall back to the second card"],
                   "cards", event="e5")
        P.link("pr-bills", "GUIDES", "elec-m")
        P.link("pr-bills", "RESOLVES", "o-card")
        P.move("elec-m", "seek-context", "noticed", "confirm card rules before the 27th", due_at=D("2026-11-27 09:00"))
        q = t.q("MATCH (m:Move {action: 'seek-context', outcome: 'pending'}) RETURN m.due_at AS d").first("d")
        t.eq(q, D("2026-11-27 09:00"), "the open question is in the queue with its time")
        t.eq(R.protocol_for("elec-m")["title"], "Pay utilities", "the bill has a how-to")

    with t.step("6 a minimum-spend condition", "10:20"):
        P.event("said", "Some cards need a minimum spend a year or they get cancelled. ICICI Coral needs 1.5 lakh by its renewal in March.", id="e6")
        t.file("project: spend 1.5 lakh before renewal")  # a goal with an end: a Project (not a routine)
        P.project("coral-min", "Spend 1.5 L on ICICI Coral before renewal", "1.5 L spent before renewal", serves="cards", event="e6",
                  due_at=D("2027-03-15 00:00"), due_kind="hard", lead_days=30, progress_unit="INR", progress_target=150000, progress=0)
        P.link("coral-min", "USES", "card-coral", role="tool")
        t.eq(titles(t.q("MATCH (p:Project)-[:USES]->(:Thing {id: 'card-coral'}) RETURN p.title AS title")), ["Spend 1.5 L on ICICI Coral before renewal"],
             "the card shows its obligation")

    with t.step("7 a friend's EMI (phase 2)", "21:00"):
        P.event("said", "Dev bought a phone on my card: 24,000 on a 6-month EMI. He pays me 4,000 a month; got the first one today. What's pending, and who owes me?", id="e7")
        t.eq(R.person("Dev"), {}, "Dev is new")
        P.person("dev", "Dev", relation="friend")
        P.make("Transaction", "x-charge", "Phone on my card for Dev", "cards", "e7", direction="charge", amount=24000, at=t.now, settled=True)
        P.link("x-charge", "INVOLVES", "dev", role="counterparty")
        for i, due in enumerate(["2026-11-26", "2026-12-26", "2027-01-26", "2027-02-26", "2027-03-26", "2027-04-26"]):
            P.make("Transaction", f"x-emi{i + 1}", f"EMI share {i + 1}/6 from Dev", "cards", "e7", direction="owed_to_me", amount=4000,
                   due_at=D(f"{due} 00:00"), settled=(i == 0))
            P.link(f"x-emi{i + 1}", "INVOLVES", "dev", role="counterparty")
        o = R.owed("dev", D("2026-11-01 00:00"), D("2026-12-01 00:00"))
        t.eq((o["owed_total"], o["pending_in_period"], o["next_due"]), (20000, 0, D("2026-12-26 00:00")),
             "Dev owes 20,000; nothing is pending this month; the next 4,000 is due on 26 Dec", "G15")


# ============================================================================ 05 a friend's dilemma and a senior's advice
@scenario("A friend's dilemma and a senior's advice", "2026-11-23 21:00")
def s05(t: Run, P: Para, R: Reads):
    P.principle("pr-gut", "Trust the gut first, then check it against facts", "self", event="seed", strength=0.7)
    P.principle("pr-commit", "A real commitment beats keeping every option open", "self", event="seed", strength=0.6)

    with t.step("1 who Arjun is", "2026-11-23 21:00"):
        P.event("said", "I have a friend and senior, Arjun. When I talk about him, note things in the relevant area, OK?", id="e1")
        P.person("arjun", "Arjun", relation="friend; senior at work")
        P.link("e1", "ABOUT", "arjun")

    with t.step("2 his dilemma, his method", "21:05"):
        P.event("said", "This is what Arjun said: in real life he can't get to a result. He also proposed an algorithm for big decisions: 1) get calm, 2) ask your subconscious, 3) think logically, 4) check against reality, 5) commit, 6) stick to it no matter what.", id="e2")
        t.file("note: Arjun struggles to commit")  # the Area whose charter fits (friends and seniors, their advice): no fork
        P.note("n-stuck", "Arjun struggles to commit on big decisions: choosing one option feels like losing the rest", "friends", event="e2")
        P.link("n-stuck", "INVOLVES", "arjun", role="about")
        t.file("protocol: Arjun's 6-step method (held by him)")
        P.protocol("pr-arjun", "Arjun's 6-step method for big decisions", ["get calm", "ask your subconscious", "think logically",
                   "check against reality", "commit", "stick to it no matter what"], "friends", event="e2")
        P.link("pr-arjun", "INVOLVES", "arjun", role="holder")
        t.eq(t.q("MATCH (:Protocol {id: 'pr-arjun'})-[r:INVOLVES]->(:Person {id: 'arjun'}) RETURN r.role AS r").first("r"), "holder",
             "a method held by someone carries that link from the start", "G16")

    with t.step("3 the brain filter", "21:15"):
        v = R.views("arjun")
        t.eq(v["theirs"], ["Arjun's 6-step method for big decisions"], "his method shows under his views", "G17")
        t.eq(v["about"], ["Arjun struggles to commit on big decisions: choosing one option feels like losing the rest"], "and what is known about him", "G17")
        t.eq(sorted(v["mine"]), sorted(["Trust the gut first, then check it against facts", "A real commitment beats keeping every option open"]),
             "kb's own views are separate")

    with t.step("4 what kb wants to tell him", "21:30"):
        P.event("said", "Here's what I want to tell Arjun: make real commitments and push through. Two kinds of doubt. Should I tell him?", id="e4")
        P.principle("pr-doubts", "Two kinds of doubt: push through normal ones; re-evaluate only on big, real ones", "self", event="e4", strength=0.8)
        P.task("tell-arjun", "Tell Arjun about the two kinds of doubt", "friends", event="e4")
        P.link("tell-arjun", "INVOLVES", "arjun", role="with")

    with t.step("5 one real is better than five imaginary", "21:50"):
        P.event("said", "Arjun loved this line: one real is better than five imaginary. His closing statement: reality's hard constraints pick the one real outcome. I really agree. Save it as my way of thinking.", id="e5")
        P.attempt("tell-arjun", "done")
        P.principle("pr-arjun-real", "Reality's constraints pick the one real outcome; accept it, reflect later", "friends", event="e5")
        P.link("pr-arjun-real", "INVOLVES", "arjun", role="holder")
        P.principle("pr-one-real", "One real is better than five imaginary", "self", event="e5", strength=0.85)
        P.link("pr-one-real", "ABOUT", "pr-arjun-real", stance="agree")
        v = R.views("arjun")
        t.has(v["theirs"], ["Reality's constraints pick the one real outcome; accept it, reflect later"], "his closing statement is his")
        t.has([m["t"] for m in v["mine_full"] if m["stances"]], ["One real is better than five imaginary"], "kb's agreement carries a stance")
        b = R.beliefs()
        t.has(b, ["One real is better than five imaginary"], "kb's own belief is listed")
        t.lacks(b, ["Reality's constraints pick the one real outcome; accept it, reflect later"], "Arjun's view is never listed as kb's")

    with t.step("6 a senior's advice, and a favour", "2026-11-24 19:00"):
        t.eq(R.person("Meera"), {}, "Meera is new")
        P.person("meera", "Meera", relation="senior at work")
        # G18: the capture splits by visibility, one Event each, so the normal part stays findable
        P.event("said", "I have a task for Meera: check whether a job at my company's other office fits her resume, and refer her.", id="e6a")
        P.event("said", "Meera's marriage advice: whoever you marry shouldn't become another problem to solve. Remember that for evaluation.", id="e6b")
        P.link("e6a", "ABOUT", "meera")
        P.link("e6b", "ABOUT", "meera")
        P.task("refer", "Check the open role against Meera's resume and refer her", "friends", event="e6a")
        P.link("refer", "INVOLVES", "meera", role="about")
        t.file("Meera's advice: a Principle she holds, in a private area")  # charter: marriage and partner questions
        P.principle("pr-meera", "A partner shouldn't be another problem to solve", "marriage", event="e6b")
        P.link("pr-meera", "INVOLVES", "meera", role="holder")
        P.principle("pr-partner", "Look for a partner who takes some problems off my plate", "marriage", event="e6b")
        P.link("pr-partner", "ABOUT", "pr-meera", stance="agree")
        vis = {r["id"]: r["v"] for r in t.q("MATCH (n) WHERE n.id IN ['e6a','e6b','refer','pr-meera','pr-partner'] RETURN n.id AS id, n.visibility AS v")}
        t.eq((vis["e6a"], vis["refer"]), ("normal", "normal"), "the favour stays normal, and so does its Event", "G18")
        t.eq((vis["e6b"], vis["pr-meera"], vis["pr-partner"]), ("private", "private", "private"),
             "the advice is private (the area's default) and tightens its own Event")
        day = R.on_date(dt.date(2026, 11, 24))
        t.expect(any("job at my company" in x for x in day) and not any("marriage advice" in x for x in day),
                 "date recall shows the favour but not the private advice", "G18")

    with t.step("7 recall, normal and explicit", "2026-11-25 10:00"):
        got = R.person("Meera")
        t.eq(got["linked"], ["Task: Check the open role against Meera's resume and refer her"], "what do I know about Meera: only normal items")
        t.eq(R.views("meera")["theirs"], [], "the brain filter does not surface private views in a normal turn", "G19")
        t.eq(R.views("meera", explicit_private=True)["theirs"], ["A partner shouldn't be another problem to solve"],
             "but does when kb asks about it")
        t.lacks(R.recall("Meera partner marriage"), ["A partner shouldn't be another problem to solve", "Look for a partner who takes some problems off my plate"], "normal recall hides the private advice")
        t.has(R.recall("Meera partner marriage", explicit_private=True), ["A partner shouldn't be another problem to solve"], "an explicit ask finds it")


# ============================================================================ 06 no, not like that
@scenario("No, not like that", "2026-11-22 17:00")
def s06(t: Run, P: Para, R: Reads):
    P.person("rohan", "Rohan", relation="cousin", aliases=[])
    P.person("a", "A")
    P.task("a-net", "Make sure A's phone has internet", "family", event="seed")
    P.link("a-net", "INVOLVES", "a", role="about")

    with t.step("1 a reminder", "2026-11-22 17:00"):
        P.event("said", "Remind me to go to the gym tomorrow at 6 PM.", id="e1")
        t.eq(R.similar("gym", labels=["Task"]), [], "dedupe: nothing about the gym yet")
        P.task("gym", "Go to the gym", "body", event="e1", category="health/exercise/gym", due_at=D("2026-11-23 18:00"), due_kind="soft")
        P.step("gym", "Leave for the gym", D("2026-11-23 17:30"))

    with t.step("2 stop coaching me about the gym", "17:10"):
        P.event("said", "Actually, stop coaching me about the gym; I'll handle it myself. Separately, I want to be healthier in general.", id="e2")
        P.decline("gym", "I'll handle the gym myself", event="e2")
        t.eq(t.q("MATCH (m:Move {outcome: 'pending'})-[:ABOUT]->(:Task {id: 'gym'}) RETURN count(m) AS c").first("c"), 0, "the pending reminder is cancelled", "G20")
        t.eq(t.q("MATCH (g:Task {id: 'gym'}) RETURN g.next_nudge_at AS n").first("n"), None, "and so is its nudge time", "G20")
        t.eq(t.q("MATCH (p:Principle {kind: 'boundary'})-[:GOVERNS]->(:Task {id: 'gym'}) RETURN p.scope_category AS s").first("s"),
             "health/exercise/gym", "a boundary keeps the topic off the table")
        t.file("a want with no plan yet: be healthier in general", ["Principle", "Area standard"])  # the one real type fork
        P.routine("healthier", "Be healthier in general", "health", event="e2", status="forming", category="health")

    with t.step("3 brief; my evening is free", "19:30"):
        P.event("said", "jarvis brief. My evening is free today.", id="e3")
        P.state("window", "free", expires=D("2026-11-22 23:00"))
        t.eq(R.slack(), ["Be healthier in general"], "slack: the forming want never touched")
        t.eq(R.speak_or_hold("healthier"), [], "its category is above the boundary's: speak")
        P.task("stretch", "Posture stretch", "body", event="e3", category="health/posture")
        t.eq(R.speak_or_hold("stretch"), [], "a posture stretch is in the same area as the gym boundary but is not held", "G24")
        P.task("renew", "Renew gym membership", "body", event="e3", category="health/exercise/gym")
        t.expect(any(w.startswith("boundary:") for w in R.speak_or_hold("renew")), "an item under the boundary's topic is held", "G24")
        P.task("walk", "20-minute evening walk", "health", event="e3", category="health/exercise/walk")
        P.link("walk", "SERVES", "healthier")
        P.move("healthier", "coach-toward", "prompted", "free evening; forming want never touched")
        t.eq(R.slack(), [], "once raised, it is no longer slack")

    with t.step("4 not sure", "21:00"):
        P.event("said", "Hmm, I think I might have done that walk already. Not really sure.", id="e4")
        P.attempt("walk", "unsure")
        t.eq(t.q("MATCH (w:Task {id: 'walk'}) RETURN w.status AS s").first("s"), "active", "an unsure answer does not close the task")

    with t.step("5 beliefs, and deleting one", "21:10"):
        b = R.beliefs()
        t.has(b, ["No coaching on: Go to the gym", "Be healthier in general"], "beliefs include boundaries and the wants noted", "G21")
        t.expect(any("stays in bed" in x for x in b), "and the bed-trap pattern")
        ids = P.archive("healthier", cascade_in=False, cascade_serves=True)
        t.eq(sorted(ids), ["healthier", "walk"], "deleting the want takes what served it", "G22")
        t.lacks(R.beliefs(), ["Be healthier in general"], "it is gone from the beliefs")

    with t.step("6 pronouns", "21:20"):
        P.event("said", "Use she/her for me.", id="e6")
        P.link("e6", "ABOUT", "me")
        P.set("me", pronouns="she/her")
        t.at("21:21")
        P.event("said", "jarvis set pronouns he/him", id="e7")
        P.link("e7", "ABOUT", "me")
        P.set("me", pronouns="he/him")
        t.eq(t.q("MATCH (p:Person {id: 'me'}) RETURN p.pronouns AS p").first("p"), "he/him", "the profile holds the current value")
        t.eq(t.q("MATCH (e:Event)-[:ABOUT]->(:Person {id: 'me'}) RETURN count(e) AS c").first("c"), 2, "both changes stay as Events")

    with t.step("7 a password pattern", "2026-11-23 09:00"):
        before = t.q("MATCH (n) RETURN count(n) AS c").first("c")
        P.event("said", "[secret withheld]", id="e8")
        t.eq(t.q("MATCH (n) RETURN count(n) AS c").first("c"), before + 1, "only the withheld capture was written")

    with t.step("8 the vault", "09:20"):
        P.event("said", "Note this in Jarvis memory but keep it in the private vault.", id="e9", visibility="vault")
        P.note("f-v1", "personal vault note", "self", event="e9", visibility="vault")
        t.eq((R.recall("personal vault"), R.recall("personal vault", explicit_private=True)), ([], []), "recall hides the vault, even on an explicit private ask")
        t.eq(R.recall("personal vault", vault=True), ["personal vault note"], "only a vault ask finds it")
        t.eq(R.similar("personal vault note"), [], "dedupe never sees the vault")
        t.lacks(R.on_date(dt.date(2026, 11, 23)), ["Note this in Jarvis memory but keep it in the private vault."], "date recall skips it")

    with t.step("9 two people are one", "09:30"):
        P.event("said", "By the way, 'A' is my cousin Rohan.", id="e10")
        P.merge_person("rohan", "a")
        t.eq(t.q("MATCH (p:Person {id: 'rohan'}) RETURN p.aliases AS a").first("a"), ["A"], "Rohan keeps 'A' as an alias")
        t.eq(t.q("MATCH (:Task {id: 'a-net'})-[:INVOLVES]->(p:Person) RETURN p.title AS t").first("t"), "Rohan", "the link moved to Rohan")
        t.eq(t.q("MATCH (:Person {id: 'a'})-[:IN]->(:Archive) RETURN count(*) AS c").first("c"), 1, "the duplicate is in the Archive")

    with t.step("10 a critical family task", "09:40"):
        P.event("said", "This is critical: Rohan's phone must have internet, and find-my-device must be set up. Keep confirming until it's done.", id="e11")
        t.eq(R.similar("phone internet", area="family"), ["Make sure A's phone has internet"], "dedupe includes private items")
        P.set("a-net", title="Rohan's phone: internet + find-my-device", criticality=3, nudge_rule="FREQ=DAILY;BYHOUR=10", event="e11")
        t.eq(t.q("MATCH (e:Event {id: 'e11'}) RETURN e.visibility AS v").first("v"), "private", "editing a private node tightens this turn's capture", "G25")
        t.has(R.criticals(), ["Rohan's phone: internet + find-my-device"], "kb's own brief still sees the private critical", "G23")
        t.eq(R.recall("phone internet"), [], "while casual recall does not", "G23")


# ============================================================================ 07 PARA's own lifecycle (not a kb scenario: the invariants)
@scenario("PARA lifecycle: promote, re-home, archive, restore, inbox", "2026-12-10 10:00")
def s07(t: Run, P: Para, R: Reads):
    with t.step("1 an interest becomes a project", "2026-12-10 10:00"):
        P.resource("r-cameras", "Cameras", "photography gear")
        for i in (1, 2, 3):
            P.note(f"cam{i}", f"camera note {i}", "r-cameras", event="seed")
        every_area = [a[0] for a in __import__("seed").AREAS]
        t.expect(not any("camera note" in x for a in every_area for x in R.area_items(a)), "a Resource's notes are in no Area's view")
        P.event("said", "I've decided: buy a camera by March.", id="e1")
        P.project("p-camera", "Buy a camera by March", "A camera bought", event="e1", due_at=D("2027-03-31 00:00"), due_kind="soft")
        P.rehome("cam1", "p-camera", "now needed for the project")
        P.rehome("cam2", "p-camera", "now needed for the project")
        t.eq(t.q("MATCH (e:Event {type: 'refiled'}) RETURN count(e) AS c").first("c"), 2, "each move is an event")
        t.eq(sorted(R.project("p-camera")["items"]), ["Note: camera note 1", "Note: camera note 2"], "two notes moved in")
        t.eq(t.q("MATCH (n:Note {id: 'cam3'})-[:IN]->(r) RETURN r.id AS id").first("id"), "r-cameras", "the third stays in the Resource")
        P.task("compare", "Compare two cameras", "p-camera", event="e1")

    with t.step("2 the project ends; the useful note moves out first", "2026-12-17 10:00"):
        P.attempt("compare", "done")
        P.attempt("p-camera", "done")
        P.rehome("cam2", "r-cameras", "reference worth keeping")
        ids = P.archive("p-camera")
        t.eq(sorted(ids), ["cam1", "compare", "p-camera"], "the project takes only what is still in it")
        t.eq(t.q("MATCH (n)-[r:IN]->(:Archive) WHERE n.id IN ['cam1', 'compare', 'p-camera'] RETURN count(*) AS c").first("c"), 3, "all three are in the Archive")
        t.eq(t.q("MATCH (n:Note {id: 'cam2'})-[:IN]->(r) RETURN r.id AS id").first("id"), "r-cameras", "the kept note is still active")
        t.eq(t.q("MATCH (:Task {id: 'compare'})-[r:IN]->(:Archive) RETURN r.from AS f").first("f"), "p-camera", "it remembers where it came from")

    with t.step("3 restore", "2026-12-18 10:00"):
        for i in ("p-camera", "compare", "cam1"):
            P.restore(i)
        t.eq(t.q("MATCH (n)-[:IN]->(:Project {id: 'p-camera'}) RETURN n.id AS id ORDER BY id").col("id"), ["cam1", "compare"], "contents are back in the project")
        t.eq(t.q("MATCH (p:Project {id: 'p-camera'}) WHERE NOT (p)-[:IN]->(:Archive) RETURN count(p) AS c").first("c"), 1, "and the project is active again")

    with t.step("4 just-in-time organising: the inbox", "2026-12-19 10:00"):
        P.note("n-unsure", "maybe look at lens rental", None, event="e1")
        t.eq(R.inbox(), ["maybe look at lens rental"], "an item with no home waits in the inbox")
        P.rehome("n-unsure", "r-cameras", "sorted at the weekly review")
        t.eq(R.inbox(), [], "sorted: the inbox is empty")
        t.eq(t.q("MATCH (e:Event {type: 'refiled'})-[:ABOUT]->(:Note {id: 'n-unsure'}) RETURN e.from_id AS f").first("f"), None, "the move records that it had no home")


# ============================================================================ 08 the six messages of discussion 1: filing forks
@scenario("Discussion-1 messages: filing forks", "2026-11-26 12:00")
def s08(t: Run, P: Para, R: Reads):
    """The six messages of discussion 1, filed under the home rule. A fork is an item two careful people could file differently.
    No database writes: this counts decisions, and the reasons are on each line."""
    with t.step("the six messages", "2026-11-26 12:00"):
        t.file("bin: routine 'empty it daily'", ["Area kitchen"])  # the charters of Home and Kitchen do not settle where a bin lives
        t.file("bin: hurdle 'tying bags'"); t.file("bin: hurdle 'changing clothes to go out'")  # blocks the routine: same home as it
        t.file("stool: task 'buy a step stool'", ["Project 'Next grocery order'"])  # 'shopping list' may mean an open order
        t.file("stool: the Thing (an entity)")
        t.file("ticket 123: obstacle 'local setup not done'", ["Area office"])  # does it end with the ticket? kb's words don't say
        t.file("ticket 123: task 'set up locally'")
        t.file("ball relief: lesson in Area body", ["a Protocol as well"])  # was a how-to also given? type fork
        t.file("friend's view on committing: note held by him", ["Area self"])  # advice from a friend vs decision-making
        t.file("'I want to eat healthy'", ["Principle", "Area standard"])  # type fork: forming routine, principle or standard
        t.expect(True, "forks counted")


# ============================================================================ 09 fresh messages the docs never traced (generalisation)
@scenario("Fresh messages: does the home rule hold on things the docs never traced?", "2026-12-14 09:00")
def s09(t: Run, P: Para, R: Reads):
    with t.step("1 remind me to call Mom", "2026-12-14 09:00"):
        P.event("said", "Remind me to call Mom tomorrow at 7.", id="e1")
        P.person("mom", "Mom", relation="mother")
        t.file("task: call Mom, due tomorrow 7 PM")  # family members: Area family (charter), which is private by default
        P.task("call-mom", "Call Mom", "family", event="e1", due_at=D("2026-12-15 19:00"), due_kind="soft")
        P.link("call-mom", "INVOLVES", "mom", role="with")
        P.step("call-mom", "Call Mom", D("2026-12-15 18:55"))
        t.eq(t.q("MATCH (e:Event {id: 'e1'}) RETURN e.visibility AS v").first("v"), "private", "family is private by default: so is the message that created it")

    with t.step("2 a stable fact about a person", "09:10"):
        P.event("said", "My brother lives with me, and we share the second bedroom.", id="e2")
        P.person("brother", "Brother", relation="brother", lives_with_me=True)  # a stable detail of a person is a property, not a note
        t.eq(t.q("MATCH (n:Note) WHERE n.created_at = $now RETURN count(n) AS c", now=t.now).first("c"), 0, "no Note was written for it")

    with t.step("3 something he already has", "09:20"):
        P.event("said", "Office days are Tue to Thu.", id="e3")
        t.eq(R.similar("office days", labels=["Routine"], area="office"), ["Go to office"], "dedupe: already there, nothing to create")

    with t.step("4 an interest with no standard behind it", "09:30"):
        P.event("said", "I want to learn Rust.", id="e4")
        t.file("'I want to learn Rust': an interest, not a responsibility", ["a forming routine in Area learning"])  # would a standard slip if ignored for a month? no
        P.resource("r-rust", "Rust", "the Rust language")
        P.event("said", "Here's a good beginner tutorial for Rust.", id="e5")
        P.thing("tut", "Rust beginner tutorial", "source", canonical_url="https://example.org/rust", read_status="unread")
        P.note("n-rust1", "Beginner tutorial: ownership and borrowing first", "r-rust", event="e5")
        P.link("n-rust1", "ABOUT", "tut")
        t.eq(R.inbox(), [], "everything is homed")
        t.eq(t.q("MATCH (n:Note)-[:IN]->(:Resource {id: 'r-rust'}) RETURN count(n) AS c").first("c"), 1, "the tutorial note is in the Resource")

    with t.step("5 a fixed-time block", "09:40"):
        P.event("said", "Dentist on 18 Dec at 4pm.", id="e6")
        P.appointment("dentist", "Dentist", "health", event="e6", starts_at=D("2026-12-18 16:00"), ends_at=D("2026-12-18 17:00"))

    with t.step("6 a goal with an end and no Area", "09:50"):
        P.event("said", "Book flights for the March trip, budget 20k.", id="e7")
        t.file("project: the March trip")  # a goal with an end: a Project, and serving an Area is optional
        P.project("trip", "March trip", "Trip booked and paid", event="e7", due_at=D("2027-03-01 00:00"), due_kind="soft")
        P.task("flights", "Book flights", "trip", event="e7", budget=20000)
        t.eq(R.projects_without_area(), ["March trip"], "a Project may serve no Area: it is reported, not an error")

    with t.step("7 the list when no order is open", "10:00"):
        P.event("said", "Milk and eggs.", id="e8")
        t.eq(R.similar("next grocery order", labels=["Project"]), [], "no open grocery order")
        t.file("task: milk and eggs, no open order", ["Area supplies"])  # open a new order Project, or file in the Area?
        P.project("grocery", "Next grocery order", "Groceries ordered", serves="supplies", event="e8")
        P.task("milk", "Buy milk and eggs", "grocery", event="e8")
        t.eq(titles(R.shopping_list("grocery"), "title"), ["Buy milk and eggs"], "the list is the open Project")

    with t.step("8 a secret", "10:10"):
        before = t.q("MATCH (n) RETURN count(n) AS c").first("c")
        P.event("said", "[secret withheld]", id="e9")
        t.eq(t.q("MATCH (n) RETURN count(n) AS c").first("c"), before + 1, "only the withheld capture")

    with t.step("9 a hunch about himself", "10:20"):
        P.event("said", "I think I'm more productive in the mornings.", id="e10")
        t.file("'more productive in the mornings'", ["Principle (preference)", "Note"])  # a prediction about kb: a Dynamic, with the evidence bar
        P.dynamic("d-morning", "kb is more productive in the morning", "self", event="e10", scope="self", status="hypothesis",
                  when_slots=["activity=working"], after=360, before=720, confidence=0.3, confirmed=False)
        t.eq([d["status"] for d in R.dynamics() if d["title"] == "kb is more productive in the morning"], ["hypothesis"], "it waits for evidence")

    with t.step("10 stop", "10:30"):
        P.event("said", "Stop reminding me about the dentist.", id="e11")
        P.decline("dentist", "I'll remember the dentist myself", event="e11")
        t.eq(t.q("MATCH (a:Appointment {id: 'dentist'}) RETURN a.status AS s").first("s"), "declined", "declined, durably")
        t.expect(any(w.startswith("boundary:") or w == "declined" for w in R.speak_or_hold("dentist")), "and held")

    with t.step("11 the day it happens", "2026-12-18 09:00"):
        t.eq(R.inbox(), [], "nothing left in the inbox")


# ============================================================================ 10 what-if: if entities (Thing, Person) had a home, as strict PARA would have it
@scenario("What-if: entities with a home", "2026-11-26 12:00")
def s10(t: Run, P: Para, R: Reads):
    """Counts the forks that homing every Thing and Person would add on the entities the six scenarios create."""
    with t.step("things created in the scenarios", "2026-11-26 12:00"):
        t.file("Thing: the left and right sinks", ["Area home"])                       # kitchen vs home
        t.file("Thing: the scrub sponge", ["Area supplies"])                           # kitchen tool vs something you buy
        t.file("Thing: the sink stopper", ["Area kitchen"])                            # bought (supplies) for the kitchen
        t.file("Thing: the folding stool and the IKEA stool", ["Area kitchen", "Area home"])
        t.file("Thing: Brand A and B chilli", ["Area food"])                           # bought (supplies) to eat (food)
        t.file("Thing: rubber bands", ["Area home"])
        t.file("Thing: the QuickApp and BigApp stores", ["Area food", "Area home"])
        t.file("Thing: the office cafeteria and its counters", ["Area office"])
        t.file("Thing: the seven cards", ["Area money"])                               # cards and bills is the only fit
        t.file("Person: Arjun", ["Area self"])                                         # friend, senior, and his views feed decision-making
        t.file("Person: Meera", ["Area friends"])                                      # senior (friends) and marriage advice (marriage)
        t.file("Person: Ravi", ["Area work"])
        t.file("Person: Kabir", ["Area office"])
        t.file("Person: Rohan and the brother", ["Area relationships"])
        t.expect(True, "forks counted")
