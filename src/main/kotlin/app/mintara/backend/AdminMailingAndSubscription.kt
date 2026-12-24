package app.mintara.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CompletableFuture

internal enum class SubscriptionEmailEvent {
    ACTIVATED,
    RENEWED,
    REMINDER_3D,
    EXPIRED,
    CANCELLED,
}

private val DATE_FMT_UTC: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US).withZone(ZoneOffset.UTC)

internal fun applySubscriptionDuration(
    acc: StoredAccount,
    newPlan: PlanTier,
    durationCount: Int?,
    nowUtc: Long = System.currentTimeMillis(),
) {
    val nowZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowUtc), ZoneOffset.UTC)
    when (newPlan) {
        PlanTier.PRO_MONTHLY -> {
            val months = (durationCount ?: 1).coerceIn(1, 120)
            acc.subscriptionExpiresAtUtc = nowZdt.plusMonths(months.toLong()).toInstant().toEpochMilli()
            acc.subscriptionDurationLabel = "$months month${if (months == 1) "" else "s"}"
            acc.lastRenewalReminderSentForExpiryUtc = null
        }
        PlanTier.PRO_YEARLY -> {
            val years = (durationCount ?: 1).coerceIn(1, 20)
            acc.subscriptionExpiresAtUtc = nowZdt.plusYears(years.toLong()).toInstant().toEpochMilli()
            acc.subscriptionDurationLabel = "$years year${if (years == 1) "" else "s"}"
            acc.lastRenewalReminderSentForExpiryUtc = null
        }
        PlanTier.SELF_HOSTED -> {
            acc.subscriptionExpiresAtUtc = null
            acc.subscriptionDurationLabel = "Self-Hosted (No Expiry)"
            acc.lastRenewalReminderSentForExpiryUtc = null
        }
        PlanTier.FREE -> {
            acc.subscriptionExpiresAtUtc = null
            acc.subscriptionDurationLabel = null
            acc.lastRenewalReminderSentForExpiryUtc = null
        }
    }
}

private fun subscriptionMailTuple(
    event: SubscriptionEmailEvent,
    planLabel: String,
    durationLabel: String,
    nextRenewalLabel: String,
): MailTuple = when (event) {
    SubscriptionEmailEvent.ACTIVATED -> MailTuple(
        subject = "Welcome to $planLabel",
        badge = "SUBSCRIPTION • ACTIVE",
        title = "$planLabel Activated",
        subtitle = "Your plan is live on Mintara Cloud.",
        body = "Your $planLabel subscription ($durationLabel) is now active with expanded encrypted backup " +
            "storage, Pro AI Trade Estimates, and commission portal features.",
        heroBg = "#235205",
        heroFg = "#d9f7a3",
    )
    SubscriptionEmailEvent.RENEWED -> MailTuple(
        subject = "$planLabel Renewed",
        badge = "SUBSCRIPTION • RENEWED",
        title = "$planLabel Renewed",
        subtitle = "Your subscription term has been extended ($durationLabel).",
        body = "Your Mintara subscription has been updated. Your next renewal date is $nextRenewalLabel.",
        heroBg = "#064c8c",
        heroFg = "#eaf4ff",
    )
    SubscriptionEmailEvent.REMINDER_3D -> MailTuple(
        subject = "Upcoming Renewal: $planLabel",
        badge = "SUBSCRIPTION • REMINDER",
        title = "Renewal Coming Up",
        subtitle = "Your $planLabel term ends on $nextRenewalLabel.",
        body = "This is a quick reminder that your $planLabel term ($durationLabel) expires on $nextRenewalLabel. " +
            "Your local data always stays on your device, and your cloud account remains accessible.",
        heroBg = "#5d1384",
        heroFg = "#f7d8ff",
    )
    SubscriptionEmailEvent.EXPIRED -> MailTuple(
        subject = "Mintara Pro Term Ended",
        badge = "SUBSCRIPTION • EXPIRED",
        title = "Your Pro Term Has Ended",
        subtitle = "Your account has returned to the Mintara Free tier.",
        body = "Your previous Pro term ended. All your local data and existing encrypted backups remain safe; " +
            "renew anytime to restore Pro quotas and AI Trade Estimates.",
        heroBg = "#8b3100",
        heroFg = "#ffede4",
    )
    SubscriptionEmailEvent.CANCELLED -> MailTuple(
        subject = "Mintara Subscription Updated",
        badge = "SUBSCRIPTION • FREE TIER",
        title = "Switched to Mintara Free",
        subtitle = "Your account is now on the Mintara Free plan.",
        body = "Your Mintara Cloud account has been switched to the Free tier. Your local workspace and " +
            "encrypted backups remain intact.",
        heroBg = "#5d1384",
        heroFg = "#f7d8ff",
    )
}

internal fun sendSubscriptionLifecycleEmail(
    mailer: TransactionalEmailSender?,
    acc: StoredAccount,
    event: SubscriptionEmailEvent,
    assetBaseUrl: String,
    async: Boolean = true,
) {
    val canEmail = mailer != null && acc.email.contains("@") && !acc.email.endsWith("@mintara.local")
    if (!canEmail) return
    val planLabel = when (acc.planTier) {
        PlanTier.FREE -> "Mintara Free"
        PlanTier.PRO_MONTHLY -> "Mintara Pro Monthly"
        PlanTier.PRO_YEARLY -> "Mintara Pro Yearly"
        PlanTier.SELF_HOSTED -> "Mintara Self-Hosted"
    }
    val durationLabel = acc.subscriptionDurationLabel ?: "Standard"
    val nextRenewalLabel = acc.subscriptionExpiresAtUtc?.let { DATE_FMT_UTC.format(Instant.ofEpochMilli(it)) }
        ?: if (acc.planTier == PlanTier.SELF_HOSTED) "No Expiry" else "—"
    val tpl = subscriptionMailTuple(event, planLabel, durationLabel, nextRenewalLabel)
    val html = MintaraBrandedEmailTemplates.renderSubscriptionEmailHtml(
        MintaraBrandedEmailTemplates.SubscriptionTemplateSpec(
            badgeText = tpl.badge,
            heroTitle = tpl.title,
            heroSubtitle = tpl.subtitle,
            planLabel = planLabel,
            durationLabel = durationLabel,
            nextRenewalLabel = nextRenewalLabel,
            bodyMessage = tpl.body,
            heroBg = tpl.heroBg,
            heroFg = tpl.heroFg,
            assetBaseUrl = assetBaseUrl,
        ),
    )
    val text = "${tpl.title}\n${tpl.subtitle}\n\nPlan: $planLabel ($durationLabel)\nNext renewal: $nextRenewalLabel\n\n${tpl.body}"
    val task = Runnable { runCatching { mailer!!.sendEmail(acc.email, tpl.subject, text, html) } }
    if (async) CompletableFuture.runAsync(task) else task.run()
}

private data class MailTuple(
    val subject: String,
    val badge: String,
    val title: String,
    val subtitle: String,
    val body: String,
    val heroBg: String,
    val heroFg: String,
)

internal fun TenantIsolatedStore.processSubscriptionRenewals(
    mailer: TransactionalEmailSender?,
    assetBaseUrl: String,
    nowUtc: Long = System.currentTimeMillis(),
): Int {
    var processed = 0
    val threeDaysMs = 3L * 24L * 60L * 60L * 1000L
    var dirty = false
    accountsByTenant.values.forEach { acc ->
        val exp = acc.subscriptionExpiresAtUtc ?: return@forEach
        if (acc.planTier != PlanTier.PRO_MONTHLY && acc.planTier != PlanTier.PRO_YEARLY) return@forEach
        if (nowUtc >= exp) {
            acc.planTier = PlanTier.FREE
            acc.subscriptionExpiresAtUtc = null
            acc.subscriptionDurationLabel = null
            acc.lastRenewalReminderSentForExpiryUtc = null
            dirty = true
            processed++
            sendSubscriptionLifecycleEmail(mailer, acc, SubscriptionEmailEvent.EXPIRED, assetBaseUrl, async = false)
        } else if (exp - nowUtc <= threeDaysMs && acc.lastRenewalReminderSentForExpiryUtc != exp) {
            acc.lastRenewalReminderSentForExpiryUtc = exp
            dirty = true
            processed++
            sendSubscriptionLifecycleEmail(mailer, acc, SubscriptionEmailEvent.REMINDER_3D, assetBaseUrl, async = false)
        }
    }
    if (dirty) persistState()
    return processed
}

internal fun TenantIsolatedStore.listAllMailingLists(): List<MailingListViewDto> {
    val allAccounts = accountsByTenant.values.filter { !it.suspended && it.email.contains("@") }
    fun autoList(id: String, name: String, desc: String, pred: (StoredAccount) -> Boolean): MailingListViewDto {
        val emails = allAccounts.filter(pred).map { it.email.lowercase() }.distinct().sorted()
        return MailingListViewDto(id = id, name = name, description = desc, isAuto = true, memberEmails = emails, memberCount = emails.size)
    }
    val auto = listOf(
        autoList("auto-all", "All Users", "Every active registered Mintara account") { true },
        autoList("auto-free", "Free Plan", "Accounts on the Free tier") { it.planTier == PlanTier.FREE },
        autoList("auto-monthly-pro", "Monthly Pro", "Accounts on PRO_MONTHLY") { it.planTier == PlanTier.PRO_MONTHLY },
        autoList("auto-yearly-pro", "Yearly Pro", "Accounts on PRO_YEARLY") { it.planTier == PlanTier.PRO_YEARLY },
        autoList("auto-self-hosted", "Self-Hosted", "Accounts on SELF_HOSTED") { it.planTier == PlanTier.SELF_HOSTED },
    )
    val custom = mailingListsById.values.sortedBy { it.createdAtUtc }.map { list ->
        val clean = list.memberEmails.map { it.trim().lowercase() }.filter { it.contains("@") }.distinct().sorted()
        MailingListViewDto(
            id = list.id,
            name = list.name,
            description = list.description,
            isAuto = false,
            memberEmails = clean,
            memberCount = clean.size,
        )
    }
    return auto + custom
}

internal fun TenantIsolatedStore.upsertCustomMailingList(listId: String?, req: MailingListUpsertRequest): MailingListViewDto {
    val cleanEmails = req.memberEmails.map { it.trim().lowercase() }.filter { it.contains("@") }.distinct().toMutableList()
    val id = listId?.takeIf { it.isNotBlank() && !it.startsWith("auto-") }
        ?: "list-${BackendIdGenerator.newUuid().take(8)}"
    val existing = mailingListsById[id]
    val stored = if (existing != null) {
        existing.name = req.name.trim().ifBlank { existing.name }.take(80)
        existing.description = req.description.trim().take(240)
        existing.memberEmails.clear()
        existing.memberEmails.addAll(cleanEmails)
        existing
    } else {
        StoredMailingList(
            id = id,
            name = req.name.trim().ifBlank { "Custom List" }.take(80),
            description = req.description.trim().take(240),
            memberEmails = cleanEmails,
            createdAtUtc = System.currentTimeMillis(),
        ).also { mailingListsById[id] = it }
    }
    persistState()
    return MailingListViewDto(
        id = stored.id,
        name = stored.name,
        description = stored.description,
        isAuto = false,
        memberEmails = stored.memberEmails.sorted(),
        memberCount = stored.memberEmails.size,
    )
}

internal fun TenantIsolatedStore.deleteCustomMailingList(listId: String): Boolean {
    if (listId.startsWith("auto-")) return false
    val removed = mailingListsById.remove(listId) != null
    if (removed) persistState()
    return removed
}

internal fun TenantIsolatedStore.resolveCampaignRecipients(req: AdminCampaignSendRequest): List<String> {
    val listsById = listAllMailingLists().associateBy { it.id }
    val out = linkedSetOf<String>()
    when (req.targetMode.uppercase()) {
        "ALL" -> listsById["auto-all"]?.memberEmails?.let(out::addAll)
        "LISTS" -> req.listIds.forEach { id -> listsById[id]?.memberEmails?.let(out::addAll) }
        "ACCOUNTS" -> req.accountEmails.map { it.trim().lowercase() }.filter { it.contains("@") }.let(out::addAll)
        else -> {
            req.listIds.forEach { id -> listsById[id]?.memberEmails?.let(out::addAll) }
            req.accountEmails.map { it.trim().lowercase() }.filter { it.contains("@") }.let(out::addAll)
        }
    }
    return out.toList()
}

internal fun Route.registerAdminMailingAndCampaignRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
    mailer: TransactionalEmailSender?,
) {
    registerMailingListCrudRoutes(store, config)
    registerMailerPresetRoutes(store, config)
    registerMailerInboxRoutes(store, config)
    registerMailerSendRoute(store, config, mailer)
}

internal fun builtInMailPresets(): List<MailPresetDto> = listOf(
    MailPresetDto(
        id = "preset-early-access",
        name = "Early Access Invite",
        description = "Invite Android testers to Google Play Closed Alpha",
        subject = "Invitation: Mintara Closed Early Access (Android)",
        badgeText = "EARLY ACCESS",
        heroAccent = "LIME",
        headline = "You're Invited to Mintara Early Access",
        subtitle = "A local-first personal finance, budgeting, and commission app for Android",
        bodyText = "If you received this email, you are invited to join the Mintara Closed Early Access on Google Play.\n\n" +
            "How early access works:\n" +
            "1. Open the application form using the button below to join the closed testing track.\n" +
            "2. Install Mintara from Google Play and keep it installed for 14 days.\n" +
            "3. After 14 days, you will receive a short feedback form.",
        ctaLabel = "Apply for Early Access",
        ctaUrl = "https://heyform.felixx.dev/form/KKzTHGSC",
    ),
    MailPresetDto(
        id = "preset-feedback-14d",
        name = "14-Day Feedback Form",
        description = "Follow-up after the 14-day closed testing window",
        subject = "Mintara Early Access: Share Your Feedback",
        badgeText = "BETA FEEDBACK",
        heroAccent = "PLUM",
        headline = "Thanks for Testing Mintara!",
        subtitle = "Your 14-day closed testing window is complete — tell us what you think",
        bodyText = "Thank you for keeping Mintara installed during the closed testing period. " +
            "Feel free to keep using the app for free!\n\n" +
            "If you spotted any bugs, UX friction, or have feature ideas, please share them in the short form below.",
        ctaLabel = "Submit Beta Feedback",
        ctaUrl = "https://heyform.felixx.dev/",
    ),
    MailPresetDto(
        id = "preset-release-update",
        name = "New App Release",
        description = "Announce a new Mintara version & changelog",
        subject = "Mintara Update Available",
        badgeText = "NEW UPDATE",
        heroAccent = "BLUE",
        headline = "A New Mintara Update Is Live",
        subtitle = "Improvements, bug fixes, and smoother cloud sync",
        bodyText = "We just pushed a new update to Mintara with reliability fixes and polish.\n\n" +
            "Update from Google Play (or GitHub Releases) to get the latest improvements.",
        ctaLabel = "View on GitHub",
        ctaUrl = "https://github.com/timpim-dev/Mintara-app/releases",
    ),
    MailPresetDto(
        id = "preset-maintenance",
        name = "Server Maintenance",
        description = "Notify users of brief Mintara Cloud maintenance",
        subject = "Scheduled Mintara Cloud Maintenance",
        badgeText = "MAINTENANCE",
        heroAccent = "RUST",
        headline = "Brief Cloud Maintenance Window",
        subtitle = "Your local device data remains 100% available offline",
        bodyText = "Mintara Cloud will undergo brief scheduled maintenance. Local app usage on your phone is " +
            "completely unaffected, and encrypted backups will sync automatically once maintenance completes.",
        ctaLabel = "",
        ctaUrl = "",
    ),
)

internal fun TenantIsolatedStore.processScheduledEmails(
    mailer: TransactionalEmailSender?,
    assetBaseUrl: String,
    nowUtc: Long = System.currentTimeMillis(),
): Int {
    if (mailer == null) return 0
    var sent = 0
    var dirty = false
    emailMessagesById.values.filter {
        it.status == "SCHEDULED" && it.scheduledAtUtc != null && it.scheduledAtUtc!! <= nowUtc
    }.forEach { msg ->
        val recipients = resolveCampaignRecipients(
            AdminCampaignSendRequest(
                targetMode = msg.targetMode,
                listIds = msg.listIds,
                accountEmails = msg.accountEmails,
                subject = msg.subject,
                headline = msg.headline,
                bodyText = msg.bodyText,
            ),
        )
        if (recipients.isNotEmpty()) {
            dispatchCampaignEmails(mailer, assetBaseUrl, msg, recipients, async = false)
        }
        msg.status = "SENT"
        msg.sentAtUtc = nowUtc
        msg.sentCount = recipients.size
        msg.updatedAtUtc = nowUtc
        dirty = true
        sent++
    }
    if (dirty) persistState()
    return sent
}

private fun dispatchCampaignEmails(
    mailer: TransactionalEmailSender,
    assetBaseUrl: String,
    msg: StoredEmailMessage,
    recipients: List<String>,
    async: Boolean = true,
) {
    val html = MintaraBrandedEmailTemplates.renderCampaignEmailHtml(
        badgeText = msg.badgeText,
        heroTitle = msg.headline,
        heroSubtitle = msg.subtitle,
        bodyText = msg.bodyText,
        ctaLabel = msg.ctaLabel,
        ctaUrl = msg.ctaUrl,
        heroAccent = msg.heroAccent,
        listNote = "Mintara Cloud (${msg.targetMode.lowercase()})",
        assetBaseUrl = assetBaseUrl,
    )
    val text = buildString {
        appendLine(msg.headline)
        if (msg.subtitle.isNotBlank()) appendLine(msg.subtitle)
        appendLine()
        appendLine(msg.bodyText)
        if (msg.ctaLabel.isNotBlank() && msg.ctaUrl.isNotBlank()) {
            appendLine()
            appendLine("${msg.ctaLabel}: ${msg.ctaUrl}")
        }
    }
    val task = Runnable {
        recipients.forEach { email ->
            runCatching { mailer.sendEmail(email, msg.subject.trim(), text, html) }
        }
    }
    if (async) CompletableFuture.runAsync(task) else task.run()
}

private fun Route.registerMailerPresetRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
) {
    fun ensureSeeded() {
        if (!store.mailPresetsInitialized) {
            builtInMailPresets().forEach { store.mailPresetsById[it.id] = it }
            store.mailPresetsInitialized = true
        }
    }

    get("/api/v1/admin/mailer/presets") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val wasInit = store.mailPresetsInitialized
        ensureSeeded()
        if (!wasInit) store.persistState()
        call.respond(HttpStatusCode.OK, store.mailPresetsById.values.toList())
    }

    post("/api/v1/admin/mailer/presets") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val req = call.receive<MailPresetDto>()
        if (req.name.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Preset name is required"))
        }
        ensureSeeded()
        val id = req.id.takeIf { it.isNotBlank() } ?: "preset-${BackendIdGenerator.newUuid().take(8)}"
        val saved = req.copy(id = id, name = req.name.trim())
        store.mailPresetsById[id] = saved
        store.persistState()
        call.respond(HttpStatusCode.Created, saved)
    }

    put("/api/v1/admin/mailer/presets/{id}") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@put call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val id = call.parameters["id"].orEmpty()
        val req = call.receive<MailPresetDto>()
        if (req.name.isBlank()) {
            return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Preset name is required"))
        }
        val saved = req.copy(id = id, name = req.name.trim())
        store.mailPresetsById[id] = saved
        store.mailPresetsInitialized = true
        store.persistState()
        call.respond(HttpStatusCode.OK, saved)
    }

    delete("/api/v1/admin/mailer/presets/{id}") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@delete call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val id = call.parameters["id"].orEmpty()
        ensureSeeded()
        if (store.mailPresetsById.remove(id) == null) {
            return@delete call.respond(HttpStatusCode.NotFound, mapOf("error" to "Preset not found"))
        }
        store.persistState()
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun Route.registerMailerInboxRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
) {

    get("/api/v1/admin/mailer/messages") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val list = store.emailMessagesById.values.sortedByDescending { it.updatedAtUtc }
        call.respond(HttpStatusCode.OK, list)
    }

    post("/api/v1/admin/mailer/messages") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val req = call.receive<EmailDraftOrScheduleRequest>()
        val status = if (req.status.uppercase() == "SCHEDULED" && req.scheduledAtUtc != null) "SCHEDULED" else "DRAFT"
        val id = req.id?.takeIf { it.isNotBlank() } ?: "msg-${BackendIdGenerator.newUuid().take(8)}"
        val now = System.currentTimeMillis()
        val stored = StoredEmailMessage(
            id = id,
            status = status,
            targetMode = req.targetMode,
            listIds = req.listIds,
            accountEmails = req.accountEmails,
            subject = req.subject,
            badgeText = req.badgeText,
            heroAccent = req.heroAccent,
            headline = req.headline,
            subtitle = req.subtitle,
            bodyText = req.bodyText,
            ctaLabel = req.ctaLabel,
            ctaUrl = req.ctaUrl,
            scheduledAtUtc = if (status == "SCHEDULED") req.scheduledAtUtc else null,
            updatedAtUtc = now,
        )
        store.emailMessagesById[id] = stored
        store.persistState()
        call.respond(HttpStatusCode.OK, stored)
    }

    delete("/api/v1/admin/mailer/messages/{id}") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@delete call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val id = call.parameters["id"].orEmpty()
        if (store.emailMessagesById.remove(id) == null) {
            return@delete call.respond(HttpStatusCode.NotFound, mapOf("error" to "Message not found"))
        }
        store.persistState()
        call.respond(HttpStatusCode.NoContent)
    }

    post("/api/v1/admin/mailer/preview-count") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val req = call.receive<CampaignPreviewCountRequest>()
        val resolved = store.resolveCampaignRecipients(
            AdminCampaignSendRequest(
                targetMode = req.targetMode,
                listIds = req.listIds,
                accountEmails = req.accountEmails,
                subject = "preview",
                headline = "preview",
                bodyText = "preview",
            ),
        )
        call.respond(HttpStatusCode.OK, CampaignPreviewCountResponse(resolved.size, resolved.take(5)))
    }
}

private fun Route.registerMailingListCrudRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
) {
    get("/api/v1/admin/mailing-lists") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        call.respond(HttpStatusCode.OK, store.listAllMailingLists())
    }

    post("/api/v1/admin/mailing-lists") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val req = call.receive<MailingListUpsertRequest>()
        if (req.name.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "List name is required"))
        }
        call.respond(HttpStatusCode.Created, store.upsertCustomMailingList(null, req))
    }

    put("/api/v1/admin/mailing-lists/{listId}") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@put call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val id = call.parameters["listId"].orEmpty()
        if (id.startsWith("auto-")) {
            return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Auto mailing lists are read-only"))
        }
        val req = call.receive<MailingListUpsertRequest>()
        call.respond(HttpStatusCode.OK, store.upsertCustomMailingList(id, req))
    }

    delete("/api/v1/admin/mailing-lists/{listId}") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@delete call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val id = call.parameters["listId"].orEmpty()
        if (!store.deleteCustomMailingList(id)) {
            return@delete call.respond(HttpStatusCode.NotFound, mapOf("error" to "Custom list not found"))
        }
        call.respond(HttpStatusCode.NoContent)
    }
}

@Suppress("CyclomaticComplexMethod")
private fun Route.registerMailerSendRoute(
    store: TenantIsolatedStore,
    config: BackendConfig,
    mailer: TransactionalEmailSender?,
) {
    post("/api/v1/admin/mailer/send") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val req = call.receive<AdminCampaignSendRequest>()
        if (req.subject.isBlank() || req.headline.isBlank() || req.bodyText.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Subject, headline, and body are required"))
        }
        val recipients = store.resolveCampaignRecipients(req)
        if (recipients.isEmpty()) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "No matching recipients selected"))
        }
        if (mailer == null) {
            return@post call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "SMTP is not configured on this server"))
        }
        val assetBase = "https://${config.adminDomain}"
        val now = System.currentTimeMillis()
        val msg = StoredEmailMessage(
            id = "msg-${BackendIdGenerator.newUuid().take(8)}",
            status = "SENT",
            targetMode = req.targetMode,
            listIds = req.listIds,
            accountEmails = req.accountEmails,
            subject = req.subject.trim(),
            badgeText = req.badgeText,
            heroAccent = req.heroAccent,
            headline = req.headline,
            subtitle = req.subtitle,
            bodyText = req.bodyText,
            ctaLabel = req.ctaLabel,
            ctaUrl = req.ctaUrl,
            sentAtUtc = now,
            sentCount = recipients.size,
            updatedAtUtc = now,
        )
        store.emailMessagesById[msg.id] = msg
        store.persistState()
        dispatchCampaignEmails(mailer, assetBase, msg, recipients, async = true)
        call.respond(HttpStatusCode.OK, AdminCampaignSendResponse(sentCount = recipients.size, recipientEmails = recipients))
    }
}
