package com.running.frontend

import com.running.tenant.TenantModes
import com.running.tenant.web.TenantCapabilities
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.DefaultListableBeanFactory

/** The one navigation table (improvement plan 3.2): every page has one section and one tab, also on deep pages. */
class NavigationTest {

    /** Without the multi-user flag TenantCapabilities answers like the single-user app (both sources), no Spring needed. */
    private fun nav(): Navigation {
        val provider = DefaultListableBeanFactory().getBeanProvider(TenantModes::class.java)
        return Navigation(TenantCapabilities(provider))
    }

    @Test
    fun `every tab belongs to its own section and is its own active tab`() {
        NavPlan.tabs.forEach { (section, tabs) ->
            tabs.forEach { tab ->
                assertEquals(section, NavPlan.sectionFor(tab.path), "section of ${tab.path}")
                assertEquals(tab.key, NavPlan.tabFor(tab.path), "tab of ${tab.path}")
                assertTrue(tab.path.startsWith("/"), "tab path ${tab.path}")
            }
        }
    }

    @Test
    fun `no two tabs share a path`() {
        val paths = NavPlan.tabs.values.flatten().map { it.path }
        assertEquals(paths.size, paths.toSet().size)
    }

    @Test
    fun `deep pages still show the section and tab they belong to`() {
        assertEquals(NavSection.TODAY to null, NavPlan.resolve("/today"))
        assertEquals(NavSection.PLANNING to "week", NavPlan.resolve("/next-training"))
        assertEquals(NavSection.TRAINING to "activities", NavPlan.resolve("/activity/42"))
        assertEquals(NavSection.TRAINING to "activities", NavPlan.resolve("/performance/run/42"))
        assertEquals(NavSection.TRAINING to "activities", NavPlan.resolve("/rate-training/42"))
        assertEquals(NavSection.TRAINING to "compare", NavPlan.resolve("/blocks"))
        assertEquals(NavSection.ANALYSIS to "load", NavPlan.resolve("/load/response"))
        assertEquals(NavSection.ANALYSIS to "patterns", NavPlan.resolve("/deviations"))
        assertEquals(NavSection.RACE to "prep", NavPlan.resolve("/race/prep"))
        assertEquals(NavSection.RACE to "race", NavPlan.resolve("/race/entry"))
        assertEquals(NavSection.RACE to "race", NavPlan.resolve("/race"))
    }

    @Test
    fun `a prefix only matches on a segment boundary`() {
        assertNull(NavPlan.sectionFor("/loader"))
        assertNull(NavPlan.sectionFor("/racing"))
        assertNull(NavPlan.sectionFor("/compare-runs-extra"))
        assertNull(NavPlan.sectionFor("/login"))
    }

    @Test
    fun `the layout has five sections and one tab row per section`() {
        val nav = nav()
        assertEquals(
            listOf("vandaag", "planning", "trainingen", "analyse", "wedstrijd"),
            nav.sections("/").map { it.key },
        )
        assertEquals(listOf("Week", "Maand", "Plan bewerken"), nav.tabs("/week").map { it.label })
        assertEquals("week", nav.tabs("/week").first { it.active }.key)
        assertEquals("activities", nav.tabs("/activity/7").first { it.active }.key)
        assertEquals("activities", nav.tabs("/performance/run/7").first { it.active }.key)
        assertTrue(nav.tabs("/physiology").isEmpty(), "a profile page has no tab row")
        assertTrue(nav.sections("/race").first { it.active }.key == "wedstrijd")
    }

    @Test
    fun `pages outside the navigation get no active section`() {
        val nav = nav()
        listOf("/login", "/register", "/setup", "/unavailable", "/settings", "/ai", "/physiology").forEach { path ->
            assertNull(nav.activeSection(path), path)
        }
        assertTrue(nav.isProfilePage("/physiology"))
        assertTrue(nav.isProfilePage("/admin/users"))
        assertTrue(!nav.isProfilePage("/week"))
    }
}
