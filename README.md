# Prizora

**One app, every AI model.** Prizora is a bring-your-own-model AI chat app
for Android: connect the AI servers and providers you already use — local
or cloud — and chat with all of them from one clean, phone-first app.

One beam in, every color out: one app, every model in its own brand color.

## Features

- **Multiple connections** — OpenAI, Anthropic, Google Gemini, OpenRouter,
  DeepSeek, Remote Unsloth, llama.cpp, Ollama, plus any OpenAI-compatible
  provider you add yourself. Connections are detected sensibly, so an
  Unsloth server added as a custom provider still gets its built-in search.
- **Fetch, add, and rename models** — fetch what a server offers, keep only
  the models you want in your picker, and give them friendly names.
- **Streaming chat** — saved chats, markdown and code with copy/save and a
  sealed in-app preview, edit and regenerate, thinking effort, Fast answer,
  context meter, tokens/sec, chat search, pinning, and export.
- **Live talk** — real voice conversation with a prism call screen, camera
  snapshots for vision models, interrupt, dictation, and your phone's voices.
- **Web search, your way** — a provider's own search where it exists
  (Unsloth, OpenRouter), or your own Tavily / Brave / Serper key, or a
  no-key SearXNG instance. Every searched reply says which search ran.
- **Memory, condense, and auto-compact** — saved memories, one-tap chat
  condensing, and automatic compaction at a context percentage you choose.
- **Photo attachments**, brand marks by model, dark modern design, and
  **in-app updates** from GitHub Releases.

## Privacy

Your data stays on your phone.

- Chats, connections, memories, and API keys are stored only on the device.
  There is no Prizora server and no Prizora account.
- API keys are sent only to the provider they belong to.
- No analytics, no telemetry, no tracking of any kind.
- The update check asks GitHub one question — "what is the latest
  release?" — and sends nothing about you or your chats.
- Voice recognition uses Android's speech recognizer; whether audio is
  processed on-device depends on your phone's settings.
- Cloud backup of app data is disabled, so keys are not backed up either.

Prizora is an independent app. Provider and model names and marks are used
only to identify the services you connect to; no provider endorses Prizora.

## Install (sideload)

1. Download `Prizora.apk` from the latest
   [GitHub Release](https://github.com/Retrozcube/prizora/releases).
2. Tap the file on your phone. Allow "install unknown apps" for the app
   you opened it from if Android asks, then tap **Install**.
3. Add your first connection and pick a model.

After that, updates come through the app itself: **Settings → Updates →
Check for updates**. Android always asks you to confirm an install, and it
only accepts updates signed with the same key as the app you already have.

Requires Android 8.0 (API 26) or newer.

## Bring your own model

Prizora includes no AI model and no API credit. You bring one of:

- a local server (Unsloth, llama.cpp, Ollama, or another OpenAI-compatible
  server — over your home network, Tailscale, or wherever you host it), or
- your own API key for a cloud provider.

Costs, if any, are between you and that provider.

## Build from source

A small native shell plus a bundled web UI, built without Gradle:

- `src/` — Java activity and native bridge (no AndroidX)
- `assets/index.html` — the bundled app UI
- `tests/prizora.test.js` — test suite (`node tests/prizora.test.js`)
- `build.sh` — aapt2 → javac → d8 → zipalign → apksigner

You need a JDK 17 and the Android SDK (platform 34, build-tools 34.0.0)
under `toolchain/` (not included in this repo). Then:

```sh
./build.sh
```

The signing keystore is not in this repo. A local build generates a fresh
debug keystore, which means it installs as its own app and cannot update a
release build — Android only accepts updates signed with the same key.

See [CHANGELOG.md](CHANGELOG.md) for version history.

## License

No license has been chosen yet, so the code is all rights reserved by
default. Please don't redistribute it without asking.
