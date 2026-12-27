# Jarvis Android

Jarvis is a voice controlled Android phone agent with an Ultron red orb style. Say what you want and it can read the screen, tap, type and scroll in other apps through Android Accessibility.

This app is a modified version of SpaceJump build 139 by ManiraM-1. The original code is licensed under GNU AGPL version 3, and this modified version keeps that license. See `LICENSE`, `NOTICE.md` and `THIRD_PARTY.md`. The SpaceJump name, logo and little pilot artwork are not used here.

## Features kept

- Telugu, Tenglish and English voice commands
- Wake by a name you choose
- Free Google AI Studio key option, plus OpenRouter and DeepSeek options
- Confirmation countdown before sending, posting, deleting and other sensitive steps
- Payment protection: recognized payment apps and payment screens stop Jarvis accessibility
- Draggable red Ultron orb during sessions
- Package `com.kasthuri.jarvis`, version 3.0.0

## Build

The GitHub snapshot connector cannot push binary files, so two binary files are stored as base64 text. Restore them first:

```sh
./restore-binaries.sh
./gradlew assembleDebug
```

Needs Android 11 or newer, JDK 17 and Android SDK 35.

## Safety

Jarvis uses Accessibility only after you enable it. Screenshots, screen text and spoken commands may be sent to the AI provider you choose while a session runs. Never dictate passwords, OTPs, UPI PINs, card details or API keys. Handle payments yourself with Jarvis accessibility switched off.
