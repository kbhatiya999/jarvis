# /// script
# requires-python = ">=3.11"
# dependencies = ["neo4j>=5.20,<6"]
# ///
"""Does 'archived = moved to the Archive node' stay fast? Fills a disposable Neo4j with a year of use and times the core reads."""
import os
import time

from harness import Graph, Run, D
from model import Para
from reads import Reads
from seed import base_seed

g = Graph(os.environ["LAB_URI"])
g.wait()
P, R = Para(g), Reads(Para(g))
R = Reads(P)
g.wipe()
P.schema()
t = Run(g, "bench")
t.clock = D("2026-12-01 10:00")
P.run_ = t
base_seed(P)
N = int(os.environ.get("N", 30000))
print(f"filling with {N} Notes/Tasks, 60% archived, plus {N // 3} Events ...")
g.run("""UNWIND range(1, $n) AS i
         MATCH (a:Area) WITH i, collect(a) AS areas
         WITH i, areas[i % size(areas)] AS area
         CREATE (x:Note:Task:Want {id: 'bx' + i, title: 'bulk task ' + i, status: 'active', created_at: $now, visibility: 'normal',
                                    criticality: i % 4, due_at: $now + duration({days: i % 60}), due_kind: CASE WHEN i % 7 = 0 THEN 'hard' ELSE 'soft' END})
         CREATE (x)-[:IN]->(area)""", {"n": N, "now": t.now})
g.run("""MATCH (x:Task) WHERE x.id STARTS WITH 'bx' AND toInteger(substring(x.id, 2)) % 10 < 6
         MATCH (x)-[r:IN]->(c) MATCH (ar:Archive {id: 'archive'}) DELETE r CREATE (x)-[:IN {at: $now, from: c.id}]->(ar)""", {"now": t.now})
g.run("""UNWIND range(1, $n) AS i CREATE (:Event {id: 'be' + i, type: 'said', title: 'chat ' + i, at: $now - duration({days: i % 300}), visibility: 'normal'})""",
      {"n": N // 3, "now": t.now})
tot = g.run("MATCH (n) RETURN count(n) AS c", write=False)[0]["c"]
print("nodes:", tot)
for name, fn in [("today", R.today), ("checkin", lambda: R.checkin(3)), ("office_work", lambda: R.office_work(["office", "work"])),
                 ("missed", R.missed), ("inbox", R.inbox), ("beliefs", R.beliefs), ("criticals", R.criticals)]:
    fn()
    t0 = time.perf_counter()
    for _ in range(3):
        fn()
    print(f"  {name:<12} {(time.perf_counter() - t0) / 3 * 1000:7.1f} ms")

# the cost of 'archived = moved' against a stored flag, on the same data, isolated from everything else
g.run("MATCH (n:Task)-[:IN]->(:Archive) SET n.archived_at = $now", {"now": t.now})
def timed(cypher, reps=5):
    g.run(cypher, {}, write=False)
    t0 = time.perf_counter()
    for _ in range(reps):
        g.run(cypher, {}, write=False)
    return (time.perf_counter() - t0) / reps * 1000
edge = timed("MATCH (n:Task:Want) WHERE NOT (n)-[:IN]->(:Archive) AND n.status = 'active' AND n.criticality = 3 RETURN count(n) AS c")
prop = timed("MATCH (n:Task:Want) WHERE n.archived_at IS NULL AND n.status = 'active' AND n.criticality = 3 RETURN count(n) AS c")
print(f"  active-filter only: moved-to-Archive {edge:.1f} ms vs stored flag {prop:.1f} ms")
