package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 40/2.2 The chip of an item (its kind and its home), the plain line of what it needs first and what is in its way, and the kept-for-later words of 40/2.3. */
class ItemHomeTest {
    private fun e(id: String, kind: String, title: String = id, homeId: String? = null, servesId: String? = null, home: String? = null, archived: Boolean = false, needs: List<String> = emptyList(), blocked: List<String> = emptyList()) =
        CatalogueEntry(id, listOf(kind), title, home, "active", archived = archived, homeId = homeId, servesId = servesId, needs = needs, blockedBy = blocked)

    private val cat = listOf(
        e("work", "Area", "Work"), e("health", "Area", "Health"), e("self", "Area", "Self"), e("home", "Area", "Home"), e("docs", "Resource", "Docs"),
        e("proj", "Project", "Visa", servesId = "work"), e("task", "Task", "Gym", homeId = "health"), e("sub", "Task", "Passport photo", homeId = "proj"),
        e("rout", "Routine", "Dishes", homeId = "home"), e("goal", "Goal", "Run a 10k", homeId = "self"), e("lost", "Task", "Lonely"), e("old", "Task", "Gone", archived = true),
        e("marriage", "Goal", "Evaluate marriage prospect"), e("obs", "Obstacle", "Sore wrist", homeId = "health"),
        e("khichdi", "Routine", "Cook khichdi", homeId = "home", needs = listOf("wash khichdi utensils"), blocked = listOf("difficulty washing spoons")),
    )
    private val lookup = ItemHome.lookup(cat)

    @Test fun aGoalIsNotAParaBucketSoItSaysGoalInTheArea() {
        assertEquals("Goal in Self", lookup.chip("goal"))
        assertEquals("Goal · No home yet", lookup.chip("marriage"))
    }

    @Test fun theNeedsAndTheBlockersSurviveTheSavedCopy() {
        val p = FakePlatform()
        Catalogue.save(p, cat, 1L, "c")
        val back = Catalogue.load(p).items.first { it.id == "khichdi" }
        assertEquals(listOf("wash khichdi utensils"), back.needs); assertEquals(listOf("difficulty washing spoons"), back.blockedBy)
        assertTrue(Catalogue.QUERY.contains("DEPENDS_ON") && Catalogue.QUERY.contains("BLOCKS") && "AS needs" in Catalogue.QUERY && "AS blocked_by" in Catalogue.QUERY)
    }

    @Test fun theDayLevelWordsAreMigrationWordsWithoutBlame() {
        val all = listOf(Suggest.stuckPhrases("X"), Suggest.stuckPhrases("X", small = true)).flatten()
        assertTrue("Keep X on my list" in all && "Shift the deadline of X to next Friday" in all && "Do a bit more of X each day" in all)
        for (p in all) for (blame in listOf("failed", "overdue", "late", "should have", "missed")) assertTrue(blame !in p, p)
    }
}
