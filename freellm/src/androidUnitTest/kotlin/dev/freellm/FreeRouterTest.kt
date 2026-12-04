package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 25/5.1 (moved from the app: 20/4.1) the router, 20/4.2 sticky, 20/4.3 spread and reserve, 20/4.4 why nothing could serve. Everything is fake: the settings, the clock, the provider. */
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

    @Test fun `20-4-1 without grades the catalogue's tier orders the mind and Gemini leads`() {
        val order = mind(router()).candidates.map { it.ref }
        assertEquals(listOf(gem, gem36, qwen, g120), order, "Frontier 25, Frontier 39 (Gemini first), Frontier 39, Medium 83")
        val light = router().rank(Duty.LIGHT).candidates.map { it.ref }
        assertTrue(lite in light && nvUltra in light && g20 in light, "light work reaches Gemini's lite models, NVIDIA and Groq's 20B: $light")
        // the pool behind the wall is all four providers
        assertEquals(Provider.entries.toSet(), router().rank(Duty.LIGHT).candidates.map { it.ref.provider }.toSet())
    }

    @Test fun `20-4-1 grade beats room until room runs low`() {
        grades[g120 to Duty.HEAVY] = Grade.PASS
        assertEquals(g120, mind(router()).candidates.first().ref, "a pass leads though it is Medium and Gemini is Frontier")
        ledger.record(acct(Provider.GROQ), g120, use(3_500, 500)) // 4,000 of 8,000: half left
        assertEquals(g120, mind(router()).candidates.first().ref, "half the room left: no demotion")
        ledger.record(acct(Provider.GROQ), g120, use(3_000, 0)) // 7,000: 12% left
        val r = mind(router()).candidates
        assertEquals(gem, r.first().ref, "12% left: demoted below an untested Frontier model")
        assertTrue(r.first { it.ref == g120 }.score.headroomFactor < 1.0)
        assertTrue(r.first { it.ref == g120 }.score.headroomFactor >= FreeRouter.FLOOR, "never below the floor")
        // a weak model is last
        grades[qwen to Duty.HEAVY] = Grade.WEAK
        t += 120_000
        assertEquals(qwen, mind(router()).candidates.last().ref)
    }

    @Test fun `20-4-1 a model graded for the mind and one with no grade for light work`() {
        // NVIDIA's models carry light work only until graded
        assertFalse(mind(router()).candidates.any { it.ref.provider == Provider.NVIDIA })
        grades[nvUltra to Duty.HEAVY] = Grade.PASS
        assertEquals(nvUltra, mind(router()).candidates.first().ref)
    }

    @Test fun `20-4-1 the hard gates tools context room and rest`() {
        val noTools = TierModel(Provider.GROQ, "x/no-tools", "x", setOf(Duty.HEAVY), false, 100_000, Limits(), TierClass.FRONTIER, 1, source = "t", checked = "2026-12-01")
        val withTools = noTools.copy(id = "x/tools", tools = true, rank = 2)
        val r = router(listOf(noTools, withTools))
        assertEquals(listOf(ModelRef(Provider.GROQ, "x/tools")), r.rank(Duty.HEAVY, 500, true).candidates.map { it.ref })
        assertEquals("no tools", r.rank(Duty.HEAVY, 500, true).excluded.single().why)
        assertEquals(2, r.rank(Duty.HEAVY, 500, false).candidates.size, "without tools both serve")
        // the context
        val big = mind(router(), est = 300_000)
        assertTrue(big.excluded.any { it.model.ref == g120 && "context" in it.why }, big.why().toString())
        assertEquals(listOf(gem), big.candidates.map { it.ref }, "only 3.8 Flash has room for 300K tokens (3.6 Flash takes 250K a minute)")
        // room: the estimate plus what is out
        assertTrue(mind(router(), est = 6_000).candidates.any { it.ref == g120 })
        val lease = ledger.lease(acct(Provider.GROQ), g120, 5_000)
        assertFalse(mind(router(), est = 6_000).candidates.any { it.ref == g120 }, "5,000 of the minute are out")
        ledger.release(lease)
        // resting
        rests[gem] = t + 30_000
        assertFalse(mind(router()).candidates.any { it.ref == gem })
        t += 31_000
        assertTrue(mind(router()).candidates.any { it.ref == gem }, "the rest is over")
    }

    @Test fun `20-4-1 the key with the most room wins and keys of one account count once`() {
        keys[Provider.GROQ] = listOf(KeyOption("a", "Work", "org:1"), KeyOption("b", "Home", "org:2"), KeyOption("c", "Work 2", "org:1"))
        active[Provider.GROQ] = "a"
        ledger.record(Account(Provider.GROQ, "org:1"), g120, use(3_500, 500))
        val pick = router().rank(Duty.HEAVY, 500, true).candidates.first { it.ref == g120 }
        assertEquals("b", pick.key.id, "org 2 has all its room")
        assertEquals(Account(Provider.GROQ, "org:2"), pick.account)
        // with both equally full, the key in use stays
        ledger.record(Account(Provider.GROQ, "org:2"), g120, use(3_500, 500))
        assertEquals("a", router().rank(Duty.HEAVY, 500, true).candidates.first { it.ref == g120 }.key.id)
        // a key resting is not asked; every key resting: the model is out
        keys[Provider.GROQ] = keys[Provider.GROQ]!!.map { if (it.group == "org:1") it.copy(restUntil = t + 60_000) else it }
        assertEquals("b", router().rank(Duty.HEAVY, 500, true).candidates.first { it.ref == g120 }.key.id)
        keys[Provider.GROQ] = keys[Provider.GROQ]!!.map { it.copy(restUntil = t + 60_000) }
        val none = mind(router())
        assertTrue(none.excluded.any { it.model.ref == g120 && "resting until" in it.why })
        assertFalse(none.excluded.first { it.model.ref == g120 }.waitable, "a key's rest is not waited out")
    }

    @Test fun `20-4-1 headroom counts the pool and a key's account that cannot call the model is passed over`() {
        keys[Provider.GROQ] = listOf(KeyOption("a", "Work", "org:1"), KeyOption("b", "Home", "org:2"))
        gone[g120 to "a"] = "not in this provider's model list"
        val pick = router().rank(Duty.HEAVY, 500, true).candidates.first { it.ref == g120 }
        assertEquals("b", pick.key.id, "the key test says Work's account cannot call it: Home's can")
        gone[g120 to "b"] = "refused"
        val r = mind(router())
        assertTrue(r.excluded.any { it.model.ref == g120 && "key test" in it.why }, r.why().toString())
    }

    @Test fun `20-4-2 a model and a key stay put while they have room and a failure moves them once`() {
        val r = router()
        assertEquals(gem, mind(r).candidates.first().ref)
        r.served(g120, "GROQ1") // the mind's last call went to gpt-oss-120b
        val stuck = mind(r).candidates
        assertEquals(g120, stuck.first().ref, "it stays the pick while it has room")
        assertTrue(stuck.first().sticky)
        assertEquals("sticky", r.movement(g120, "GROQ1"))
        r.failed(g120, "busy")
        assertEquals(gem, mind(r).candidates.first().ref, "a failure moves it")
        assertTrue(r.movement(gem, "GEMINI1").startsWith("moved after openai/gpt-oss-120b: busy"))
        // not once it runs low
        r.served(g120, "GROQ1")
        ledger.record(acct(Provider.GROQ), g120, use(7_000))
        assertEquals(gem, mind(r).candidates.first().ref, "running low: not held")
    }

    @Test fun `20-4-2 a three round run stays on one key and a refusal in round two moves it once`() {
        keys[Provider.GROQ] = listOf(KeyOption("a", "Work", "org:1"), KeyOption("b", "Home", "org:2"))
        active[Provider.GROQ] = "a"
        val r = router()
        val used = ArrayList<String>()
        for (round in 1..3) {
            val (key, account) = r.chooseKey(g120, 1_500)!!
            used += key.id
            ledger.record(account, g120, use(800, 100)) // each round spends some of the account's minute, so the other account has more room
            r.served(g120, key.id)
            t += 5_000
        }
        assertEquals(listOf("a", "a", "a"), used, "round 2 and 3 reach the same account's prompt cache though org 2 has more room")
        // round two is refused: the key moves, once
        r.failed(g120, "429")
        val (moved, _) = r.chooseKey(g120, 1_500)!!
        assertEquals("b", moved.id)
        r.served(g120, moved.id)
        assertEquals("b", r.chooseKey(g120, 1_500)!!.first.id, "and stays there")
    }

    @Test fun `20-4-3 a call out and another in the same minute go to different allowances`() {
        // the mind's call is out on Groq's gpt-oss-120b, which would take only one of them
        grades[g120 to Duty.HEAVY] = Grade.PASS
        val r = router()
        val first = mind(r, est = 5_000).candidates.first()
        assertEquals(g120, first.ref)
        val lease = ledger.lease(first.account, first.ref, 5_000)
        val second = mind(r, est = 5_000).candidates.first()
        assertNotNull(second); assertTrue(second.ref != g120, "a consult started in the same minute goes elsewhere: ${second.ref}")
        ledger.release(lease)
        assertEquals(g120, mind(r, est = 5_000).candidates.first().ref)
    }

    @Test fun `20-4-3 background work leaves a reserve of the day for the owner`() {
        val lite = ModelRef(Provider.GEMINI, "gemini-3.5-flash-lite")
        val acct = acct(Provider.GEMINI)
        repeat(13) { ledger.record(acct, lite, use(100)); t += 61_000 } // 13 of 20: 35% left
        fun light(bg: Boolean) = router().rank(Duty.LIGHT, 500, true, background = bg)
        assertTrue(light(true).candidates.any { it.ref == lite }, "35% left: background may still use it")
        ledger.record(acct, lite, use(100)); t += 61_000 // 14 of 20: 30% left
        val bg = light(true)
        assertFalse(bg.candidates.any { it.ref == lite }, "30% left is the owner's")
        assertTrue(bg.excluded.any { it.model.ref == lite && "kept for what you ask" in it.why }, bg.why().toString())
        assertTrue(light(false).candidates.any { it.ref == lite }, "what the owner asks may use it down to the last request")
    }

    @Test fun `20-4-4 when nothing can serve there is one line per model and why`() {
        keys[Provider.NVIDIA] = emptyList(); keys[Provider.OPENROUTER] = emptyList()
        rests[lite] = t + 20 * 60_000
        held[Provider.GEMINI] = t + 3_600_000
        repeat(8) { ledger.record(acct(Provider.GROQ), g120, use(900, 100)) } // the minute is full
        gone[g20 to "GROQ1"] = "gone"
        val r = router().rank(Duty.LIGHT, 500, true)
        val lines = r.why()
        assertTrue(r.candidates.none { it.ref.provider == Provider.GEMINI || it.ref.provider == Provider.NVIDIA }, lines.toString())
        assertTrue(lines.any { it.startsWith("Gemini gemini-3.5-flash-lite") && "free limit holds it until @" in it }, lines.toString())
        assertTrue(lines.any { it.startsWith("NVIDIA ") && "no NVIDIA key" in it }, lines.toString())
        assertTrue(lines.any { it.startsWith("Groq openai/gpt-oss-20b") && "key test" in it }, lines.toString())
        assertEquals(TestCatalogue.catalogue.forDuty(Duty.LIGHT).size, lines.size + r.candidates.size, "every light model is either served or explained")
        held.clear()
        // minute full and day full say until when
        val m = mind(router(), est = 2_000)
        assertTrue(m.excluded.any { it.model.ref == g120 && "minute full until @" in it.why && it.waitable }, m.why().toString())
        val g = acct(Provider.GEMINI)
        repeat(20) { ledger.record(g, gem36, use(100)); t += 61_000 }
        val d = mind(router())
        assertTrue(d.excluded.any { it.model.ref == gem36 && "day full until @" in it.why && !it.waitable }, d.why().toString())
        // too large, an exclusion for this request
        val e = router().rank(Duty.HEAVY, 500, true, exclude = setOf(qwen))
        assertTrue(e.excluded.any { it.model.ref == qwen && it.why == "failed for this request" })
        // whyNot for one model
        assertEquals("not in the free-tier catalogue", router().whyNot(ModelRef(Provider.GROQ, "some/other")))
        assertNull(router().whyNot(qwen))
    }

    @Test fun `20-4-3 a simulated day of 200 mixed calls never meets a refusal while another allowance has room`() {
        t = 12 * 3_600_000L
        val truth = UsageLedger({ t }, null, TestCatalogue.catalogue) // the provider's own count, with the real limits
        val r = router()
        var refusals = 0; var unserved = 0
        val perModel = HashMap<ModelRef, Int>()
        val bgOnGeminiLite = HashMap<ModelRef, Int>()
        for (i in 0 until 200) {
            val background = i % 5 >= 3 // 3 in 5 are the owner's, 2 in 5 background
            val role = if (background) Duty.LIGHT else Duty.HEAVY
            val est = if (background) 1_500 else 4_000
            var tries = 0
            val exclude = HashSet<ModelRef>()
            while (true) {
                val pick = r.pick(role, est, true, background, exclude)
                if (pick == null) { unserved++; break }
                val tm = pick.model
                // the provider: Gemini 3.8 Flash's limits are not listed (20 a day, 10 a minute, in truth), the rest as catalogued
                val real = if (pick.ref == gem) Limits(rpm = 10, rpd = 20) else null
                val ok = truth.room(pick.account, pick.ref, est).fits && (real == null || gemFlashOk(truth, pick.account, pick.ref, real))
                if (!ok) {
                    refusals++
                    if (pick.ref == gem) { ledger.learn(pick.account, pick.ref, listOf(LearnedLimit(Window.RPD, 20), LearnedLimit(Window.RPM, 10))) }
                    exclude += pick.ref; r.failed(pick.ref, "429")
                    if (++tries > 4) { unserved++; break }
                    continue
                }
                val u = use(est - 1_000, 200)
                truth.record(pick.account, pick.ref, u); ledger.record(pick.account, pick.ref, u)
                r.served(pick.ref, pick.key.id)
                perModel[pick.ref] = (perModel[pick.ref] ?: 0) + 1
                if (background && tm.provider == Provider.GEMINI) bgOnGeminiLite[pick.ref] = (bgOnGeminiLite[pick.ref] ?: 0) + 1
                break
            }
            t += 4 * 60_000L + 20_000L
        }
        assertEquals(0, unserved, "every call was served: $perModel")
        assertTrue(refusals <= 1, "only Gemini 3.8 Flash's unlisted limit was met, once, and then learned ($refusals): $perModel")
        assertTrue(bgOnGeminiLite.values.all { it <= 14 }, "background keeps 30% of the lites' 20 a day for the owner: $bgOnGeminiLite")
        assertTrue((perModel[gem] ?: 0) <= 20 && (perModel[gem36] ?: 0) <= 20, "Gemini's day limits held: $perModel")
        assertTrue(perModel.keys.map { it.provider }.toSet().size >= 3, "the work spread over the providers: $perModel")
    }

    /** Gemini 3.8 Flash in the simulation: the provider's own 10 a minute and 20 a day, which the app does not know until it is refused. */
    private fun gemFlashOk(truth: UsageLedger, a: Account, ref: ModelRef, real: Limits): Boolean {
        val u = truth.usage(a, ref)
        return u.minuteRequests < real.rpm!! && u.dayRequests < real.rpd!!
    }
}
