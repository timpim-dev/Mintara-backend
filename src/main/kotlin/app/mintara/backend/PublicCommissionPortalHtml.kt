package app.mintara.backend

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object PublicCommissionPortalHtml {
    private val template: String by lazy {
        val stream = requireNotNull(
            PublicCommissionPortalHtml::class.java.classLoader.getResourceAsStream("public/commission_portal.html"),
        ) { "Missing public/commission_portal.html resource" }
        stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun renderActive(rawToken: String, view: PublicLinkView): String {
        val materials = view.allowedMaterials.ifEmpty { listOf("Custom") }
        return template
            .replace("{{PAGE_TITLE}}", escapeHtml(view.title))
            .replace("{{INVALID_CLASS}}", "hidden")
            .replace("{{ACTIVE_CLASS}}", "")
            .replace("{{LINK_TITLE}}", escapeHtml(view.title))
            .replace("{{PRIVACY_NOTICE}}", escapeHtml(view.privacyNotice))
            .replace("{{NON_BINDING_NOTICE}}", escapeHtml(view.nonBindingQuoteNotice))
            .replace("{{RAW_TOKEN_JSON}}", Json.encodeToString(rawToken))
            .replace("{{MATERIALS_JSON}}", Json.encodeToString(materials))
    }

    fun renderInvalidOrExpired(): String = template
        .replace("{{PAGE_TITLE}}", "Link Unavailable")
        .replace("{{INVALID_CLASS}}", "")
        .replace("{{ACTIVE_CLASS}}", "hidden")
        .replace("{{LINK_TITLE}}", "Link Unavailable")
        .replace("{{PRIVACY_NOTICE}}", "")
        .replace("{{NON_BINDING_NOTICE}}", "")
        .replace("{{RAW_TOKEN_JSON}}", "\"\"")
        .replace("{{MATERIALS_JSON}}", "[]")

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
