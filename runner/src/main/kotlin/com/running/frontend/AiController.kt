package com.running.frontend

import com.fasterxml.jackson.annotation.JsonInclude
import com.running.ai.AiChatService
import com.running.ai.AiFailure
import com.running.ai.AiFailureException
import com.running.ai.AiMessages
import com.running.ai.AiProperties
import com.running.analysis.PagePromptService
import com.running.analysis.PromptPage
import jakarta.servlet.http.HttpSession
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody

@JsonInclude(JsonInclude.Include.NON_NULL)
data class AiAnswerResponse(
    val answer: String? = null,
    val model: String? = null,
    val provider: String? = null,
    val error: String? = null,
)

/** One page's prompt for the "Vraag AI" panel (improvement plan 3.5). The panel downloads the text itself. */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AiPromptResponse(
    val title: String? = null,
    val prompt: String? = null,
    val downloadName: String? = null,
    val aiEnabled: Boolean = false,
    val error: String? = null,
)

/**
 * One JSON endpoint for the in-app AI card. It only forwards the prompt that is already in the page. The model
 * is taken from the client but must be on the server-side free list (or the configured default); the base URL
 * never is. A JSON endpoint never falls through to the error page.
 */
@Controller
class AiController(
    private val service: AiChatService,
    private val properties: AiProperties,
    private val pagePrompts: PagePromptService,
) {
    private val log = LoggerFactory.getLogger(AiController::class.java)

    /**
     * The prompt for the page the panel was opened on (improvement plan 3.5). Only called when the panel opens, so a
     * page never pays for a prompt it does not show. The text is the page's own context; the question is appended by
     * the panel and never stored.
     */
    @GetMapping("/ai/prompt", produces = [MediaType.APPLICATION_JSON_VALUE])
    @ResponseBody
    fun prompt(
        @RequestParam(name = "page", required = false) page: String?,
        @RequestParam params: Map<String, String>,
    ): ResponseEntity<AiPromptResponse> {
        val known = PromptPage.of(page)
            ?: return ResponseEntity.badRequest()
                .body(AiPromptResponse(error = "Deze pagina heeft geen AI-prompt. Open het profielmenu voor AI-analyse."))
        val context = try {
            pagePrompts.build(known, params)
        } catch (e: Exception) {
            log.warn("Prompt for page {} failed: {}", known.key, e.javaClass.simpleName)
            null
        } ?: return ResponseEntity.badRequest()
            .body(AiPromptResponse(error = "Voor deze pagina is nu geen prompt beschikbaar. Probeer het opnieuw of open AI-analyse in het profielmenu."))
        return ResponseEntity.ok(
            AiPromptResponse(
                title = context.title,
                prompt = context.text,
                downloadName = context.downloadName,
                aiEnabled = properties.isConfigured,
            ),
        )
    }

    @PostMapping(
        "/ai/answer",
        consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    @ResponseBody
    fun answer(
        @RequestParam(name = "prompt", required = false) prompt: String?,
        @RequestParam(name = "model", required = false) model: String?,
        session: HttpSession,
    ): ResponseEntity<AiAnswerResponse> = try {
        val completion = service.complete(prompt.orEmpty(), session.id, model)
        ResponseEntity.ok(
            AiAnswerResponse(answer = completion.text, model = completion.model, provider = properties.providerName),
        )
    } catch (e: AiFailureException) {
        ResponseEntity.status(status(e.failure)).body(AiAnswerResponse(error = AiMessages.text(e.failure)))
    } catch (e: Exception) {
        // No upstream message or body reaches the client or the log.
        log.warn("AI request failed: {}", e.javaClass.simpleName)
        ResponseEntity.status(HttpStatus.BAD_GATEWAY)
            .body(AiAnswerResponse(error = AiMessages.text(AiFailure.PROVIDER_ERROR)))
    }

    private fun status(failure: AiFailure): HttpStatus = when (failure) {
        AiFailure.EMPTY_PROMPT, AiFailure.TOO_LARGE, AiFailure.MODEL_NOT_FREE -> HttpStatus.BAD_REQUEST
        AiFailure.NOT_CONFIGURED -> HttpStatus.SERVICE_UNAVAILABLE
        AiFailure.LOCAL_RATE_LIMIT, AiFailure.IN_FLIGHT, AiFailure.PROVIDER_RATE_LIMIT -> HttpStatus.TOO_MANY_REQUESTS
        AiFailure.TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT
        AiFailure.AUTH, AiFailure.MODEL_UNAVAILABLE, AiFailure.EMPTY_ANSWER, AiFailure.PROVIDER_ERROR ->
            HttpStatus.BAD_GATEWAY
    }
}
