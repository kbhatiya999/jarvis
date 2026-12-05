# /// script
# requires-python = ">=3.11"
# dependencies = ["neo4j>=5.20,<6"]
# ///
"""Replays the scenarios against a disposable local Neo4j with the PARA-close schema. Started by run.sh."""
from __future__ import annotations

import os
import sys
import traceback

from harness import Graph, Run, D
from model import Para, run_checks
from reads import Reads
from seed import base_seed
import scenarios


ABLATIONS = (
    ["rel:" + r for r in ["SERVES", "PART_OF", "BLOCKS", "RESOLVES", "GUIDES", "DEPENDS_ON", "GOVERNS", "USES", "INVOLVES", "ABOUT", "FROM", "SUPERSEDES"]]
    + ["label:" + l for l in ["Obstacle", "Protocol", "Principle", "Dynamic", "Lesson", "Appointment", "Routine", "Quote", "Transaction",
                              "Thing", "Person", "State", "Move", "Event", "Resource"]]
    + ["feature:visibility"]
)


def ablation_table(g, P, R):
    """Switch each non-PARA element off in turn and count what breaks: an element nothing needs is a departure to remove."""
    print("ablation: what breaks when an element is switched off (all scenarios, assertions failed / scenarios that crashed)")
    rows = []
    for token in ABLATIONS:
        P.ablate = {token}
        failed, crashed, violations = 0, 0, 0
        for name, title, start, fn in scenarios.SCENARIOS:
            g.wipe()
            P.schema()
            t = Run(g, name)
            t.clock = D(start)
            P.run_ = t
            base_seed(P)
            try:
                with __import__("contextlib").redirect_stdout(open(os.devnull, "w")):
                    fn(t, P, R)
            except Exception:  # noqa: BLE001
                crashed += 1
            failed += len(t.failures)
            violations += len(run_checks(g))
        rows.append((token, failed, crashed, violations))
        print(f"  {token:<22} {failed:>3} failed  {crashed:>2} crashed  {violations:>3} integrity violations"
              + ("   <-- nothing needs it" if failed + crashed + violations == 0 else ""))
    P.ablate = set()
    return rows


def main(only: list[str]):
    g = Graph(os.environ["LAB_URI"])
    g.wait()
    P = Para(g)
    R = Reads(P)
    if only[:1] == ["--ablate"]:
        ablation_table(g, P, R)
        return
    total_pass, failures, forks, filed, gaps, check_fail = 0, [], [], 0, {}, []
    print(f"PARA-close schema lab: {len(scenarios.SCENARIOS)} scenarios")
    for name, title, start, fn in scenarios.SCENARIOS:
        if only and not any(name.startswith(o) or name.endswith(o) for o in only):
            continue
        g.wipe()
        P.schema()
        t = Run(g, name)
        t.clock = D(start)
        P.run_ = t
        base_seed(P)
        print(f"== {name}: {title}")
        try:
            fn(t, P, R)
        except Exception as e:  # noqa: BLE001 - report and carry on with the next scenario
            t.failures.append(f"[{name} / {t.step_label}] CRASH {type(e).__name__}: {str(e)[:400]}")
            traceback.print_exc(limit=3)
        violations = run_checks(g)
        for v in violations:
            check_fail.append(f"{name}: {v}")
        print(f"   {t.passed} passed, {len(t.failures)} failed, {len(violations)} integrity violations, "
              f"{len(t.forks)} forks / {t.filed} items filed")
        total_pass += t.passed
        failures += t.failures
        forks += t.forks
        filed += t.filed
        for k, v in t.gaps.items():
            gaps.setdefault(k, []).extend(v)
    print("\n== summary")
    print(f"assertions passed: {total_pass}   failed: {len(failures)}   integrity violations: {len(check_fail)}")
    print(f"filing: {filed} items filed, {len(forks)} forks")
    for f in forks:
        print("  fork:", f)
    ok = sorted(k for k, v in gaps.items() if all(v))
    bad = sorted(k for k, v in gaps.items() if not all(v))
    print(f"gap assertions: {len(ok)} gaps pass ({', '.join(ok)}); failing: {', '.join(bad) or 'none'}")
    for f in failures + check_fail:
        print("  FAIL:", f)
    sys.exit(1 if failures or check_fail else 0)


if __name__ == "__main__":
    main(sys.argv[1:])
