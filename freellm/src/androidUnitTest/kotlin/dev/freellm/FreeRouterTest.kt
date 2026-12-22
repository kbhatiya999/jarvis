package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core FreeRouter rules: ordering/grades, hard gates, key choice, sticky fallback, leases/reserve, and 200-call day simulation. */
class FreeRouterTest {
    private var t = 12 * 3_600_000L
    private val ledger = UsageLedger({ t }, null, TestCatalogue.catalogue)
    private val gem = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
    private val gem36 = ModelRef(Provider.GEMINI, "gemini-3.6-flash")
    private val lite = ModelRef(Provider.GEMINI, "gemini-3.5-flash-lite")
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val g20 = ModelRef(Provider.GROQ, "openai/gpt-oss-20b")
    private val qwen = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")
    private val nvUltra = ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b")

    private val keys = HashMap<Provider, List<KeyOption>>()
    private val grades = HashMap<Pair<ModelRef, Duty>, Grade>()
    private val rests = HashMap<ModelRef, Long>()
    private val held = HashMap<Provider, Long>()
    private val gone = HashMap<Pair<ModelRef, String>, String>()
    private val active = HashMap<Provider, String>()
    private var providers = Provider.entries.toSet()

    init { for (p in Provider.entries) keys[p] = listOf(KeyOption("${p.name}1", "${p.label} key", "key:${p.name}1")) }

    private fun world() = FreeLlmConfig(
        now = { t }, keys = { keys[it].orEmpty() }, modelRestUntil = { rests[it] ?: 0L }, providerHeldUntil = { held[it] ?: 0L },
        grade = { r, role -> grades[r to role] ?: Grade.UNTESTED }, unavailable = { r, k -> gone[r to k] }, activeKey = { active[it] },
        describe = { "@${it / 1000}" }, providers = providers,
    )

    private fun router(catalogue: List<TierModel> = TestCatalogue.catalogue.models) = FreeRouter(world(), ledger, catalogue)
    private fun acct(p: Provider) = Account(p, "key:${p.name}1")
    private fun use(prompt: Int, completion: Int = 0) = TokenUse(prompt, completion, prompt + completion)
    private fun mind(r: FreeRouter, est: Int = 500, background: Boolean = false) = r.rank(Duty.HEAVY, est, true, background)

    @Test fun catalogueOrderingAndGradeBeatsRoomUntilLow() {
        assertEquals(listOf(gem, gem36, qwen, g120), mind(router()).candidates.map { it.ref })
        assertFalse(mind(router()).candidates.any { it.ref.provider == Provider.NVIDIA })

        grades[g120 to Duty.HEAVY] = Grade.PASS
        assertEquals(g120, mind(router()).candidates.first().ref)
        ledger.record(acct(Provider.GROQ), g120, use(6_500, 500)) // 7,000 of 8,000: low headroom
        val demoted = mind(router()).candidates
        assertEquals(gem, demoted.first().ref)
        assertTrue(demoted.first { it.ref == g120 }.score.headroomFactor in FreeRouter.FLOOR..0.999)

        grades[qwen to Duty.HEAVY] = Grade.WEAK
        grades[nvUltra to Duty.HEAVY] = Grade.PASS
        t += 120_000
        assertEquals(nvUltra, mind(router()).candidates.first().ref)
        assertEquals(qwen, mind(router()).candidates.last().ref)
    }

    @Test fun hardGatesToolsContextRoomAndRest() {
        val noTools = TierModel(Provider.GROQ, "x/no-tools", "x", setOf(Duty.HEAVY), false, 100_000, Limits(), TierClass.FRONTIER, 1, source = "t", checked = "2026-12-01")
        val withTools = noTools.copy(id = "x/tools", tools = true, rank = 2)
        val r = router(listOf(noTools, withTools))
        assertEquals(listOf(ModelRef(Provider.GROQ, "x/tools")), r.rank(Duty.HEAVY, 500, true).candidates.map { it.ref })
        assertEquals(2, r.rank(Duty.HEAVY, 500, false).candidates.size)

        assertEquals(listOf(gem), mind(router(), est = 300_000).candidates.map { it.ref })

        val lease = ledger.lease(acct(Provider.GROQ), g120, 5_000)
        assertFalse(mind(router(), est = 6_000).candidates.any { it.ref == g120 })
        ledger.release(lease)
        assertTrue(mind(router(), est = 6_000).candidates.any { it.ref == g120 })

        rests[gem] = t + 30_000
        assertFalse(mind(router()).candidates.any { it.ref == gem })
        t += 31_000
        assertTrue(mind(router()).candidates.any { it.ref == gem })

        assertEquals("not in the free-tier catalogue", router().whyNot(ModelRef(Provider.GROQ, "some/other")))
        assertNull(router().whyNot(qwen))
    }

    @Test fun keySelectionMostRoomAndUnavailableKeys() {
        keys[Provider.GROQ] = listOf(KeyOption("a", "Work", "org:1"), KeyOption("b", "Home", "org:2"), KeyOption("c", "Work 2", "org:1"))
        active[Provider.GROQ] = "a"
        ledger.record(Account(Provider.GROQ, "org:1"), g120, use(3_500, 500))
        assertEquals("b", router().rank(Duty.HEAVY, 500, true).candidates.first { it.ref == g120 }.key.id)

        ledger.record(Account(Provider.GROQ, "org:2"), g120, use(3_500, 500))
        assertEquals("a", router().rank(Duty.HEAVY, 500, true).candidates.first { it.ref == g120 }.key.id)

        keys[Provider.GROQ] = keys[Provider.GROQ]!!.map { it.copy(restUntil = t + 60_000) }
        val none = mind(router())
        assertTrue(none.excluded.any { it.model.ref == g120 && !it.waitable })

        keys[Provider.GROQ] = listOf(KeyOption("a", "Work", "org:1"), KeyOption("b", "Home", "org:2"))
        t += 61_000
        gone[g120 to "a"] = "missing"
        assertEquals("b", router().rank(Duty.HEAVY, 500, true).candidates.first { it.ref == g120 }.key.id)
        gone[g120 to "b"] = "refused"
        assertTrue(mind(router()).excluded.any { it.model.ref == g120 && "key test" in it.why })
    }

    @Test fun stickyModelAndKeyMoveOnceOnFailure() {
        val r = router()
        r.served(g120, "GROQ1")
        assertEquals(g120, mind(r).candidates.first().ref)
        r.failed(g120, "busy")
        assertEquals(gem, mind(r).candidates.first().ref)

        keys[Provider.GROQ] = listOf(KeyOption("a", "Work", "org:1"), KeyOption("b", "Home", "org:2"))
        active[Provider.GROQ] = "a"
        val rk = router()
        val used = (1..3).map {
            val (key, account) = rk.chooseKey(g120, 1_500)!!
            ledger.record(account, g120, use(800, 100))
            rk.served(g120, key.id)
            t += 5_000
            key.id
        }
        assertEquals(listOf("a", "a", "a"), used)
        rk.failed(g120, "429")
        assertEquals("b", rk.chooseKey(g120, 1_500)!!.first.id)
    }

    @Test fun inflightLeaseSpreadsWorkAndBackgroundKeepsReserve() {
        grades[g120 to Duty.HEAVY] = Grade.PASS
        val r = router()
        val first = mind(r, est = 5_000).candidates.first()
        val lease = ledger.lease(first.account, first.ref, 5_000)
        assertTrue(mind(r, est = 5_000).candidates.first().ref != g120)
        ledger.release(lease)

        val gAcct = acct(Provider.GEMINI)
        repeat(13) { ledger.record(gAcct, lite, use(100)); t += 61_000 }
        assertTrue(router().rank(Duty.LIGHT, 500, true, background = true).candidates.any { it.ref == lite })
        ledger.record(gAcct, lite, use(100)); t += 61_000 // 14 of 20: 30% left
        assertFalse(router().rank(Duty.LIGHT, 500, true, background = true).candidates.any { it.ref == lite })
        assertTrue(router().rank(Duty.LIGHT, 500, true, background = false).candidates.any { it.ref == lite })
    }

    @Test fun simulatedDayOf200MixedCallsStaysWithinLimits() {
        t = 12 * 3_600_000L
        val truth = UsageLedger({ t }, null, TestCatalogue.catalogue)
        val r = router()
        var refusals = 0
        var unserved = 0
        val perModel = HashMap<ModelRef, Int>()
        val bgOnGeminiLite = HashMap<ModelRef, Int>()
        for (i in 0 until 200) {
            val background = i % 5 >= 3
            val role = if (background) Duty.LIGHT else Duty.HEAVY
            val est = if (background) 1_500 else 4_000
            var tries = 0
            val exclude = HashSet<ModelRef>()
            while (true) {
                val pick = r.pick(role, est, true, background, exclude)
                if (pick == null) { unserved++; break }
                val real = if (pick.ref == gem) Limits(rpm = 10, rpd = 20) else null
                val ok = truth.room(pick.account, pick.ref, est).fits && (real == null || gemFlashOk(truth, pick.account, pick.ref, real))
                if (!ok) {
                    refusals++
                    if (pick.ref == gem) ledger.learn(pick.account, pick.ref, listOf(LearnedLimit(Window.RPD, 20), LearnedLimit(Window.RPM, 10)))
                    exclude += pick.ref
                    r.failed(pick.ref, "429")
                    if (++tries > 4) { unserved++; break }
                    continue
                }
                val u = use(est - 1_000, 200)
                truth.record(pick.account, pick.ref, u)
                ledger.record(pick.account, pick.ref, u)
                r.served(pick.ref, pick.key.id)
                perModel[pick.ref] = (perModel[pick.ref] ?: 0) + 1
                if (background && pick.model.provider == Provider.GEMINI) bgOnGeminiLite[pick.ref] = (bgOnGeminiLite[pick.ref] ?: 0) + 1
                break
            }
            t += 4 * 60_000L + 20_000L
        }
        assertEquals(0, unserved, "every call served: $perModel")
        assertTrue(refusals <= 1, "only Gemini 3.8 Flash's unlisted limit hit once ($refusals)")
        assertTrue(bgOnGeminiLite.values.all { it <= 14 }, "background keeps 30% reserve: $bgOnGeminiLite")
        assertTrue((perModel[gem] ?: 0) <= 20 && (perModel[gem36] ?: 0) <= 20)
        assertTrue(perModel.keys.map { it.provider }.toSet().size >= 3)
    }

    private fun gemFlashOk(truth: UsageLedger, a: Account, ref: ModelRef, real: Limits): Boolean {
        val u = truth.usage(a, ref)
        return u.minuteRequests < real.rpm!! && u.dayRequests < real.rpd!!
    }
}
