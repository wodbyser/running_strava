package com.running.frontend

import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping

/** The old profile page merged into Physiology (improvement plan 3.2): one input place per parameter. */
@Controller
class CoachController {
    @GetMapping("/coach")
    fun coach(request: HttpServletRequest): String = redirect("/physiology", request)

    internal companion object {
        /** Keeps the query string of a vanished page, so bookmarks and links in AI prompts still land on the right view. */
        fun redirect(target: String, request: HttpServletRequest): String =
            "redirect:$target" + (request.queryString?.takeIf { it.isNotBlank() }?.let { "?$it" } ?: "")
    }
}
