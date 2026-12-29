<p align="center">
  <img src="icon-512.png" width="128" alt="Prizora prism icon">
</p>

<h1 align="center">Prizora</h1>

<p align="center">
  <strong>One app, every AI model.</strong><br>
  Bring your own connections — local or cloud — and chat with all of them
  from one clean, phone-first Android app.
</p>

<p align="center">
  <a href="https://github.com/Retrozcube/prizora/releases/latest"><strong>⬇ Download the latest APK</strong></a>
  · Android 8.0+ · No account · No tracking
</p>

One beam in, every color out: one app, every model in its own brand color.
Your home computer running a local model, a cloud API key, or both at
once — Prizora puts them side by side in the same model picker, and your
chats and keys are stored on your phone — a chat goes only to the
provider you chose for it, and there is no Prizora server in between.

## See it

<p align="center">
  <img src="docs/screenshots/chat.png" width="260" alt="Chat with code, markdown and tokens per second">
  <img src="docs/screenshots/models.png" width="260" alt="Model picker with local and cloud models side by side">
  <img src="docs/screenshots/live.png" width="260" alt="Live talk prism call screen">
</p>
<p align="center">
  <em>Streaming chat with code · every model in one picker · live voice talk</em>
</p>

<p align="center">
  <img src="docs/screenshots/search.png" width="260" alt="Web search answer with sources">
  <img src="docs/screenshots/connections.png" width="260" alt="Saved connections: home PC, OpenRouter, Ollama">
  <img src="docs/screenshots/settings.png" width="260" alt="Settings: memory, context, thinking, auto-compact, search, voice">
</p>
<p align="center">
  <em>Search with sources · your connections · settings that stay out of the way</em>
</p>

<sub>Screenshots use demo data and show an older version; the layout has since changed.</sub>

## What you can do with it

- **Chat with any model you already have.** A local server at home, a
  cloud provider, or several of each. Switch models mid-conversation;
  the brand mark follows the model.
- **Talk to it out loud.** Real live voice conversation with a prism
  call screen — interrupt it mid-sentence, flip the camera on so a
  vision model can see what you're holding, double-tap the preview to
  flip front/back, pinch to zoom the camera, or ask it to search the web.
- **Get answers with sources.** Web search is **off by default** —
  it can spend your search-service credits — but Settings → Web
  search can make it **on by default** for new chats (the pill
  follows the same default); every chat still switches it on or
  off on its own, as can a custom assistant —
  or once in live talk when you explicitly say "search the web
  for…". Auto chooses Unsloth/OpenRouter search when that is the
  connection, otherwise your own search key or SearXNG instance;
  it does not fall back mid-reply. Greetings and small talk never
  search at all. A searched reply names the search that ran; a
  failed search is noted plainly.
- **Make the model list yours.** Fetch what a server offers, keep only
  the models you want, and rename `gemma-3-12b-it` to just "Gemma".
- **Long chats that don't fall over.** A context meter that prefers the
  server's actual served limit over training or headline figures, labels
  its count as an estimate, and includes messages, system text, memory,
  assistant instructions, enabled plugin tool definitions and an allowance
  for search results; condensing,
  and auto-compact at a percentage you choose — plus saved memories so
  you stop repeating yourself. A condense is reversible: the original
  messages, photos, plugin results, thinking, sources and code are
  archived on the phone before the summary replaces them, with Undo,
  View and Delete right in the chat. A summary that looks like a
  refusal, a cut-off or a repetition loop is thrown away instead, the
  current project code (HTML+CSS+JS together, not the last snippet) is
  kept in full, a running condense can be cancelled — or skipped when
  it is holding up a send — and auto-compact backs off rather than
  retrying after every reply.
- **Your own assistants.** A Coder on your coding model, an everyday
  helper on a fast one — saved instructions, model, thinking and
  web search, in a spectrum colour, started in one tap from the drawer.
  Four templates to start from, or make your own from scratch. Deleting
  one never breaks its old chats.
- **Code that behaves.** Markdown, copy/save for every code block, and
  clear Code | Preview tabs on anything a browser can run — HTML even
  when the model forgot to label it, HTML+CSS+JS replies combined into
  one page, JS with its console output, CSS, SVG and markdown. The
  preview is sealed from Prizora, not from the public internet (no bridge,
  no keys or app storage, addresses naming your phone, home network or
  Tailscale blocked — a public name is not DNS-checked, so one that
  secretly points at a private address is a known gap — and
  WebSockets/WebRTC off; public scripts, images and fetch can still load,
  so preview code can talk to public servers), shows console errors, and can drop an error back into the chat for the
  model to fix — for you to review and send, never auto-sent.
- **Plugins & MCP tools, with your permission.** Give the AI live
  documentation (Context7, Cloudflare, Astro), any public GitHub repo
  (DeepWiki), Hugging Face, your own GitHub or Supabase with your own
  token, or an MCP server on your own computer over Tailscale. Prizora
  asks before tool calls run — Allow once, Allow for this chat, or
  Deny — and there is no silent always-allow. (A setting can soften
  that to once per tool per chat; the default asks every time.)
- **Ask for a file, get the file.** PDF, Word document or
  spreadsheet: the model writes markdown and Prizora makes the real
  file on your phone -- a PDF with title, headings, lists, tables,
  code and page numbers; an editable .docx; or an .xlsx whose
  numbers, money, percentages and formulas stay live cells you can
  total. Preview first inside Prizora (nothing saved), then save to
  Downloads or share in one tap. Every reply with text has one Export button
  with all three formats, so any answer can become a file. No
  server, no key.
- **Ask for an app, install the app.** An HTML app or game in a
  reply carries a **Make APK** button: Prizora packages the page
  into a real installable .apk on the phone -- its own name under
  the icon, internet off unless you switch it on, signed with a
  key made on your phone -- saves it to Downloads, and offers
  Install and Share. Making it again with the same name updates
  it in place and keeps its data; a different name is a second
  app. The made app runs in its own sandbox with no access to
  Prizora, your chats or your keys. No server, nothing uploaded.
- **Ask it to use your apps, tap to confirm.** Calendar events,
  Maps directions, alarms, timers, text drafts, the dialer, opening
  an app by name, sharing: the model proposes a card under its
  reply, nothing happens until you tap, and your own app shows its
  screen before anything is saved, set, sent or called. Texts are
  drafts only and calls open the dialer only. Reading your calendar,
  contacts, texts or call log is a separate, opt-in thing: those
  switches are off by default in Settings → Permissions, Android
  still has to grant each one, and nothing is shared unless your
  question is about it.
- **Share anything to Prizora, and attach files.** A link from your
  browser, selected text, photos, a PDF from email — shared into a new
  chat, never auto-sent, your old draft untouched. PDFs, Word, Excel,
  PowerPoint, OpenDocument, RTF, text, markdown, code, CSV and JSON are
  read on the phone, with scanned PDFs offered as page photos for a
  vision model. Long-press the icon for Live talk and New chat.
- **The everyday stuff, done right.** Streaming replies, thinking
  effort in each service's own levels (llama.cpp Off/On, Gemini
  Minimal-High, DeepSeek up to Max; None really switches thinking
  off where the model allows),
  edit and regenerate that never give up the old
  reply until the new one lands, a Continue button on replies cut off
  at a token limit, photo attachments,
  dictation, tokens/sec, chat search, pinning, export, an in-app text-size
  setting, and in-app updates from GitHub Releases. The model picker opens
  from cached and curated lists without contacting every connection;
  fetching or refreshing a server list is an explicit tap.

Context counts are still estimates: only the model has its exact tokenizer,
search results cannot be counted before a search runs, and room needed for
the next reply varies. If a provider nevertheless refuses a chat as too
long, Prizora stops instead of retrying the same request, explains it in
plain words, and offers condense or a new chat; live talk says the same once
rather than resending a full chat every turn. Silence in live talk is treated
as silence, not recognizer failure, **Done talking** can queue through a
recognizer restart, and a text-to-speech watchdog returns the call to listening
if the voice engine stops reporting. Reply notifications and background replies
only work while Android keeps Prizora running; swiping it away or aggressive
battery saving can stop both.

## Supported connections

Built in: **OpenAI · Anthropic · Google Gemini · OpenRouter · DeepSeek ·
Remote Unsloth · llama.cpp · Ollama** — plus **Add your own provider**
for any OpenAI-compatible API (vLLM, SGLang, Z.ai, and friends).
One exception: Azure-style addresses that need an `api-version` query
parameter are not supported yet. Anthropic replies are capped under an
8192-token budget, so a very long answer can cut off and offer Continue,
and where a server does not report vision/tools/thinking support,
Prizora guesses from the model name and can guess wrong.

Connections are detected sensibly, too: add your Unsloth server as a
custom provider and, when its key or model names give it away
(`sk-unsloth-…`, `unsloth/…`), Prizora still recognizes it, so its
built-in search is available under the same switches as a named
Unsloth connection.

## Plugins & MCP tools

Plugins connect through **MCP**, the open standard for giving AI models
tools, over Streamable HTTP — directly from your phone, with no Prizora
server in the middle. **Settings → Plugins & MCP tools** has a searchable
catalog in categories, a + to add, and a manage screen for every plugin
with a switch for the server and one for each tool it offers.

- **One tap, no account:** Context7 (current library docs), DeepWiki
  (ask about any public GitHub repo), Hugging Face, Cloudflare Docs,
  Astro Docs. An optional key can raise rate limits where offered.
- **Your stuff, your token:** GitHub (a fine-grained personal access
  token — give it only what you want the AI to reach, because that token
  is the real boundary; Prizora starts it at GitHub's read-only
  address) and Supabase (its own route is a browser sign-in Prizora
  cannot do yet, so a scoped token instead; Prizora starts it
  read-only and suggests limiting it to one project).
- **Your computer:** run an MCP server with its HTTP transport and reach
  it over Tailscale or your home network, or add any custom Streamable
  HTTP address, with an optional bearer token and extra headers.

**Permission comes first, every time.** By default Prizora asks before
every tool call, harmless-looking ones included, showing the plugin, the
tool, the full address, what the server says about the tool (destructive,
read-only, open-world — its word, not a guarantee), where the result
would go, and the arguments whole, however long. You can allow once,
allow that one tool for that one chat, or deny — the model is told
plainly, answers without it, and the identical call is never sheeted
twice in one reply. A setting can soften this to once per tool per chat.

An allowance is tied to what was actually allowed: that server address
and credentials, that tool as last discovered, and the model, connection
and assistant the results go to. Edit the address to a different server,
swap in a broader token, let the server redefine the tool, or switch the
chat from a model at home to a cloud one, and Prizora asks again, saying
what changed. There is no silent always-allow, plugin results and web
search snippets are treated as untrusted data rather than instructions
(own-service snippets are never put in the system prompt; the
first rides on your turn, extra searches return as tool results), and one reply
gets at most six plugin rounds, 16 calls and about 96,000 characters of
results. Tokens stay on the phone and go only to their own server —
never to the model, never to another plugin, and never through a
redirect: the native bridge follows redirects by hand, so `/mcp` to
`/mcp/` just works, a different server gets no key, session or
arguments (a bodyless GET keeps only public headers), and a move is
reported for you to make yourself. A restarted MCP server is
re-initialized instead of poisoning the plugin, one bad tool definition
does not kill the others, tool-only turns stay in history so a write is
not cheerfully repeated, switching plugins off mid-reply stops the loop,
and Stop asks the server to cancel too.

Honest limits: plugins work in **typed chat only** (a permission sheet
mid-sentence would wreck live talk); services that need a browser
sign-in (**OAuth** — Vercel, Notion, Sentry) are listed as coming later,
not faked; **stdio** servers and the older HTTP+SSE transport cannot run
on the phone (stdio needs an HTTP bridge on your computer); and the
**model has to be able to call tools** — coding models like Qwen usually
do it best, small chat models may ignore plugins, and if a provider
refuses tools Prizora says so and answers without them. Plugins are
**opt-in per chat** (or per assistant): adding one never changes a chat
that already exists. With Unsloth, its own built-in web search and
plugin tools cannot run in one request — with your own service
(Auto or My-service mode) search and plugins run together;
otherwise the chat menu's standing choice decides, starting with
whichever you switched on last. Stop cannot take back
a call that already finished at the server, a server can change what a
tool *does* without changing its description between discoveries (the
token you gave it is still the real boundary), annotations are the
server's claim rather than something Prizora can verify, and a preview
that needs a live WebSocket or WebRTC will not connect in the sealed
screen. Tool definitions share a size budget (12k characters each, 64k
for the offered set), so with many large plugins a wanted tool can be
left out until unused ones are switched off.

## Sharing, PDFs and file attachments

Prizora appears in Android's share sheet, and in the text-selection
toolbar. Share a link (its title comes along), selected text, one photo
or several, a PDF, or a document from Files, email or any other app:
it opens a **new chat with everything staged in the composer and
nothing sent**, so you choose the model or assistant, type your
question, and send it yourself. If Prizora was already open mid-chat,
that chat keeps its draft and anything staged in it — a share never
destroys what you were typing. Staged photos and files are kept
with their chat, so they are still in the composer after the app
restarts, exactly like the draft beside them. (A file still waiting on
its big-or-scanned choice when Android reclaims the app is the one
exception; it is not kept.) Replies can be shared back out, and
whole chats export as markdown. Long-pressing the app icon offers
**Live talk** and **New chat**, and Settings → Share & shortcuts can
ask your launcher to pin either one to the home screen.

The **+** button in a chat attaches **PDFs & files**: PDF, Word
(.docx), Excel (.xlsx), PowerPoint (.pptx), OpenDocument (.odt/.ods/.odp),
RTF, and plain text of every flavour — markdown, code, CSV, JSON, logs,
config. Up to five files per message, plus photos as before. Chips show
the name, pages/slides/sheets, size and roughly what it costs in
tokens; tap a chip to read exactly the text Prizora extracted before
you send it anywhere.

**Files are read on your phone.** Prizora ships its own small PDF and
document reader — no upload, no conversion service, and the original
file is not kept. Typed PDFs read properly, including the subset fonts
most generators use (ToUnicode maps, object streams, incremental
updates), with page markers so "what does page 4 say?" works. What
leaves the phone is the extracted text, sent to the model you chose for
that chat — your home model over Tailscale, or a cloud provider if
that's who you picked. Document contents are labelled as untrusted
data on your turn, never as instructions, and a document can never
trigger a tool call by itself.

Honest limits, said in the app too:

- **Scanned PDFs have no text.** Prizora detects that instead of
  sending garbage, and offers photos of the first three pages for a
  vision model (pages beyond three are not included, and it says so).
  A PDF whose text extracts poorly gets the same choice, plus "send the
  text anyway". There is no OCR.
- **Password-protected PDFs** are refused by name, not decrypted.
  Layout is approximate: columns can interleave the way the file stored
  them, and tables become lines of words. Pictures and charts inside
  documents are not described; spreadsheets send each cell's last
  calculated value, not formulas or formatting.
- **Old binary Office** (.doc/.xls/.ppt), EPUB, archives, audio and
  video are refused plainly with what to do instead.
- **A file costs context on every turn.** Models have no memory between
  requests, so the document is re-sent with each message in that chat,
  and the context meter counts it. A book into a small local model gets
  a choice first — a first part sized to that model (the model is told
  it only has the beginning), the whole file, or skip — never a silent
  truncation. A file already sent in a chat is in live talk too, though
  a big one makes every voice reply slower.

Extracted text lives in its own files in app storage, not bloating your
chats, and **backups include it** — restoring on a new phone keeps
document chats working. A backup made before 0.7.0, or one missing a
document, says which documents it does not carry.

## Prizora as your default assistant

Prizora can be Android's **default digital assistant app**, next to
Google and the rest. Set it in Prizora under **Settings → Default
assistant**, or yourself in Android Settings → Apps → Default apps
(on a Samsung: Choose default apps) → **Digital assistant app** →
Prizora.

Then the assistant gesture — long-press the home button, or swipe in
from a bottom corner with gesture navigation — raises a small dark
prism pill over whatever app you are in. **Type a question and the
pill grows into a small dialog right there**: the reply streams in
over the app underneath, and you can reply back, keep the
conversation going, switch model from the top, stop or copy a
reply, or tap expand to open the same chat in Prizora. The mic asks
by voice in the dialog. **The sound bars are live talk in the dialog
too** — listening, thinking and speaking, captions both ways,
spoken replies, Done talking, mute and end, and a tap on the prism
to interrupt — without opening the app. It uses the model you last
used, including one on your own computer, in a fresh chat that lands
in your drawer, so the chat you were in keeps its draft. Tap
anywhere else, close, or end, and you are back in the app you were
in.

The dialog is deliberately the quick version: plugins, photos,
files and the live camera stay in the full app, and its
buttons ("Attach in Prizora", "Camera in app") open the same chat
there rather than pretending. A server that is off, a refused key
or an answer in a shape Prizora does not know is a plain message in
the dialog with Try again and Open in Prizora, never silence.

The honest limits, also in the app:

- **No wake word.** There is no "Hey Prizora" and Prizora never
  listens in the background. The microphone opens only on your tap.
- **Circle to Ask, only if you turn it on** (Settings → Default
  assistant). Tap the circle in the pill, the screen freezes, and
  you loop anything with a finger — a score, a product, words in
  another language — preview exactly that crop, and ask your model
  about it, typed or by voice, follow-ups included. It is your
  model reading a photo, not Google's index: no shopping results
  or web matches. Android's assist structure (the words and layout
  underneath) stays off always; with the switch on, a screenshot
  waits in memory for that one invocation, only the previewed crop
  can leave, cancel discards it, protected screens arrive black
  and are refused, and the lock screen gets none of it. A vision
  model is needed.
- **Replacing Google loses Google's tricks** from that gesture:
  timers, calls, smart-home controls. Prizora asks your models,
  including one on your own computer.
- **The side button is your phone maker's call.** Whether a
  long-press calls the default assistant, and which gesture you get,
  varies by phone; on a Samsung, Settings → Advanced features →
  Side button decides, and it may only offer Samsung's own choices.
- **Nothing on the lock screen but a locked pill:** a first press
  from a dark screen should show it, saying to unlock — no chats,
  microphone or model, and the setup is not even read, until you
  unlock. Unlock with it up and it simply becomes the pill.

Switching back is the same screen: Default apps → Digital assistant
app → Google, or None.

## Install

1. Download `Prizora.apk` from the latest
   [GitHub Release](https://github.com/Retrozcube/prizora/releases/latest).
2. Tap the file on your phone. Allow "install unknown apps" for the app
   you opened it from if Android asks, then tap **Install**.
3. Add your first connection, fetch your models, and start chatting.

After that, updates come through the app itself: **Settings → App
updates → Check for updates**. Prizora can also look again when you return
to the app, throttled to once a day, and it will not start or open an
install under a streaming reply, condense or live call. The release tag,
download address and APK version are cross-checked before installation.
Android always asks you to confirm an install, and it only accepts updates
signed with the same key as the app you already have.

Requires Android 8.0 (API 26) or newer. The whole app is about three quarters of a megabyte.

## Bring your own model

Prizora includes no AI model and no API credit. You bring one of:

- a local server — Unsloth, llama.cpp, Ollama, or another
  OpenAI-compatible server, over your home network, Tailscale, or
  wherever you host it, or
- your own API key for a cloud provider.

Costs, if any, are between you and that provider. A local model at home
costs nothing per chat.

## Privacy

Your data is stored on your phone, and goes only where you send it:
the provider you chose for a chat, a plugin you approved, a search
service you set up.

- Chats, connections, memories, and API keys are stored only on the
  device. There is no Prizora server and no Prizora account.
- API keys are sent only to the provider they belong to.
- A plugin sees only the tool calls you approved, with its own token and
  no other. What it returns goes to the model you are chatting with, so
  a plugin reading private things is only as private as that model.
- No analytics, no telemetry, no tracking of any kind, and no
  third-party SDKs or libraries at all.
- The update check asks GitHub one question — "what is the latest
  release?" — once a day on open after first setup (never on the
  welcome screen, and switchable off in Settings → App updates).
  It carries no account, device id, version or chat detail;
  GitHub sees your IP address and the app name, like any website.
- Voice recognition uses Android's speech recognizer; whether audio is
  processed on-device depends on your phone's settings. A phone
  text-to-speech voice marked "needs internet" may likewise send
  spoken words to its maker's service.
- Code previews are sealed from Prizora but not from the internet:
  public scripts, images and fetch in previewed code can load, so
  those servers see your IP address and whatever the code sends.
  Addresses naming your phone, home network or Tailscale are blocked,
  but a public name is not DNS-checked.
- A key typed for a plain-http public address is warned about, then
  sent if you go ahead; the voice-server key is never sent that way.
  Plain http to your own home or Tailscale address is the normal
  local setup.
- Cloud backup of app data is disabled, and so is device-to-device
  transfer, so keys move only in a backup file you export yourself
  (below) — and Prizora never sees that file.

The full draft privacy policy, Play data-safety answers, and an
inventory of every endpoint the app can contact (and what each
one is sent) are in
[docs/PRIVACY_AND_DATA_SAFETY.md](docs/PRIVACY_AND_DATA_SAFETY.md).

## Storage & backup

Since 0.5.0 your data lives in Prizora's private app storage as one
file per chat, one file per photo, and one small file for connections,
assistants, plugins, memory and settings — not in a single browser
value with a few-megabyte ceiling. Every save is atomic and keeps the
previous copy of each file, unchanged chats are not rewritten, and if
a save ever fails (a full phone, say) a banner stays on screen until
one really lands, so a failed save is never lost quietly. Ordinary
writes verify the landed size rather than a content hash; exact
readback guards the places where an old copy is dropped. Updating from an older
version moves your chats automatically, proves the files read back as
the same data with every photo present, and keeps the old copy
untouched until you delete it yourself.

**Settings → Storage & backup** shows what is stored and exports one
backup file you own: chats with photos, attached documents and condensed originals,
connections, assistants,
plugins, memory and settings. Keys are your explicit choice — **left
out** (the default), **included under a password** (AES-256-GCM,
PBKDF2; lose the password and nobody can open it), or included in
plain text with a strong warning. Save it wherever you like, or share
it. Importing shows exactly what is in the file first, then lets you
**merge** (adds what is new, trusts the phone first) or **replace
everything** (keys already on the phone are kept wherever the backup
left them blank). A bad file is refused by name and changes nothing,
and every import takes a safety copy first, so it can be undone. That
is also the way to a new phone: export, install Prizora, import.

**Keys are encrypted on the phone** (0.11.0): API keys, search keys,
plugin tokens and extra plugin headers are each locked with
AES-256-GCM under a key in Android's keystore — StrongBox, the
separate secure chip, where the phone has one — and that key can
never be read out of it. Files copied off the phone, or a locked
stolen phone, give up nothing usable. It is not magic: anyone
holding your unlocked phone can open Prizora as you, and chats
themselves live in Android's private app storage rather than under
this encryption. There is no fingerprint gate on the key, on
purpose, so the assistant still answers when summoned; your phone's
lock is the gate, so keep a good one on it. Settings → Privacy &
about says which kind of keystore your phone actually gave Prizora —
including the fallback if a phone's keystore will not work at all,
where keys stay unencrypted in private storage rather than being lost.

Honest limits: there is no automatic or cloud backup — if the phone is
gone and you never exported, the chats are gone with it. A very large
backup is one large JSON file, photos included. Opening a backup in an
older Prizora can drop fields that version does not understand —
anything whose name looks like a secret, and unknown setting values —
rather than guessing at them.

The full list of what is known not to work, what still needs a real
phone to prove, and what is waiting on a decision is in
[docs/KNOWN_LIMITS.md](docs/KNOWN_LIMITS.md).

Prizora is an independent app. Provider and model names and marks are
used only to identify the services you connect to; no provider
endorses Prizora.

## Questions

**Do I need an API key?**
Only for cloud providers. If you run a model on your own computer
(Unsloth, llama.cpp, Ollama), you just point Prizora at it — over
Tailscale it works from anywhere. Note that `localhost` in an address
means the phone itself, so a server on your computer needs that
computer's home-network or Tailscale address, not `localhost`.

**Whose voices does live talk use?**
Your phone's own by default. Or, in Settings → AI voice, a voice server
you bring — Kokoro running free on your own computer for a realistic
voice (the app has a short setup guide; one Docker line, port 8880,
Tailscale or home Wi-Fi), or a cloud voice with your own key. Prizora
runs no voice server. Sentences are made as the model streams them and
played from memory, and if your server doesn't answer mid-call the
phone's voice finishes the reply. Spoken replies go to the server you
chose, so your own computer keeps them home. Speech recognition is
Android's either way, and fast voice replies skip thinking so answers
start quickly.

**How does web search work without a Prizora server?**
It ships off by default; Settings → Web search chooses on or off
by default for new chats and the pill, the + sheet in a chat and
the + row in the assistant pill switch that one chat, a custom
assistant has its own switch, and an explicit spoken "search the
web for…" searches once in live talk. Auto mode chooses Unsloth/OpenRouter native search when
that is the connection, otherwise your own Tavily / Brave /
Serper key (free allowances exist; Brave's needs a card on file)
or a no-key SearXNG instance; it does not fall back mid-reply. Bring your own model, bring your own search — nobody gets
a server bill.

**Can the camera really see?**
With a vision model, yes: each time you speak in live talk, a fresh
snapshot goes with your words — a 1080p-ideal camera, cropped to
exactly the framing on screen, zoom included, at up to 1024px so text
you hold up can actually be read. Double-tap the preview (or use the
button up top right) to flip between front and back cameras, pinch to
zoom, and tap the zoom pill to go back to 1x. Focus stays automatic:
tap to focus was tried and removed, because the phone it was tested on
never honoured it on the back camera. A text-only model will say so
plainly.

**Can the AI do things behind my back with plugins?**
No. Every tool call stops at a permission sheet showing what would be
sent and where, unless you already allowed that exact tool in that exact
chat. Denying is always an option, results from a plugin are treated as
data rather than instructions, and there is no always-allow setting to
forget you switched on.

**Is it on the Play Store?**
Not yet. Sideload the APK above; in-app updates keep you current.

## Build from source

A native shell plus a bundled web UI, built without Gradle and with
no third-party libraries — only the Android framework and the JDK:

- `src/` — Java activities, services and native bridge (no AndroidX)
- `assets/index.html` — the bundled app UI (one file, no CDN)
- `tests/prizora.test.js` — test suite (`node tests/prizora.test.js`;
  it also compiles and runs the Java tests in `tests/java/`)
- `build.sh` — aapt2 → javac → d8 → zipalign → apksigner
- `docs/KNOWN_LIMITS.md` — remaining risks, gaps and open decisions
- `docs/PLAY_READINESS.md` — what a Play Store release would still need
- `docs/PRIVACY_AND_DATA_SAFETY.md` — privacy-policy draft, data-safety
  answers, and the network inventory they were written from
- `docs/OBFUSCATION.md` — why the sideload build is not obfuscated

You need Node (for the tests), a JDK 17 and the Android SDK
(platform 34, build-tools 34.0.0) under `toolchain/` (not included
in this repo). Then:

```sh
./build.sh
```

The signing keystore is not in this repo, and the build refuses to
invent one: an APK signed with a different key cannot update an
installed Prizora, so a missing keystore is a loud error, not a
silent new identity. `./build.sh --create-new-key` says explicitly
that you want a fresh key for a build that will never update a
release install — Android only accepts updates signed with the
same key.

See [CHANGELOG.md](CHANGELOG.md) for version history.

## License

No license has been chosen yet, so the code is all rights reserved by
default. Please don't redistribute it without asking. Prizora itself
bundles no third-party code, fonts or artwork that needs attribution:
the brand marks in the model picker are simple original glyphs, not
the providers' logos.
