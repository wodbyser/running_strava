package com.running.frontend

import com.running.tenant.web.TenantCapabilities
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ModelAttribute
import jakarta.servlet.http.HttpServletRequest

/**
 * The one table behind the navigation (improvement plan 3.2): every path belongs to one section and at most one tab.
 * The topbar, the mobile bar, the tab bar and the active state are all derived from here, so no template repeats a
 * link and a deep page (`/activity/…`, `/performance/run/…`, `/next-training`) still shows where it lives.
 *
 * Tabs respect the tenant's capabilities: a tab that does not exist for the user's source is not shown, and a section
 * without tabs disappears. A tab therefore never leads to `/unavailable`.
 */
enum class NavSection(val key: String, val label: String, val icon: String, val href: String, val probe: String) {
    TODAY("vandaag", "Vandaag", "today", "/", "/"),
    PLANNING("planning", "Planning", "planning", "/week", "/week"),
    TRAINING("trainingen", "Trainingen", "training", "/activities", "/activities"),
    ANALYSIS("analyse", "Analyse", "analysis", "/load", "/load"),
    RACE("wedstrijd", "Wedstrijd", "race", "/race/entry", "/race"),
}

data class NavTab(val key: String, val label: String, val path: String)

/** A tab as the template sees it. */
data class NavTabLink(val key: String, val label: String, val path: String, val active: Boolean)

/** A section as the topbar and the phone bar see it. */
data class NavSectionLink(val key: String, val label: String, val icon: String, val href: String, val active: Boolean)

private data class PathRule(val section: NavSection, val tab: String?, val prefix: String)

object NavPlan {
    val tabs: Map<NavSection, List<NavTab>> = mapOf(
        NavSection.TODAY to emptyList(),
        NavSection.PLANNING to listOf(
            NavTab("week", "Week", "/week"),
            NavTab("calendar", "Maand", "/calendar"),
            NavTab("plan", "Plan bewerken", "/plan"),
        ),
        NavSection.TRAINING to listOf(
            NavTab("activities", "Alle trainingen", "/activities"),
            NavTab("pbs", "Records", "/pbs"),
            NavTab("compare", "Vergelijken", "/compare-runs"),
            NavTab("terrain", "Terrein", "/terrain"),
        ),
        NavSection.ANALYSIS to listOf(
            NavTab("load", "Belasting", "/load"),
            NavTab("recovery", "Herstel", "/recovery"),
            NavTab("performance", "Prestaties", "/performance"),
            NavTab("patterns", "Patronen", "/patterns"),
            NavTab("history", "Dagadvies-historiek", "/history"),
            NavTab("pain", "Klachten", "/pain"),
        ),
        NavSection.RACE to listOf(
            NavTab("prep", "Voorbereiding", "/race/prep"),
            NavTab("race", "Voorspelling en pacing", "/race"),
            NavTab("history", "Terugblik", "/race/history"),
        ),
    )

    // Order matters: the more specific path comes first (`/race/prep` before `/race`, `/load/response` before `/load`).
    private val rules = listOf(
        PathRule(NavSection.TODAY, null, "/today"),
        PathRule(NavSection.PLANNING, "week", "/week"),
        PathRule(NavSection.PLANNING, "week", "/next-training"),
        PathRule(NavSection.PLANNING, "calendar", "/calendar"),
        PathRule(NavSection.PLANNING, "plan", "/plan"),
        PathRule(NavSection.TRAINING, "activities", "/activity/"),
        PathRule(NavSection.TRAINING, "activities", "/performance/run/"),
        PathRule(NavSection.TRAINING, "activities", "/rate-training/"),
        PathRule(NavSection.TRAINING, "activities", "/activities"),
        PathRule(NavSection.TRAINING, "pbs", "/pbs"),
        PathRule(NavSection.TRAINING, "compare", "/compare-runs"),
        PathRule(NavSection.TRAINING, "compare", "/compare"),
        PathRule(NavSection.TRAINING, "compare", "/blocks"),
        PathRule(NavSection.TRAINING, "terrain", "/terrain"),
        PathRule(NavSection.ANALYSIS, "load", "/load/response"),
        PathRule(NavSection.ANALYSIS, "load", "/load"),
        PathRule(NavSection.ANALYSIS, "recovery", "/recovery"),
        PathRule(NavSection.ANALYSIS, "performance", "/performance"),
        PathRule(NavSection.ANALYSIS, "patterns", "/patterns"),
        PathRule(NavSection.ANALYSIS, "patterns", "/deviations"),
        PathRule(NavSection.ANALYSIS, "history", "/history"),
        PathRule(NavSection.ANALYSIS, "pain", "/pain"),
        PathRule(NavSection.RACE, "prep", "/race/prep"),
        PathRule(NavSection.RACE, "history", "/race/history"),
        PathRule(NavSection.RACE, "race", "/race"),
    )

    fun resolve(path: String?): Pair<NavSection?, String?> {
        val p = path.orEmpty().ifEmpty { "/" }
        if (p == "/") return NavSection.TODAY to null
        val rule = rules.firstOrNull { matches(p, it.prefix) } ?: return null to null
        return rule.section to rule.tab
    }

    private fun matches(path: String, prefix: String): Boolean =
        path == prefix || (path.startsWith(prefix) && (prefix.endsWith("/") || path.getOrNull(prefix.length) == '/'))

    fun sectionFor(path: String?): NavSection? = resolve(path).first

    fun tabFor(path: String?): String? = resolve(path).second
}

/** Per request: the sections, the active one and the tabs of the section the current page belongs to. */
@Component("nav")
class Navigation(private val caps: TenantCapabilities) {

    fun sections(path: String?): List<NavSectionLink> {
        val active = NavPlan.sectionFor(path)
        return NavSection.entries.filter { section ->
            // A section with tabs lives on those tabs; a section without tabs (Vandaag) lives on its own page.
            if (NavPlan.tabs[section].isNullOrEmpty()) caps.available(section.probe) else availableTabs(section).isNotEmpty()
        }.map { section ->
            NavSectionLink(section.key, section.label, section.icon, section.href, section == active)
        }
    }

    fun activeSection(path: String?): String? = NavPlan.sectionFor(path)?.key

    fun sectionLabel(path: String?): String? = NavPlan.sectionFor(path)?.label

    fun tabs(path: String?): List<NavTabLink> {
        val section = NavPlan.sectionFor(path) ?: return emptyList()
        return tabsFor(section.key, NavPlan.tabFor(path))
    }

    /** The tab bar of one section; [active] is the tab of the page, or null for a detail page without its own tab. */
    fun tabsFor(section: String, active: String?): List<NavTabLink> {
        val key = NavSection.entries.firstOrNull { it.key == section } ?: return emptyList()
        return availableTabs(key).map { tab ->
            NavTabLink(tab.key, tab.label, tab.path, tab.key == active)
        }
    }

    fun isProfilePage(path: String?): Boolean = p(path).let {
        it == "/physiology" || it == "/ai" || it == "/settings" || it.startsWith("/settings/") ||
            it == "/backfill" || it == "/admin/users" || it.startsWith("/admin/")
    }

    private fun availableTabs(section: NavSection): List<NavTab> = NavPlan.tabs[section].orEmpty().filter { caps.available(it.path) }

    private fun p(path: String?): String = path.orEmpty().ifEmpty { "/" }
}

/** Puts the current path in every model, so the layout never has to guess it. No database, no tenant needed. */
@ControllerAdvice
class NavigationAdvice {
    @ModelAttribute("navPath")
    fun navPath(request: HttpServletRequest): String {
        val uri = request.requestURI.orEmpty()
        return uri.removePrefix(request.contextPath.orEmpty()).ifEmpty { "/" }
    }
}
