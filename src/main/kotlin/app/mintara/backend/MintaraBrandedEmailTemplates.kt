package app.mintara.backend

internal object MintaraBrandedEmailTemplates {

    fun renderOtpHtml(code: String, purpose: String): String {
        val spacedCode = code.trim().toCharArray().joinToString(" ")
        val safePurpose = esc(purpose.replaceFirstChar { it.uppercase() })
        return wrapShell(
            preheader = "Your Mintara verification code is $code",
            heroBg = "#5d1384",
            heroFg = "#f7d8ff",
            badgeText = "SECURITY • 2FA",
            heroTitle = safePurpose,
            heroSubtitle = "Enter this 6-digit code in Mintara. Expires in 10 minutes.",
            bodyHtml = """
                <div style="background:#235205;border-radius:24px;padding:24px 18px;text-align:center;margin-bottom:14px;">
                  <div style="font-size:12px;font-weight:800;letter-spacing:1.4px;color:#a8d56b;text-transform:uppercase;margin-bottom:8px;">
                    Verification Code
                  </div>
                  <div style="font-family:ui-monospace,SFMono-Regular,Menlo,Monaco,Consolas,monospace;font-size:38px;font-weight:900;letter-spacing:6px;color:#d9f7a3;">
                    ${esc(spacedCode)}
                  </div>
                </div>
                <div style="background:#252a1f;border-radius:18px;padding:14px 16px;color:#a1ab94;font-size:13px;font-weight:600;text-align:center;">
                  Didn’t request this code? You can safely ignore this email.
                </div>
            """.trimIndent(),
        )
    }

    fun renderCommissionerTrackingHtml(
        submission: StoredWebSubmission,
        fullTrackingUrl: String,
    ): String {
        val budgetLabel = formatMinorMoney(submission.budgetMinor, submission.currencyCode)
        val notesBlock = submission.notes.ifBlank { "No additional comments provided." }
        val shortRef = submission.submissionId.take(8).uppercase()
        return wrapShell(
            preheader = "Track & chat live about ${submission.requestedItem}",
            heroBg = "#5d1384",
            heroFg = "#f7d8ff",
            badgeText = "COMMISSION REQUEST SENT",
            heroTitle = esc(submission.requestedItem),
            heroSubtitle = "Hi ${esc(submission.customerName)} — your request is live with the creator!",
            bodyHtml = """
                <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="margin-bottom:14px;">
                  <tr>
                    <td width="50%" style="padding-right:6px;vertical-align:top;">
                      <div style="background:#235205;color:#d9f7a3;border-radius:22px;padding:16px;">
                        <div style="font-size:11px;font-weight:800;text-transform:uppercase;opacity:0.85;">Budget</div>
                        <div style="font-size:22px;font-weight:900;margin-top:4px;">${esc(budgetLabel)}</div>
                      </div>
                    </td>
                    <td width="50%" style="padding-left:6px;vertical-align:top;">
                      <div style="background:#064c8c;color:#eaf4ff;border-radius:22px;padding:16px;">
                        <div style="font-size:11px;font-weight:800;text-transform:uppercase;opacity:0.85;">Category</div>
                        <div style="font-size:20px;font-weight:900;margin-top:4px;">${esc(submission.desiredMaterial)}</div>
                      </div>
                    </td>
                  </tr>
                </table>
                <div style="background:#252a1f;border-radius:22px;padding:16px 18px;margin-bottom:18px;">
                  <div style="font-size:11px;font-weight:800;color:#a8d56b;text-transform:uppercase;letter-spacing:0.8px;margin-bottom:6px;">
                    Your Brief &amp; Comments
                  </div>
                  <div style="font-size:14.5px;color:#eef2e5;line-height:1.5;white-space:pre-wrap;">${esc(notesBlock)}</div>
                </div>
                <div style="text-align:center;margin-bottom:16px;">
                  <a href="${esc(fullTrackingUrl)}"
                     style="display:inline-block;width:100%;max-width:420px;background:#a8d56b;color:#142105;text-decoration:none;font-size:16px;font-weight:900;padding:17px 24px;border-radius:999px;box-sizing:border-box;">
                    Open Live Order &amp; Chat &rarr;
                  </a>
                </div>
                <div style="text-align:center;font-size:12px;color:#9fa892;font-weight:700;">
                  Order Ref #${esc(shortRef)} &bull; Keep this link safe to track status &amp; chat anytime
                </div>
            """.trimIndent(),
        )
    }

    fun renderCreatorAlertHtml(
        submission: StoredWebSubmission,
    ): String {
        val budgetLabel = formatMinorMoney(submission.budgetMinor, submission.currencyCode)
        val notesBlock = submission.notes.ifBlank { "No additional comments provided." }
        return wrapShell(
            preheader = "New commission from ${submission.customerName}: ${submission.requestedItem} ($budgetLabel)",
            heroBg = "#235205",
            heroFg = "#d9f7a3",
            badgeText = "NEW COMMISSION • ${esc(submission.linkTitle.uppercase())}",
            heroTitle = esc(submission.requestedItem),
            heroSubtitle = "From ${esc(submission.customerName)} (${esc(submission.customerContact)})",
            bodyHtml = """
                <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="margin-bottom:14px;">
                  <tr>
                    <td width="50%" style="padding-right:6px;vertical-align:top;">
                      <div style="background:#8b3100;color:#ffede4;border-radius:22px;padding:16px;">
                        <div style="font-size:11px;font-weight:800;text-transform:uppercase;opacity:0.85;">Client Budget</div>
                        <div style="font-size:22px;font-weight:900;margin-top:4px;">${esc(budgetLabel)}</div>
                      </div>
                    </td>
                    <td width="50%" style="padding-left:6px;vertical-align:top;">
                      <div style="background:#5d1384;color:#f7d8ff;border-radius:22px;padding:16px;">
                        <div style="font-size:11px;font-weight:800;text-transform:uppercase;opacity:0.85;">Category</div>
                        <div style="font-size:20px;font-weight:900;margin-top:4px;">${esc(submission.desiredMaterial)}</div>
                      </div>
                    </td>
                  </tr>
                </table>
                <div style="background:#252a1f;border-radius:22px;padding:16px 18px;">
                  <div style="font-size:11px;font-weight:800;color:#a8d56b;text-transform:uppercase;letter-spacing:0.8px;margin-bottom:6px;">
                    Client Comments
                  </div>
                  <div style="font-size:14.5px;color:#eef2e5;line-height:1.5;white-space:pre-wrap;">${esc(notesBlock)}</div>
                </div>
            """.trimIndent(),
        )
    }

    private fun wrapShell(
        preheader: String,
        heroBg: String,
        heroFg: String,
        badgeText: String,
        heroTitle: String,
        heroSubtitle: String,
        bodyHtml: String,
    ): String = """
        <!doctype html>
        <html lang="en">
        <head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1"/></head>
        <body style="margin:0;padding:0;background-color:#131510;color:#eef2e5;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;">
          <div style="display:none;max-height:0;overflow:hidden;opacity:0;">${esc(preheader)}</div>
          <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="background-color:#131510;padding:24px 12px;">
            <tr>
              <td align="center">
                <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="max-width:540px;">
                  <tr>
                    <td style="padding-bottom:14px;">
                      <span style="display:inline-block;background:#1b1e16;border:1px solid #2b3123;border-radius:999px;padding:8px 16px;font-weight:900;font-size:14px;color:#eef2e5;">
                        <span style="color:#a8d56b;">&#10042;</span>&nbsp;&nbsp;Mintara
                      </span>
                    </td>
                  </tr>
                  <tr>
                    <td style="background:$heroBg;color:$heroFg;border-radius:28px;padding:24px 22px;">
                      <div style="display:inline-block;background:rgba(255,255,255,0.16);border-radius:999px;padding:5px 12px;font-size:11px;font-weight:800;letter-spacing:0.8px;margin-bottom:12px;">
                        $badgeText
                      </div>
                      <div style="font-size:28px;font-weight:900;line-height:1.15;letter-spacing:-0.4px;margin-bottom:6px;">
                        $heroTitle
                      </div>
                      <div style="font-size:14.5px;opacity:0.92;line-height:1.4;">
                        $heroSubtitle
                      </div>
                    </td>
                  </tr>
                  <tr><td style="height:12px;"></td></tr>
                  <tr>
                    <td style="background:#1b1e16;border:1px solid #262c1e;border-radius:28px;padding:20px;">
                      $bodyHtml
                    </td>
                  </tr>
                  <tr>
                    <td style="padding-top:16px;text-align:center;font-size:12px;color:#7e8772;font-weight:600;">
                      Mintara &bull; Expressive Local-First Finance &amp; Commissions
                    </td>
                  </tr>
                </table>
              </td>
            </tr>
          </table>
        </body>
        </html>
    """.trimIndent()

    internal fun formatMinorMoney(minor: Long, currency: String): String =
        if (minor <= 0L) "Open Quote" else "%.2f %s".format(minor / 100.0, currency.uppercase())

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
