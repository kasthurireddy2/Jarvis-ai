# JARVIS — Gemini-powered personal AI agent with Ultron mode

A Jarvis-style agent, like in Iron Man, built to run on the cloud from a GitHub repo. Open source under the MIT license — use it, fork it, make it yours.

**Brain:** Google Gemini (Astra-level: text, vision, voice, tools)
**What it does:**
- Chats in text, remembers you, your preferences and past work
- Sees images / screenshots and describes them (vision)
- Voice in your browser (speech-to-text) + spoken replies (text-to-speech)
- Tools: time, date, calculator, web search, public webpage reading, news, weather, jokes, translate, currency, notes, reminders. LinkedIn posting stays behind separate secret-guarded scheduled endpoints, not model tools.
- Webpage reading: give Jarvis one public URL, for example `Read https://example.com and tell me the main point`. The Docker image includes pinned non-stealth Obscura 0.2.9 for fixed text extraction, with a bounded direct-request fallback. It does not log in, submit forms, buy anything, execute downloads, use stealth fingerprinting, or read local/private network addresses.
- Permanent memory (Upstash Redis) — facts survive redeploys
- Ultron mode inside the same Jarvis app: red neural-orb HUD, voice-first tap-to-talk, classic Jarvis retained
- Conversation history, instant intents, bounded validated tools, approval for side effects
- App-token auth, rate limits, secret redaction, untrusted tool-data handling

## Memory — command words

Tell Jarvis anything with these, and he saves it to permanent memory
(Upstash Redis when configured, otherwise the local file):

- `remember this: my favourite colour is blue`
- `don't forget my sister's birthday is 12th December`
- `remember to call mom tomorrow` — saved as a reminder
- `remember my name is Kasthuri` — also works, saves "my name is Kasthuri"
- `forget my favourite colour` — removes matching saved facts
- `what do you remember?` — reads it all back

Every Gemini call has a 30s per-model timeout and a 2-minute overall
deadline, so a stalled model falls through to the next one instead of
leaving chat stuck on "thinking..." forever.

## Ultron mode and model core

Open `/ultron` or tap **ULTRON MODE** in the same Jarvis phone app. Ultron is a
calmer, direct persona and red orb HUD sharing Jarvis memory/tools. The model
core sends bounded conversation history, selects relevant memory, routes instant
commands before Gemini, redacts secrets, wraps tool/web output as untrusted data,
and runs at most three validated tools. Write tools need an explicit request or
approval. Gemini fallback models remain the free route; optional
`OPENROUTER_API_KEY` / `NVIDIA_API_KEY` hooks are used only if the owner sets them.

## Phone Pilot

The Android app can run structured, allowlisted phone actions returned by the
server: open apps by name, URLs, Maps, dialer, SMS/WhatsApp drafts, share sheet,
alarm/timer, flashlight, volume, brightness with Android permission, and Calendar
drafts. Optional Accessibility (**Jarvis Pilot**, enabled by the user in Android
Settings) can read redacted screen text, click by visible text, type into a focused
field, scroll, and use back/home/recents. Risky actions ask first; Stop Pilot is
available in UI and by saying/typing “stop pilot”. Pilot refuses banking/password
screens and never types passwords, OTPs, PINs, or codes. Overlay highlight/annotation, teach mode, foreground Pilot session with notification stop and 15 minute limit, interrupt-and-speak, and MediaProjection screen-capture permission route are included. Screen capture frames are in memory only and not stored by default. It does not silently send
SMS/WhatsApp, call, install apps, pay, or bypass Android security.

## LinkedIn posting

Scheduled LinkedIn posting uses secret-guarded endpoints, not chat/model tools. It needs `LINKEDIN_ACCESS_TOKEN` (OAuth
token with the `w_member_social` scope) in Render env vars; your profile ID
is fetched automatically. Getting the token means creating a LinkedIn
developer app — see the setup steps in the LinkedIn docs, or ask Muse and
he'll walk you through it. There is also a `POST /api/post-linkedin`
endpoint (guarded by `JARVIS_POST_SECRET`) for scheduled posting without
going through Gemini.

- `POST /api/post-linkedin-image` — same guard, body `{"text", "image_url",
  "alt_text" (optional), "secret"}`. The image is downloaded server-side
  from the public URL (max 8 MB), uploaded to LinkedIn, and attached to
  the post.
- `POST /api/delete-linkedin-post` — same guard, body `{"post", "secret"}`,
  where `post` is the post URN (`urn:li:share:...`) or a bare post id.

## 1. Get a Gemini API key (free tier available)

1. Go to [Google AI Studio](https://aistudio.google.com/apikey)
2. Sign in with Google, click **Create API key**
3. Copy it — you will need it in step 3. Never commit it to GitHub.

## 2. Run it locally

```bash
git clone https://github.com/kasthurireddy2/Jarvis-ai.git
cd Jarvis-ai
cp .env.example .env
# edit .env and paste your GEMINI_API_KEY
pip install -r requirements.txt
uvicorn app.main:app --reload --port 8000
```

Open http://localhost:8000 — talk to Jarvis there.

## Contributing

Found a bug or want a new tool? Fork the repo, make your change, and open a
pull request. Ideas welcome — especially new tools, better voice handling,
and UI improvements. If you like the project, give it a star ⭐.

## 3. Deploy on Render (free tier, stays online)

1. Go to [render.com](https://render.com), sign in with GitHub
2. New → Web Service → pick your `jarvis-ai` repo
3. Render reads `render.yaml` automatically
4. Environment → add `GEMINI_API_KEY` = your key from AI Studio
5. Deploy. You will get a URL like `https://jarvis-ai.onrender.com`

On the free tier Render sleeps after inactivity — first reply after a sleep takes ~30 seconds. A paid instance stays awake.

## 4. Config

| Variable | Default | What it does |
|---|---|---|
| `GEMINI_API_KEY` | — | **Required.** Your Google AI Studio key |
| `GEMINI_MODEL` | `gemini-3.8-flash` | Primary Gemini model. If it returns 503/504 (busy/high demand), Jarvis falls through in order to gemini-3.7-flash → gemini-3.6-flash → gemini-3.5-flash, each with a 30s timeout and a 2-minute overall cap. If all are busy it replies that the AI is busy — it never shows raw API errors. (gemini-2.5-flash was removed: retired for new users.) |
| `JARVIS_TIMEZONE` | `Asia/Kolkata` | Timezone used for time/date answers. |
| `UPSTASH_REDIS_REST_URL` / `UPSTASH_REDIS_REST_TOKEN` | — | **Permanent memory (free Upstash Redis).** Set both in Render env vars and Jarvis remembers facts forever, across redeploys. Without them it falls back to local `data/memory.json`, which Render wipes on redeploy. |
| `JARVIS_NAME` | `JARVIS` | The name Jarvis calls itself |
| `JARVIS_POST_SECRET` | — | Secret guarding `POST /api/post-linkedin` (scheduled posting). Set the same value in the request body and in Render env vars. |
| `JARVIS_APP_TOKEN` | — | Strong private token for chat/vision/memory/tools/Ultron APIs. Set in Render; rebuilt phone app supplies it, browser users save it in Settings. |
| `OPENROUTER_API_KEY` / `NVIDIA_API_KEY` | — | Optional fallback model hooks only. Not required; existing Gemini key remains primary. |
| `OBSCURA_PATH` | `obscura` on PATH | Optional local path to the non-stealth Obscura binary. The Render Docker image installs the pinned binary automatically. |
| `USER_NAME` | `Sir` | What Jarvis calls you |

## Files

- `app/main.py` — FastAPI server + web UI + API endpoints
- `app/agent.py` — Gemini brain, tools, vision
- `app/memory.py` — long-term memory: permanent in Upstash Redis when configured, else `data/memory.json`
- `app/tools.py` — tools Jarvis can call (time, calc, search, webpage reading, weather, notes)
- `app/web_reader.py` — SSRF-guarded public webpage reader using Obscura with direct fallback
- `static/index.html` — Jarvis + Ultron mode phone UI with voice + image upload
- `app/security.py` — redaction, rate limiting, content-free action log
- `tests/` — auth, calculator, memory, history, tool approval, injection evals
- `SECURITY.md` — security controls and owner token setup
- `render.yaml` / `Dockerfile` — cloud deploy

## Safety

- Jarvis has no access to your accounts unless you add those tools yourself.
- Never share your `GEMINI_API_KEY` or any access token. If one leaks, revoke it and make a new one.
- Jarvis will not post, pay, send, delete, or handle passwords/OTPs/PINs/cards from chat without explicit approval; credential entry stays with you in official apps.
- Safety patterns were inspired by OpenUltron (Apache-2.0); this is original Jarvis code with no copied OpenUltron code/assets.

## License

MIT — see [LICENSE](LICENSE).


## Credits

Quick Settings tile, home widget, mic mute, session timer, and steer patterns were inspired by Joyride (MIT) by fundotinc. Jarvis implementation is original code; no Joyride code or OpenAI account integration is used.

Webpage text extraction uses Obscura by h4ckf0r0day and contributors (Apache-2.0), pinned to the non-stealth no-render Linux x86-64 v0.2.9 release asset in the Dockerfile.
