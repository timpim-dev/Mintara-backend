package app.mintara.backend

internal object PublicPortalPagesHtml {
    private fun shell(
        title: String,
        badge: String,
        subtitle: String,
        activePath: String,
        bodyHtml: String,
    ): String = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover"/>
<title>$title — Mintara</title>
<style>
  :root{
    --bg:#12140e;--surf:#1b1e16;--surf2:#24281e;--txt:#eef2e5;--mut:#9fa892;
    --lime:#a8d56b;--lime-bg:#235205;--lime-fg:#d9f7a3;
    --blue-bg:#064c8c;--blue-fg:#eaf4ff;--rust-bg:#8b3100;--rust-fg:#ffede4;
    --plum-bg:#5d1384;--plum-fg:#f7d8ff;--err:#ffb4ab;--rad:26px;
  }
  *{box-sizing:border-box}
  body{margin:0;background:var(--bg);color:var(--txt);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;line-height:1.6;-webkit-font-smoothing:antialiased;overflow-x:hidden}
  .ambient{position:fixed;inset:0;pointer-events:none;z-index:0;overflow:hidden}
  .blob{position:absolute;border-radius:42% 58% 49% 51%/46% 42% 58% 54%;background:var(--lime);opacity:.045;animation:spin 68s linear infinite}
  .b1{width:380px;height:380px;top:-110px;right:-90px}
  .b2{width:300px;height:300px;bottom:-80px;left:-80px;background:#74b9ff;opacity:.035;animation-duration:90s;animation-direction:reverse}
  @keyframes spin{from{transform:rotate(0)}to{transform:rotate(360deg)}}
  .wrap{position:relative;z-index:1;max-width:860px;margin:0 auto;padding:20px 16px 56px}
  .header{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:12px;margin-bottom:18px}
  .brand{display:inline-flex;align-items:center;gap:10px;background:var(--surf);padding:9px 18px;border-radius:999px;font-weight:900;font-size:16px;text-decoration:none;color:var(--txt)}
  .dot{width:12px;height:12px;border-radius:50%;background:var(--lime)}
  .nav{display:flex;flex-wrap:wrap;gap:8px}
  .nav a{padding:8px 14px;border-radius:999px;background:var(--surf);color:var(--mut);text-decoration:none;font-size:13px;font-weight:700;min-height:36px;display:inline-flex;align-items:center}
  .nav a.active{background:var(--lime-bg);color:var(--lime-fg)}
  .hero{background:var(--lime-bg);color:var(--lime-fg);border-radius:var(--rad);padding:24px 22px;margin-bottom:16px}
  .badge{display:inline-block;padding:4px 11px;border-radius:999px;background:rgba(0,0,0,.22);font-size:11.5px;font-weight:800;letter-spacing:.4px;text-transform:uppercase;margin-bottom:10px}
  .hero h1{margin:0;font-size:clamp(26px,5vw,36px);font-weight:900;letter-spacing:-.5px;line-height:1.15}
  .hero p{margin:8px 0 0;opacity:.9;font-size:15px}
  .card{background:var(--surf);border-radius:var(--rad);padding:22px;margin-bottom:14px}
  .card h2{margin:0 0 10px;font-size:19px;font-weight:800;color:var(--lime-fg)}
  .card h3{margin:16px 0 6px;font-size:15px;font-weight:800;color:var(--txt)}
  .card p,.card li{color:#d5dac9;font-size:14.5px;margin:6px 0}
  .card ul{padding-left:20px;margin:8px 0}
  .bento-row{display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:12px;margin-bottom:14px}
  .bento{border-radius:22px;padding:16px 18px}
  .bento b{display:block;font-size:15px;margin-bottom:4px}
  .bento span{font-size:13px;opacity:.9}
  .blue{background:var(--blue-bg);color:var(--blue-fg)}.plum{background:var(--plum-bg);color:var(--plum-fg)}.rust{background:var(--rust-bg);color:var(--rust-fg)}
  .toc{display:flex;flex-wrap:wrap;gap:8px;margin-top:12px}
  .toc a{padding:6px 12px;border-radius:999px;background:var(--surf2);color:var(--lime);text-decoration:none;font-size:12.5px;font-weight:700}
  table{width:100%;border-collapse:collapse;margin-top:10px;font-size:13.5px}
  th,td{text-align:left;padding:10px 8px;border-bottom:1px solid #2a3022;vertical-align:top}
  th{color:var(--lime-fg);font-weight:800}
  label{display:block;font-size:12.5px;color:var(--mut);font-weight:700;margin:12px 0 6px}
  input,textarea,select{width:100%;min-height:46px;padding:11px 14px;border-radius:14px;border:1.5px solid #353b2c;background:var(--surf2);color:var(--txt);font:inherit;font-size:15px;outline:none}
  input:focus,textarea:focus,select:focus{border-color:var(--lime)}
  textarea{min-height:110px;resize:vertical}
  button{margin-top:16px;width:100%;min-height:48px;padding:12px 20px;border:0;border-radius:999px;background:var(--lime);color:#142105;font:inherit;font-weight:900;font-size:15px;cursor:pointer}
  button.danger{background:#ffb4ab;color:#5c110d}
  .msg{margin-top:12px;font-size:14px;font-weight:700;color:var(--lime-fg)}
  .err{color:var(--err)}
  .footer{text-align:center;color:var(--mut);font-size:12.5px;margin-top:26px}
  a.inline{color:var(--lime);font-weight:700;text-decoration:none}
  @media(max-width:520px){.card{padding:18px 16px}.hero{padding:20px 18px}}
</style>
</head>
<body>
<div class="ambient"><div class="blob b1"></div><div class="blob b2"></div></div>
<div class="wrap">
  <header class="header">
    <a class="brand" href="/privacy"><span class="dot"></span>Mintara</a>
    <nav class="nav">
      <a href="/privacy" class="${if (activePath == "/privacy") "active" else ""}">Privacy Policy</a>
      <a href="/account/recover" class="${if (activePath == "/account/recover") "active" else ""}">Recover</a>
      <a href="/account/delete" class="${if (activePath == "/account/delete") "active" else ""}">Delete Account</a>
      <a href="/support" class="${if (activePath == "/support") "active" else ""}">Support</a>
    </nav>
  </header>
  <section class="hero">
    <div class="badge">$badge</div>
    <h1>$title</h1>
    <p>$subtitle</p>
  </section>
  $bodyHtml
  <div class="footer">Mintara • Developed by 7_starred_wix • Privacy-first local finance &amp; commissions</div>
</div>
</body>
</html>
    """.trimIndent()

    fun renderPrivacyPolicy(): String = shell(
        title = "Mintara Privacy Policy",
        badge = "Effective December 22, 2026",
        subtitle = "Accurate technical disclosure of what Mintara stores locally, encrypts " +
            "client-side, processes on the server, and shares with infrastructure providers.",
        activePath = "/privacy",
        bodyHtml = """
<div class="bento-row">
  <div class="bento blue"><b>Local-First Ledger</b><span>Accounts, transactions, budgets, 3D prints, trades, and debts stay on your device by default.</span></div>
  <div class="bento plum"><b>Zero Ad SDKs</b><span>No advertising SDKs, no behavioral profiling, and no data brokers.</span></div>
  <div class="bento rust"><b>Opt-In Crash Reports</b><span>Anonymous crash telemetry is OFF by default and only active if you opt in.</span></div>
</div>

<div class="card">
  <h2>Quick Navigation</h2>
  <div class="toc">
    <a href="#s1">1. Overview</a>
    <a href="#s2">2. Information Processed</a>
    <a href="#s3">3. Encryption Model</a>
    <a href="#s4">4. Third Parties &amp; IP Addresses</a>
    <a href="#s5">5. Retention, Export &amp; Deletion</a>
    <a href="#s6">6. EU / UK Rights &amp; Contact</a>
  </div>
</div>

<div class="card" id="s1">
  <h2>1. Overview &amp; Scope</h2>
  <p>Mintara is a local-first personal finance, 3D print costing, trade evaluation, and commission management app developed by <strong>7_starred_wix</strong>.</p>
  <p>By default, Mintara operates <strong>100% offline on your device</strong>. Creating a Mintara Cloud or self-hosted account is optional. This policy describes exactly what data is processed when you use optional cloud features, public commission links, or opt-in crash reports.</p>
</div>

<div class="card" id="s2">
  <h2>2. Information We Process</h2>
  <table>
    <thead><tr><th>Category</th><th>When Collected</th><th>What Is Stored &amp; How</th></tr></thead>
    <tbody>
      <tr><td><strong>Workspace Cloud Backup (E2EE)</strong></td><td>Only if signed in</td><td>Your workspace snapshot (accounts, ledger, budgets, 3D prints, trades, debts, commissions) is encrypted <strong>client-side</strong> using a key derived from your account email and password via <code>PBKDF2-HMAC-SHA256</code> (100,000 iterations) + <code>AES-256-CBC</code> + <code>HMAC-SHA256</code> (<code>e2ee-v1</code>; legacy <code>e2ee-v2</code> passphrases remain readable). The server stores only ciphertext and hashes your login password with <code>PBKDF2-HMAC-SHA256</code> (120,000 iterations).</td></tr>
      <tr><td><strong>Optional Cloud Account</strong></td><td>Only if you register/sign in</td><td>Email address, salted <code>PBKDF2-HMAC-SHA256</code> password hash (120,000 iterations), plan tier, coarse region, storage usage counter, and 2FA preference. No phone number or physical address is required.</td></tr>
      <tr><td><strong>Commissions, Public Links &amp; Chat</strong></td><td>Only when you publish a link or chat</td><td>Link title/categories, client name &amp; email, order notes, budget, and web chat messages. <strong>Not client-side E2EE</strong> (the server must render public pages and relay web chat); encrypted at rest on the server with <code>AES-256-GCM</code>.</td></tr>
      <tr><td><strong>Uploaded Reference Files</strong></td><td>Only on links with uploads enabled</td><td>Magic-byte and structural validation (PNG, JPEG, PDF, STL, bounded 3MF, OBJ) plus ClamAV scanning when configured. If scanning is unavailable, uploads are rejected by default (HTTP 503) or held quarantined without download access. Stored encrypted at rest (<code>AES-256-GCM</code>) outside webroot and auto-deleted after 30 days.</td></tr>
      <tr><td><strong>Anonymous Crash Reports</strong></td><td><strong>OFF by default</strong> (opt-in only)</td><td>App version, platform, redacted exception class &amp; app code frame, and your chosen coarse continent (e.g., EU, NA). No email, account ID, GPS, or financial data is included in the payload.</td></tr>
      <tr><td><strong>Support Requests</strong></td><td>Only if you submit <a class="inline" href="/support">/support</a></td><td>Contact email, subject, message, and optional continent so the developer can respond.</td></tr>
    </tbody>
  </table>
  <p><strong>Never collected:</strong> Precise GPS location, contacts, call logs, SMS, advertising IDs, or browsing history.</p>
</div>

<div class="card" id="s3">
  <h2>3. Encryption &amp; Recovery Limitations</h2>
  <ul>
    <li><strong>In transit:</strong> Android enforces HTTPS-only networking (<code>cleartextTrafficPermitted="false"</code>).</li>
    <li><strong>Client-side E2EE vs. server-side encryption at rest:</strong> Only your workspace backup (<code>/api/v1/sync/encrypted-backup</code>) is encrypted client-side with a key derived from your login password (and stored in your device Keystore/Keychain). Account metadata, public commission links, client submissions, web chat, uploaded files, and support tickets are encrypted at rest on the server (<code>AES-256-GCM</code>) in PostgreSQL / encrypted storage.</li>
    <li><strong>Password recovery limitation:</strong> Resetting a forgotten login password via <a class="inline" href="/account/recover">/account/recover</a> uses a 6-digit email OTP (10-minute expiry, 5-attempt lockout) and revokes all active sessions. Because your backup key is derived from your password and never stored on the server, <strong>resetting a forgotten password cannot decrypt prior cloud backups</strong>; signing in with your new password starts fresh backups under the new key.</li>
    <li><strong>On-device security:</strong> Session tokens and your derived backup key are stored in Android Keystore / iOS Keychain and wiped on sign-out or account deletion. Android cloud backup and device transfer exclude local databases and files.</li>
  </ul>
</div>

<div class="card" id="s4">
  <h2>4. Infrastructure, IP Addresses &amp; Third-Party Processors</h2>
  <ul>
    <li><strong>IP address processing:</strong> Mintara does not store IP addresses in user profiles, crash report records, or the database, and does not enable HTTP access logging in the application server. However, the server processes client IP addresses ephemerally in RAM for sliding-window rate limiting (entries are automatically evicted after the rate-limit window expires). In addition, reverse proxies and <strong>Cloudflare</strong> (which fronts <code>cloud-minitra.felixx.dev</code>) process client IP addresses and request metadata at the transport layer.</li>
    <li><strong>Email / SMTP provider:</strong> Account 2FA codes, password recovery OTPs, commission tracking links, and support notifications are delivered through the server's configured SMTP provider.</li>
    <li><strong>AI Trade Price Estimation (Pro / Self-Hosted, opt-in action):</strong> When you explicitly request an AI price estimate in Trade tools on a server configured with an AI key, only the item title, condition, and currency are sent to <strong>Google Gemini</strong> (<code>generativelanguage.googleapis.com</code>) or <strong>OpenAI</strong> (<code>api.openai.com</code>).</li>
    <li><strong>Manual GitHub update checks:</strong> Only when you tap <em>Check for Updates</em> in About does the app contact <strong>GitHub</strong> (<code>api.github.com</code>), which receives your IP address and <code>Mintara/&lt;version&gt;</code> User-Agent.</li>
  </ul>
</div>

<div class="card" id="s5">
  <h2>5. Data Retention, Export &amp; Account Deletion</h2>
  <ul>
    <li><strong>Automatic retention cleanup:</strong> Session tokens expire after <strong>24 hours</strong>; expired/revoked public links are purged <strong>30 days</strong> after expiry/revocation; completed/cancelled web submissions and chat are purged after <strong>90 days</strong>; uploaded quarantine files are auto-deleted after <strong>30 days</strong>; resolved support tickets are purged after <strong>30 days</strong> (open after <strong>90 days</strong>); anonymous crash reports are purged after <strong>30 days</strong>.</li>
    <li><strong>Data export (JSON file):</strong> Export all local offline workspace data anytime in <em>Settings → Privacy &amp; Data → Export Local Data (JSON)</em>, or export all server-side account data (including your encrypted backup envelope, links, submissions, chat, uploads metadata, and support tickets, excluding password/token hashes) via <em>Settings → Edit Account → Export Account Data (JSON File)</em> or <code>GET /api/v1/auth/export</code>.</li>
    <li><strong>Account deletion:</strong> Delete your cloud account in-app (<em>Settings → Delete Account</em>) or on the web (<a class="inline" href="/account/delete">/account/delete</a>). Deletion immediately removes your account, active tokens, pending 2FA challenges, public links, submissions, web chat, uploaded quarantine files, encrypted cloud backup, and matching support tickets from live storage. Note that emails already delivered to inboxes and operator-managed offline PostgreSQL backup snapshots (until rotated) are outside live deletion.</li>
  </ul>
</div>

<div class="card" id="s6">
  <h2>6. EU / UK Privacy Rights &amp; Contact</h2>
  <p>Under GDPR and equivalent laws, you have the right to access, rectify, export, restrict, or erase your personal data and withdraw opt-in consent for crash reporting at any time. Mintara is not directed to children under 13 (or local digital consent age).</p>
  <p>Contact the developer (<strong>7_starred_wix</strong>) via the <a class="inline" href="/support">Mintara Support Portal</a>.</p>
</div>
        """.trimIndent(),
    )

    fun renderAccountDelete(): String = shell(
        title = "Delete Your Mintara Account",
        badge = "Permanent Cloud Erasure",
        subtitle = "Remove your Mintara Cloud account, request links, commission submissions, and chat history without needing the app.",
        activePath = "/account/delete",
        bodyHtml = """
<div class="card">
  <h2>Verify &amp; Permanently Delete</h2>
  <p>Local offline ledger data stored on your phone is unaffected. Server-side cloud data will be permanently erased immediately.</p>
  <label for="e">Account Email</label><input id="e" type="email" autocomplete="email" placeholder="you@example.com"/>
  <label for="p">Password</label><input id="p" type="password" autocomplete="current-password" placeholder="Your password"/>
  <button class="danger" onclick="del()">Delete Account Permanently</button>
  <div class="msg" id="m"></div>
</div>
<script>
async function del(){
  m.className='msg'; m.textContent='Deleting...';
  const r=await fetch('/api/v1/public/account/delete',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({email:e.value,password:p.value})});
  const d=await r.json().catch(()=>({}));
  if(!r.ok) m.className='msg err';
  m.textContent=d.message||d.error||('HTTP '+r.status);
}
</script>
        """.trimIndent(),
    )

    fun renderAccountRecover(): String = shell(
        title = "Recover Your Account",
        badge = "Email OTP Verification",
        subtitle = "Request a 6-digit verification code to securely reset your Mintara Cloud password.",
        activePath = "/account/recover",
        bodyHtml = """
<div class="card">
  <h2>Step 1 — Request Recovery Code</h2>
  <label for="e">Account Email</label><input id="e" type="email" autocomplete="email" placeholder="you@example.com"/>
  <button onclick="reqCode()">Send Recovery Code</button>
  <div id="step2" style="display:none;margin-top:18px;padding-top:16px;border-top:1px solid #2c3324">
    <h2>Step 2 — Verify Code &amp; Set New Password</h2>
    <p style="color:#ffd8a8"><strong>Important E2EE Notice:</strong> Resetting your login password revokes all active sessions. Your encrypted cloud backup uses your separate client-only <strong>E2EE Sync Passphrase</strong>, which the server cannot recover. If you use a legacy backup encrypted with your old password, resetting your password will make that old backup undecryptable unless you remember the previous password.</p>
    <label for="c">6-Digit Email Code</label><input id="c" inputmode="numeric" placeholder="123456"/>
    <label for="np">New Password (8+ characters)</label><input id="np" type="password" autocomplete="new-password"/>
    <label style="display:flex;align-items:center;gap:10px;margin-top:12px;color:#eef2e5"><input id="ack" type="checkbox" style="width:20px;min-height:20px"/> I understand the server cannot recover a forgotten E2EE Sync Passphrase.</label>
    <button onclick="confirmRec()">Reset Password</button>
  </div>
  <div class="msg" id="m"></div>
</div>
<script>
let cid='';
async function reqCode(){
  m.className='msg'; m.textContent='Sending code...';
  const r=await fetch('/api/v1/auth/recover/request',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({email:e.value})});
  const d=await r.json().catch(()=>({}));
  if(d.challengeId){cid=d.challengeId;step2.style.display='block';m.textContent=d.message||'If that account exists, a code was sent to your email.';}
  else{if(!r.ok)m.className='msg err';m.textContent=d.message||d.error||('HTTP '+r.status);}
}
async function confirmRec(){
  if(!ack.checked){m.className='msg err';m.textContent='Please confirm the E2EE recovery notice first.';return;}
  m.className='msg';
  const r=await fetch('/api/v1/auth/recover/confirm',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({challengeId:cid,code:c.value,newPassword:np.value})});
  const d=await r.json().catch(()=>({}));
  if(!r.ok)m.className='msg err';
  m.textContent=d.message||d.error||('HTTP '+r.status);
}
</script>
        """.trimIndent(),
    )

    fun renderSupport(): String = shell(
        title = "Mintara Support",
        badge = "Direct Developer Contact",
        subtitle = "Reach 7_starred_wix for account assistance, privacy inquiries, or bug reports.",
        activePath = "/support",
        bodyHtml = """
<div class="card">
  <h2>Submit a Support Request</h2>
  <label for="e">Your Email</label><input id="e" type="email" autocomplete="email" placeholder="you@example.com"/>
  <label for="s">Subject</label><input id="s" placeholder="Account recovery / Privacy request / Bug report"/>
  <label for="cont">Continent (Optional)</label>
  <select id="cont">
    <option value="UNSPECIFIED">Prefer not to say</option>
    <option value="EU">Europe</option><option value="NA">North America</option>
    <option value="SA">South America</option><option value="AS">Asia</option>
    <option value="AF">Africa</option><option value="OC">Oceania</option>
  </select>
  <label for="msg">Message</label><textarea id="msg" placeholder="Describe how we can help..."></textarea>
  <button onclick="sendSup()">Send Support Request</button>
  <div class="msg" id="m"></div>
</div>
<script>
async function sendSup(){
  m.className='msg'; m.textContent='Sending...';
  const r=await fetch('/api/v1/public/support',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({email:e.value,subject:s.value,continent:cont.value,message:msg.value})});
  const d=await r.json().catch(()=>({}));
  if(!r.ok)m.className='msg err';
  m.textContent=r.ok?('Ticket #'+d.id+' received! We will reply to '+e.value+'.'):(d.error||('HTTP '+r.status));
}
</script>
        """.trimIndent(),
    )
}
