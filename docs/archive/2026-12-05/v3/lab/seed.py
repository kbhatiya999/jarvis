"""The seed graph every scenario starts from (usecases/00-index.md), in the PARA-close schema."""
from harness import D
from model import Para

SLOTS = ["activity", "location", "energy", "day_mode", "window", "focus", "company"]

# (id, title, standard, charter, parent, default visibility)
AREAS = [
    ("work", "Work", "Work goes well", "tickets, releases, timesheets, commute, office food", None, "normal"),
    ("office", "Office", "The office runs without surprises", "office tickets, releases, timesheets", "work", "normal"),
    ("health", "Health", "Health is looked after", "eating, sleep, exercise, symptoms, hygiene", None, "normal"),
    ("food", "Food & digestion", "Meals are regular and light", "meals, digestion, food preferences", "health", "normal"),
    ("body", "Body & posture", "The body is comfortable", "posture, exercise, aches", "health", "normal"),
    ("home", "Home", "Home runs smoothly", "chores, devices, family members' setups", None, "normal"),
    ("kitchen", "Kitchen", "The kitchen is usable every night", "dishes, cooking setup, kitchen tools", "home", "normal"),
    ("supplies", "Supplies", "Nothing runs out", "shopping, restocking, what to buy", "home", "normal"),
    ("clothes", "Clothes & laundry", "Clothes are ready", "laundry, outfits, the return-home reset", "home", "normal"),
    ("relationships", "Relationships", "Relationships are cared for", "people and how kb handles them", None, "normal"),
    ("family", "Family", "Family is looked after", "family members", "relationships", "private"),
    ("friends", "Friends", "Friendships are kept up", "friends and seniors, their advice and favours", "relationships", "normal"),
    ("marriage", "Marriage", "The marriage question is thought through", "marriage and partner questions", "relationships", "private"),
    ("money", "Money", "Money is under control", "accounts, bills, ledger", None, "normal"),
    ("cards", "Cards & bills", "Bills are paid with the best card", "cards, bills, subscriptions, card rules", "money", "normal"),
    ("learning", "Learning", "Learning keeps moving", "skills kb has committed to, curiosities", None, "normal"),
    ("self", "Self", "Habits and mind work for kb", "focus, procrastination, mindset, decision-making", None, "normal"),
    ("jarvis", "Jarvis", "Jarvis keeps improving", "design notes, schema, Android client", None, "normal"),
]

EVERY_DAY = [1, 2, 3, 4, 5, 6, 7]


def base_seed(P: Para):
    P.archive_node()
    for s in SLOTS:
        P.w("CREATE (:State {id: $id, slot: $slot, created_at: $now, visibility: 'normal'})", id=f"state:{s}", slot=s)
    P.event("said", "seeded", id="seed")
    P.person("me", "kb", pronouns="he/him", timezone="Asia/Kolkata", language="en-IN, hi-IN")
    for a in AREAS:
        P.area(a[0], a[1], a[2], a[3], a[4], vis=a[5])
    routines = [
        ("morning", "Morning routine", "self", dict(essential=True, anchor="wake", offset_min=0, win_end=690, days=EVERY_DAY)),
        ("breakfast", "Breakfast", "food", dict(essential=True, anchor="wake", offset_min=60, win_end=720, days=EVERY_DAY)),
        ("water", "Drink 2 L of water", "health", dict(essential=True, win_start=540, win_end=1260, days=EVERY_DAY)),
        ("khichdi", "Khichdi dinner", "food", dict(essential=True, win_start=1200, win_end=1320, days=EVERY_DAY)),
        ("dishes", "Wash dishes nightly", "kitchen", dict(win_start=1260, win_end=1410, days=EVERY_DAY)),
        ("office-days", "Go to office", "office", dict(days=[2, 3, 4], win_start=580, win_end=630)),
        ("timesheet", "Submit weekly timesheet", "office",
         dict(rrule="FREQ=WEEKLY;BYDAY=FR", win_end=1080, next_due_at=D("2026-12-04 00:00"))),
    ]
    for id, title, home, p in routines:
        P.routine(id, title, home, **p)
    P.obstacle("bed-trap", "Lying in bed delays everything", "self", blocks=["dishes", "khichdi"], event="seed", severity=3)
    P.dynamic("d-bed-trap", "kb stays in bed until 2-3 AM and skips what's left when he lies in bed after 9 PM", "self",
              event="seed", scope="self", status="active", when_slots=["activity=in_bed"], after=1260, before=120,
              confidence=0.8, confirmed=False)
    for i in range(3):  # the evidence bar: at least 3 FROM links
        P.event("said", f"bed trap evidence {i}", id=f"bt{i}")
        P.link("d-bed-trap", "FROM", f"bt{i}")
