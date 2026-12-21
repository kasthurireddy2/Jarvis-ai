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

Inspiration: safety patterns were informed by OpenUltron
(https://github.com/codeWithNitish01/OpenUltron, Apache-2.0). This Jarvis code
is an original implementation; no OpenUltron code or assets are copied.
