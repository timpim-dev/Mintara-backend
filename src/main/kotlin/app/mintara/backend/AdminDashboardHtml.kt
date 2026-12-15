package app.mintara.backend

/**
 * Loads the lite, zero-framework M3 Expressive Admin Dashboard HTML template from resources.
 */
object AdminDashboardHtml {
    private val template: String by lazy {
        val stream = requireNotNull(
            AdminDashboardHtml::class.java.classLoader.getResourceAsStream("admin/dashboard.html"),
        ) { "Missing admin/dashboard.html resource" }
        stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun render(adminDomain: String): String = template.replace("{{ADMIN_DOMAIN}}", adminDomain)
}
