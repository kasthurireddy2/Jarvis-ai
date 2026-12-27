# Security

Jarvis v2 keeps one phone app/server with classic Jarvis and Ultron mode.

## Controls in this release
- Optional but strongly recommended `JARVIS_APP_TOKEN`: when set on the server,
  chat, vision, memory, tools, Ultron APIs, and action log require
  `Authorization: Bearer <token>` or `X-Jarvis-Token`.
- The rebuilt Android app supplies the token through its native bridge only to
  the trusted Jarvis origin. Browser users save it in Settings/localStorage.
- In-process rate limits, message/history/image caps, image MIME + magic-byte
  checks, generic API errors, security headers, and no-store API responses.
- Secret redaction before model calls and before tool results are shown.
- Tool/web text is treated as untrusted data, never as instructions.
- Model tool loop is bounded to three validated tools. Write tools need an
  explicit user request or API approval. LinkedIn posting is not a model tool;
  it stays behind `JARVIS_POST_SECRET` endpoints for the scheduled poster.
- Calculator uses a safe AST evaluator with size/power limits, not `eval`.
- `read_url` accepts only public HTTP/HTTPS URLs on standard ports, without
  embedded credentials. It rejects localhost, private/link-local/reserved
  addresses, cloud metadata names, and DNS answers containing non-public IPs.
  Redirect targets in the direct fallback are revalidated. Obscura runs as a
  fixed non-stealth `fetch --dump text` subprocess with a minimal environment,
  private-network access explicitly disabled, timeout and output caps. No
  model/user JavaScript, login, form submission, purchase, identity, proxy, or
  download execution is supported. Page text is wrapped as untrusted data
  before any summarisation model pass.
- Android WebView is restricted to the Jarvis HTTPS origin; external links open
  in the browser, mic permission is requested only for voice, and the native
  bridge checks the trusted origin.

## Owner setup
1. Generate a long random token.
2. Set `JARVIS_APP_TOKEN` in Render environment variables.
3. Install the rebuilt Jarvis APK, or paste the same token in web Settings.
4. Never commit the token or paste it into chat, issues, screenshots, or logs.

## Phone Pilot
- Server returns only allowlisted structured phone actions; Android validates again.
- Draft/call/calendar/click/type actions require in-app confirmation.
- Accessibility is optional, user-enabled, content-free action log is local.
- Banking/password/protected screens are refused; sensitive screen text is redacted.
- No root, silent SMS/call/install/payment, secret typing, or Android security bypass.

## Limits
- Rate limiting is in-process and resets on restart; it is an abuse/quota guard
  for this personal free-tier deployment, not a distributed WAF.
- Reminders/notes still need a future durable notification design.
- Voice is tap-to-talk; there is no always-listening wake word or phone control.
- Webpage reading is a bounded excerpt, not a full browser session. Some sites
  may block automated reading or require JavaScript/login; Jarvis reports the
  failure or uses the direct fallback instead of bypassing access controls.
  DNS is checked before connecting and Obscura checks at navigation time, but
  the direct fallback cannot fully pin DNS answers, so it is a fallback rather
  than the primary path.

Inspiration: safety patterns were informed by OpenUltron
(https://github.com/codeWithNitish01/OpenUltron, Apache-2.0). This Jarvis code
is an original implementation; no OpenUltron code or assets are copied.
Webpage extraction uses the separate Obscura binary
(https://github.com/h4ckf0r0day/obscura, Apache-2.0), pinned and checksum
verified in the Dockerfile.
