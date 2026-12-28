# Jarvis

Jarvis is a personal Android AI agent. Talk to it, and it reads the screen and taps, types and scrolls for you in other apps, with confirmation before sending, posting or deleting, and payment protection that stops at payment screens.

Current app: `jarvis-app/` version 3.0.4, deep blue orb front end.

## Highlights

- Wake by name: your own wake phrase, person to person. Type any name or phrase, say it three times to teach it your voice, and call Jarvis from any app. Detection runs on the phone, nothing is sent before it hears the name. It listens only while the screen is on and unlocked, rests during calls, and shows a foreground notice with a turn off action.
- Languages: English, Telugu, Hindi, Tamil, Kannada, Malayalam, Marathi and Bengali, including Telugu and English mixed. Pick the speech language in Settings. On-device speech models know English and Telugu; other languages use the phone recognizer and voice.
- Free Google AI Studio key option, plus OpenRouter and DeepSeek.
- Animated deep blue orb overlay while listening, thinking and acting. Stop quits the task at once.

## Layout

- `jarvis-app/` the current Android app.
- `legacy-jarvis-ultron/` the earlier Jarvis and Ultron code, preserved.

Licence: AGPL 3.0, see `jarvis-app/LICENSE` and `jarvis-app/NOTICE.md`.
