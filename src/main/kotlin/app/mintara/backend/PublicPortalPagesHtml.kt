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
        badge = "Effective December 21, 2026",
        subtitle = "How Mintara handles your information, keeps financial data local, and puts you in complete control.",
        activePath = "/privacy",
        bodyHtml = """
<div class="bento-row">
  <div class="bento blue"><b>Local-First Ledger</b><span>Accounts, transactions, budgets, 3D prints, trades, and debts stay on your device.</span></div>
  <div class="bento plum"><b>Zero Ads &amp; Trackers</b><span>No ad SDKs, no behavioral profiling, and no data brokers.</span></div>
  <div class="bento rust"><b>Opt-In Telemetry Only</b><span>Anonymous crash reports are strictly OFF by default.</span></div>
</div>

<div class="card">
  <h2>Quick Navigation</h2>
  <div class="toc">
    <a href="#s1">1. Overview</a>
    <a href="#s2">2. Information We Collect</a>
    <a href="#s3">3. How We Use Data</a>
    <a href="#s4">4. Privacy Controls &amp; Deletion</a>
    <a href="#s5">5. Security &amp; Retention</a>
    <a href="#s6">6. EU / UK &amp; Regional Rights</a>
    <a href="#s7">7. Contact Us</a>
  </div>
</div>

<div class="card" id="s1">
  <h2>1. Overview &amp; Scope</h2>
  <p>Mintara ("we", "our", or "the app") is a privacy-first personal finance, 3D print costing, trade evaluation, and commission management application created by <strong>7_starred_wix</strong>.</p>
  <p>By default, Mintara operates <strong>100% offline on your device</strong>. You do not need an account to track your accounts, budgets, recurring schedules, 3D prints, trade estimates, or owed balances. This Privacy Policy explains what limited information is processed if you choose to connect to Mintara Cloud or a self-hosted Mintara backend, or if you opt into anonymous crash reporting.</p>
</div>

<div class="card" id="s2">
  <h2>2. Information We Collect</h2>
  <table>
    <thead><tr><th>Category</th><th>When Collected</th><th>What Is Stored</th></tr></thead>
    <tbody>
      <tr><td><strong>Local &amp; E2EE Cloud Backup</strong></td><td>Offline or signed in</td><td>Stored locally in SQLite. If you sign in, your workspace (accounts, ledger, budgets, 3D prints, trades, debts, commissions) is encrypted <strong>client-side</strong> with AES-256-CBC + HMAC-SHA256 before upload — zero-knowledge to the server.</td></tr>
      <tr><td><strong>Optional Cloud Account</strong></td><td>Only if you register/sign in</td><td>Email address, salted PBKDF2-HMAC-SHA256 password hash, plan tier, and your 2FA preference.</td></tr>
      <tr><td><strong>Commissions &amp; Public Links</strong></td><td>Only when you publish a link</td><td>Link title/categories, client-submitted order details, chat messages, and uploaded reference files (magic-byte validated &amp; quarantined).</td></tr>
      <tr><td><strong>Anonymous Crash Reports</strong></td><td><strong>Off by default</strong> (opt-in only)</td><td>App version, platform, redacted error summary, and your selected <strong>coarse continent</strong> (e.g. EU, NA). No GPS, no IP, no email, no ledger data.</td></tr>
      <tr><td><strong>Support Requests</strong></td><td>Only if you submit <a class="inline" href="/support">/support</a></td><td>Your contact email, subject, message, and optional continent so we can respond.</td></tr>
    </tbody>
  </table>
  <p><strong>What we never collect:</strong> Mintara does not collect precise GPS location, contacts, call logs, SMS, advertising IDs, or browsing history.</p>
</div>

<div class="card" id="s3">
  <h2>3. Why &amp; How We Process Information</h2>
  <ul>
    <li><strong>Deliver requested cloud features:</strong> Authenticate your optional cloud session, send 2FA verification codes, host public commission request links, and deliver live commission chat messages.</li>
    <li><strong>Protect against abuse &amp; fraud:</strong> Enforce rate limits, verify upload file signatures, and validate webhook/session HMAC signatures.</li>
    <li><strong>Improve stability (opt-in only):</strong> If you explicitly enable Anonymous Crash Reports in Settings or Onboarding, we process redacted crash summaries and coarse continent counts to fix bugs.</li>
    <li><strong>Respond to support &amp; privacy requests:</strong> Handle account recovery, deletion, and support tickets submitted by you.</li>
  </ul>
</div>

<div class="card" id="s4">
  <h2>4. Your Privacy Controls, Export &amp; Account Deletion</h2>
  <p>You can manage, export, recover, or permanently delete your data at any time:</p>
  <ul>
    <li><strong>Toggle Telemetry:</strong> Disable or enable Anonymous Crash Reports anytime in <em>Settings → Anonymous Crash Reports</em> (off by default).</li>
    <li><strong>Export Your Cloud Data:</strong> In the app under <em>Settings → Edit Account → Export Account Data (JSON)</em>, or via <code>GET /api/v1/auth/export</code>.</li>
    <li><strong>Recover Your Account:</strong> Reset a forgotten password via email verification at <a class="inline" href="/account/recover">/account/recover</a>.</li>
    <li><strong>Delete Your Account (In-App):</strong> Go to <em>Settings → Delete Account</em> to permanently delete your server profile, request links, submissions, and chat history.</li>
    <li><strong>Delete Your Account (Web):</strong> Even without the app installed, you can permanently delete your cloud account at <a class="inline" href="/account/delete">/account/delete</a>.</li>
  </ul>
</div>

<div class="card" id="s5">
  <h2>5. Security Measures &amp; Data Retention</h2>
  <ul>
    <li><strong>Encryption in transit:</strong> Android enforces HTTPS-only networking (<code>cleartextTrafficPermitted="false"</code>).</li>
    <li><strong>Credential protection:</strong> Passwords are hashed using <code>PBKDF2WithHmacSHA256</code> with per-user random salts and verified with constant-time comparisons.</li>
    <li><strong>On-device protection:</strong> Cloud session tokens are stored in Android Keystore / platform secure storage, and device backups/transfers exclude local databases and files.</li>
    <li><strong>Client-side E2EE Backup:</strong> Workspace backups are encrypted on your device using a key derived from your credentials (<code>PBKDF2WithHmacSHA256</code>, 100,000 iterations) + <code>AES-256-CBC</code> + <code>HMAC-SHA256</code>. The server stores only ciphertext and cannot read your financial data.</li>
    <li><strong>Retention:</strong> Cloud account data is retained until you delete your account. Upon deletion, your account, tokens, request links, submissions, and chat messages are removed immediately.</li>
  </ul>
</div>

<div class="card" id="s6">
  <h2>6. European (EEA / UK) &amp; Regional Privacy Rights</h2>
  <p>If EU/UK GDPR or similar regional privacy laws apply to you, you have the right to access, rectify, export (data portability), restrict, or erase your personal data, and to withdraw consent for optional diagnostics at any time. Mintara processes optional cloud account data strictly to perform the service you requested, and processes anonymous crash telemetry strictly on the basis of your explicit opt-in consent.</p>
</div>

<div class="card" id="s7">
  <h2>7. Children's Privacy &amp; Contact</h2>
  <p>Mintara is not directed to children under 13 (or the minimum digital consent age in your jurisdiction), and we do not knowingly collect personal data from children.</p>
  <p>For privacy questions, data requests, or security reports, contact the developer (<strong>7_starred_wix</strong>) anytime via the <a class="inline" href="/support">Mintara Support Portal</a>.</p>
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
    <label for="c">6-Digit Email Code</label><input id="c" inputmode="numeric" placeholder="123456"/>
    <label for="np">New Password (8+ characters)</label><input id="np" type="password" autocomplete="new-password"/>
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
  if(d.challengeId){cid=d.challengeId;step2.style.display='block';m.textContent=d.message||'Code sent to your email.';}
  else{if(!r.ok)m.className='msg err';m.textContent=d.message||d.error||('HTTP '+r.status);}
}
async function confirmRec(){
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
