# Aura Call

<img src="docs/icon.png" width="96" alt="The Aura Call icon: a phone made of green dots on black">

**An Android app through which Claude calls you.** You pick up and talk, in your own
language. It is also an alarm clock that you can set by talking.

![Home, Alarms and Settings](docs/screens.png)

The official Claude Code program runs inside the app, signed in with your own
Claude plan. There is no API key, no server and no second app. A computer is only
needed once, to build it.

## Set it up

You need an Android phone (Android 8 or later, 64-bit ARM, 4 GB of memory) and a Claude
plan that includes Claude Code. You build the app yourself, with a signing key of your
own. Claude does the work on the computer and tells you what to do, one step at a time:

1. Get this repository:

       git clone https://github.com/eyashsharma/aura-call.git

2. Open its folder in [Claude Code](https://code.claude.com/docs/en/overview).
3. Say: **set up**

Or paste this line into Claude Code, and it gets the repository too:

    Set up Aura Call from https://github.com/eyashsharma/aura-call for me, step by step.

Both ways need Claude Code, because an ordinary chat cannot build the app.

The skill in `.claude/skills/setup` checks your computer, installs what is missing if
you agree, makes your key, builds the app, gets it onto your phone and goes through
the phone with you. On your first call, Claude explains what is still open there. Later,
ask on any call: "What is left to set up?"

To do it without Claude, see [Build](#build), and
[phone.md](.claude/skills/setup/phone.md) for the phone.

## What it does

- **Main chat:** say on a call what needs doing, and Claude passes it on to a
  Claude Code chat of yours, which does the work. The answer comes in the same
  call or the next one, see below.
- **Calls:** the phone rings full screen, also when it is locked. Slide to answer
  and talk. A missed call rings again.
- **Talking as on any call:** start to speak and Claude stops and listens. A
  noise only pauses it. Tapping the circle stops it too. The call goes on while you
  use other apps or switch the screen off, until you or Claude hang up. Tap its
  notification to return. The Speaker button
  switches between the loudspeaker and the earpiece. With a headset connected, it opens
  a list of the places where you can hear Claude.
- **Alarms:** ring with the app closed, on silent, and after the phone restarts,
  even before the first unlock. An alarm can also be a call from Claude, at any time
  of the day: decline or miss it, and it comes back. With "Wake me", Claude talks with
  you until you are up, and calls again when you fall asleep. The first words are made
  ahead in the voice you chose and kept on the phone, so it speaks at once, also without
  internet. An alarm says what it is for.
- **Setting alarms:** say it on a call, use the Alarms screen, or tell your main
  chat. One alarm can repeat until a last day. Alarms for single days that are
  otherwise alike share one line, which opens to its days.
- **Power button:** hold it to call Claude. Choose Aura Call as the phone's digital
  assistant for that, under Settings, More, Buttons.
- **Home:** a round clock, a calendar that marks the days with an alarm, the button
  to call Claude, and the next alarm.
- **What Claude knows:** notes that you write or open under Settings, and facts
  that Claude keeps from your talks. You can read and delete all of it there.
- **Voice:** the voices of the phone's own text-to-speech, with a sample of each.
  For Hindi there is also Omega, a voice that the phone makes itself. It is a
  download of 380 MB, and stays only if the phone makes it fast enough.
- **Understanding:** say one sentence in Settings to see who writes it down
  better, the phone itself or its speech service, and choose.
- **Ring address:** another chat or a script can ring the phone, see below. The messages
  come over the free server ntfy.sh, or over a relay of your own.
- **Updates:** most changes arrive as a signed file, without a new install.

It needs Android 8 or later, a 64-bit ARM phone, 4 GB of memory, 1.5 GB of free
storage and a Claude plan that includes Claude Code. Setup downloads about
200 MB once.

## The main chat

Under Settings, More, Main chat, enter the link or the id of one of your Claude Code
chats and tap Connect. It is stored on the phone only. Then, on a call:

1. Say what you want done or know. Claude passes it on at once. It asks first only
   when a needed detail is missing, or for paying, deleting, publishing or
   messaging someone.
2. The request goes to that chat with a number, the time and how to answer.
   Without internet it waits on the phone, also through a restart.
3. The chat runs the short command from the request to answer. Claude tells you
   the answer in this call or in the next one, and it shows under Settings, More,
   Main chat until then. When the server does not take it, the command says NOT SENT and
   why, and the chat tells you. An answer that starts with `CALL:` rings the phone.
4. After such a call, the phone sends the chat one short note: you picked up, you
   declined, nobody picked up, or it did not ring and why.

The chat can also list, add, change, switch off and delete the alarms on the phone,
with the same command and the word `ALARMS`. Ask for it there. The command comes
with every request from the phone and works until you make a new address or connect
another chat. After a change, the phone sends the chat all alarms and shows a notice.

A main chat can go on in a new session, and the old one then takes no messages. The new
session runs the same command once with the word `HERE`. The phone sends to it from then
on, also what still waits, and tells both of you. For that the chat has to keep the
command in private notes that its next session reads. Otherwise the phone shows a notice,
and you enter the new link.

A request is never your yes. For paying, deleting, publishing or messaging
someone, the note asks the main chat to get your yes there first, and Claude says
so on the call. Send a test in Settings tries the whole way.

The connection to the chat opens for a waiting request and closes soon after.
Answers do not need it: they come encrypted over the ring address below. The chat
needs `openssl`, `curl` and access to ntfy.sh, or to your own relay, for that. ntfy.sh
keeps a message for about 12 hours and a relay for 24, so an answer is lost when the phone is offline for longer.
The request therefore asks the chat to write the answer in the chat too.

## Ringing the phone from outside

Each phone makes its own secret address at [ntfy.sh](https://ntfy.sh), a free
public message service, or at [a relay of your own](relay/README.md). Copy it under Settings, More, Ring address. Send a call:

    curl -d '{"type":"call","say":"Your parcel is here"}' RING_ADDRESS

`say` is optional. Claude says it in its own words after you pick up. A call that
arrives more than three minutes late is shown as missed. During a call, `say` is
passed on in that call. Add an alarm:

    curl -d '{"type":"alarm","time":"06:45","label":"Run","kind":"call"}' RING_ADDRESS

`kind` is `alarm` or `call`. `wake` is true for a call that has to get the person out
of bed, and false for any other. `days` takes a list like `["mon","tue"]`, `date` a
day like `2027-01-31`, and `in_minutes` replaces `time`.
`say` holds the words that the phone says first when it rings. An alarm that
repeats can have a first day in `from` and a last day in `until`.

Such a message can ring the phone or add an alarm, and nothing else. Whoever has
the address can do both, so keep it secret, and make a new one in Settings if it
leaks. The server can read these messages, so put nothing private in them. Only the
answers of the main chat, which use the same address, are encrypted.

ntfy.sh accepts a limited number of messages per day from one internet address.
In a cloud service that address is shared, so a message can be refused with HTTP
429 through no fault of yours. That goes for the answers of the main chat too. Always
check for HTTP 200. A [relay of your own](relay/README.md) in a free Cloudflare account
has no such neighbours. Enter its address under Settings, More, Ring address. The phone
then listens there instead, at a new address and with new keys. Alarms and wake-up calls are stored on the phone and do not depend
on it.

## How it works

Claude Code has no Android build. The app unpacks a small Ubuntu system into its
private storage and runs Claude Code in it through
[proot](https://github.com/termux/proot), which needs no root access.

Claude can do a few things on the phone: set, list and delete alarms, remember or
forget a fact, pass a request on to the main chat, look what is left to set up, and end
the call. It gets no other tools. Every call is a new
conversation that starts with your notes and the remembered facts.

### Connection to the main chat

- `Courier` runs a second Claude Code in the same stream mode as the call and
  asks it to turn on
  [Remote Control](https://code.claude.com/docs/en/remote-control). This request,
  `remote_control`, is the one that Anthropic's Agent SDK sends. It needs no
  terminal and does not ask whether the folder is trusted, as the command
  `claude remote-control` does. Anthropic does not document it, so an update of
  Claude Code can change it.
- Its only tool is `SendMessage`, from
  [cross-session messaging](https://code.claude.com/docs/en/cross-session-messaging).
  A hook asks the app before each use. The app lets one message pass for each
  request, puts in the address and the words itself, and refuses all others.
- Messages from other chats are refused on this connection.
- `Contact` keeps the requests and the answers, connects, and tries again later
  when something fails. `Letter` holds the wording.
- `Answer` is the way back: a message `{"type":"answer","iv":…,"text":…,"mac":…}`
  at the ring address. `text` holds the time and the words, encrypted with
  AES-256-CTR. `mac` is an HMAC-SHA256 over `iv.text`. So the server cannot read,
  change or invent an answer. It can see when one comes and how long it is, and it
  could hold one back.
- The command adds the id that Claude Code gives to programs in its session, so an
  answer with the word `HERE` tells where the main chat goes on. The key stays the same.
  An answer or an alarm from another session never moves the chat.
- The phone makes the two keys at random. Each request carries them inside the
  command, so there is nothing to copy. A new ring address or another main chat
  makes new keys, and answers with the old ones no longer count.
- The note about a call goes the way of the requests, without the command, and says
  that it needs no answer. It counts for every call that reaches the ring address.
  The app keeps such a call in `calls.json` until it is picked up or declined, or
  until the phone gives up after six rings, about half an hour. While you talk,
  the note waits 20 seconds, so that it does not slow down the first words.
- The phone ignores an answer with a wrong key, a changed one, one that came
  before, and one whose time is more than a day off. An answer that is over three
  minutes old does not ring and shows as missed.
- One answer has room for about 900 Hindi letters. The command sends nothing when
  it is longer, and says so.

- What the chat wants with the alarms comes as an answer does: encrypted, signed with
  the phone's key, and taken once. One that is older than the last is refused, so
  nobody can hold it back and let it through later. All of it is done or nothing.
  The list goes to the chat over your own Claude account and not over the ring address.

### The ring address

`Link` listens all the time over one WebSocket, which `WebSocket` in `core` reads. ntfy.sh
and the relay speak the same protocol: `ADDRESS/ws?since=ID` brings what came after that
message and then each new one, and a sign of life every 45 seconds. After 100 seconds of
silence or a change of network, the phone connects again. The relay in `relay` is one
Durable Object on Cloudflare that sleeps between the signs.

### The power button

`AssistActivity` makes this app one that Android offers as the digital assistant.
Holding the power button then opens it, and it starts a talk as the Talk button
does. During a call it only shows that call, and while the phone rings, the ring.
Android can hand an assistant the text on the screen. The app never reads it. Other
apps can open this part too, but it starts to listen only while you have chosen
Aura Call as the assistant.

### Listening and speaking

- The app keeps the microphone open for the whole call, with Android's echo
  canceller. A small speech detector on the phone (Silero) notices when someone
  talks, and `Hearing` compares the sound with what the loudspeaker plays, so
  that Claude does not take its own voice for yours. What it learns about the
  echo is kept for the next call.
- Claude falls silent as soon as `Hearing` notices someone, in the simulation about
  0.2 s after the first word. When no words follow, it goes on from there: after 2 s
  on a phone that gives the first words early, otherwise after 4 s at the latest.
- After such a mistake, the next sound only makes Claude quieter for a moment, and
  after another one a sound changes nothing. Then two words that are not Claude's own
  silence it. Each answer to your words takes one mistake back. A tap on the circle
  always stops it at once.
- Claude then sees the words and how much of its answer you heard. If they were
  meant for it, it answers them. If not, the rest of its answer goes on from where
  it stopped. After that, as next to a television, it takes four words to silence
  Claude, and after a second time it speaks on while it decides, so it takes a few
  seconds longer until it answers what you say. A tap is faster then. A single word
  that needs no answer, like a yes of yours, does not count.
- The call goes on behind other apps and with the screen off, and Claude asks no
  questions about your silence there. After 30 minutes without a word, the call counts
  as forgotten and ends. An alarm or a new call takes its place after one minute without
  a word. In a wake-up call with the screen off, silence means that you sleep, so the
  phone rings again.
- Android gives the microphone to a call that rang by itself only once the call
  screen has shown, so the app asks for it again whenever the screen shows. During a
  phone call Android gives only silence. The notification then says that Claude cannot
  hear you, and the talk goes on afterwards.
- `Hearing` learns how loud you are from the words it understood. Other people and
  the radio are quieter than you, so they start no turn, and they do not keep
  yours open. Traffic, wind and horns are no speech and hardly matter.
- Some talk nearby is as loud as you. If 2.5 s pass without a new word, your turn
  ends anyway.
- After about 0.7 s of quiet, the recording goes to the phone's speech
  recognition. The microphone belongs to the app, so the start tune of the speech
  service has no reason to play. This needs Android 13. On older phones, or when
  the recognition takes no recordings, it listens by itself: then there may be a
  tune, both sides take turns, and a tap cuts in.
- A failed recording is tried again. If two turns fail in a call, before any word
  was ever understood, only the rest of that call goes without recordings. After
  three such calls in a row, the app tries again once a day. Once a recording has
  given words, the app stays with recordings.
- Opus 5.6 answers in a talk, on your own plan, with little thinking so that it is
  quick. When the plan or a limit refuses it, Sonnet answers the same question in
  the same conversation, and also begins the calls of the next three hours.
- Claude's voice arrives in pieces and starts with the first sentence, while the
  rest is still being written. Sentences that wait meanwhile go to a voice of the
  phone as one text, because each request costs it a moment.
- The voices read out loud slower than people talk, so the app has them speak
  faster: Omega 23 % and those of the phone 15 %, or more if the phone's own
  setting is faster. `Pauses` shortens long silences in the sound.
- When the voice arrives too slowly, one short wait comes before a sentence and
  not a stop after each word. The test report tells the pace and the gaps of a call.
- Claude writes for the ear, and `Tone` turns that into sound: an exclamation is
  faster and higher, a question a little higher, and an ellipsis softer. Omega
  changes only its pace.
- Now and then Claude writes a note to itself or a report after the goodbye.
  `Talk` leaves out English before a Hindi answer, and what comes after the goodbye.
- Omega is the voice `hm_omega` of
  [Kokoro](https://huggingface.co/hexgrad/Kokoro-82M), spoken by
  [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) in a program of its own
  inside the small Ubuntu system. After the download the app measures it. It is
  kept when a sentence takes at most three quarters of its speaking time to make.
  The program loads while the phone rings and ends with the call. If it fails or
  falls behind, a voice of the phone takes over.
- `Guide` lists what is left to set up. Claude gets the list on the first talk of a new
  user, and can look again on any call. It holds no name, address or key.
- `Lines` has the chosen voice make the first words of each alarm and wake-up call
  as soon as it is set. Claude writes them when it sets the alarm, otherwise they
  come from the app, in Hindi or English. In other languages Claude begins the call.
  Only a call that `AlarmPlan.wakes()` tells anyone to get up. When an alarm does not
  say whether it is one, its label does ("get up", "uth jao"), or an hour from 4 to 9
  when it has no label. `Hinglish` writes common Hindi words of a label in Devanagari,
  because a Hindi voice reads Latin letters as English.
  A sound that only a simpler voice could make is made again once there is internet.

| Part | Where |
| --- | --- |
| Shell: what Android knows by name, and the loader for the engine | `app/src/app/auracall/` |
| Engine: calls, alarms, talking, settings | `app/src/app/auracall/engine/` |
| Setup, sign-in and conversation, no Android code | `app/src/app/auracall/core/` |
| Main screen | `app/engine/ui/index.html` |
| Weights of the speech detector | `app/engine/ears/` |
| Voice program for Omega | `native/voice.c`, built into `app/engine/voice/` |
| proot build script | `native/build-proot.sh` |

The app targets Android 9 (API 28) because later targets are not allowed to run
programs they download. For the same reason it does not fit Google Play.

### Where the sound comes out

Earbuds that are still connected in the morning must not swallow a wake-up call. So
alarms and wake-up calls ring from the phone's own loudspeaker and from a connected
headset, and the talk of a wake-up call starts on the loudspeaker. Other calls start in
the headset when there is one, and otherwise at the ear, as a phone call does. During any
call the button beside Mute changes that.

- At the ear, Claude is as loud as your other calls, but no louder than 60 %. Elsewhere it
  is 80 %. The volume keys change it for the place where the call is, and afterwards your
  own volume is back. The screen goes dark while the phone is at your ear.
- A call on a headset goes on from the loudspeaker when the headset is gone, and
  returns to it when it is back. A choice of loudspeaker or earpiece stays.
- Android tells apps only about the Bluetooth device it uses at the moment. When two are
  connected, **Another Bluetooth device** opens Android's own list, from Android 14, and
  the call follows to the one you pick there.
- The app keeps what it learned about the echo of each place apart.

### Buttons on headsets, cars and scooters

While a call rings, Android's telephone service (Telecom) knows of it, so the
answer button of a Bluetooth headset, car or scooter can reach it. There are two
ways:

- **In the app**, the normal one: the call shows as before, and a button that
  works as a Bluetooth headset answers or declines it.
- **In the phone app**: some buttons only know phone calls. Turn on Settings,
  More, Buttons, Ring like a phone call, and allow Aura Call under calling accounts, on
  the page that opens. The phone app then shows the call and rings. If it does
  not take the call within 3 seconds, Aura Call rings by itself.

Once you answer, the call screen of this app opens over the phone app, which then
closes behind it. The talk is in this app, because Claude's microphone and
loudspeaker are, and Android no longer counts it as a call. Alarms and the calls you
set always ring in the app. If Android refuses a call, the app rings all the same. An app can only do this for its own calls.

### Updates

The engine and the screen are separate from the shell. An update file holds both,
signed with the key that signed the app. The app checks the signature before it
uses anything in the file, and goes back to the engine it was installed with when
an update keeps crashing. Open `update.aura` on the phone under
Settings, More, Update and help.
A new permission or a change to the shell needs a new APK.

**Each person makes their own signing key.** The app takes updates only from the key
that it was built with, and Android does the same with a new APK. There is no key in this
repository and no shared one, so nobody else can send your phone an update. Keep the key
and its password private and make a copy: without them, the installed app takes no more
updates.

## Your account and data

- Claude Code is downloaded from Anthropic's npm package and is not modified.
- Sign-in happens in your browser, between Anthropic and Claude Code. The app
  opens the page and nothing else. It never sees a password, code or token.
- Claude Code keeps the sign-in in the app's private storage. Backups are turned
  off, so it does not leave the phone. Uninstalling the app removes it.
- Alarms, the caller's name and the ring address stay on the phone.
- With a main chat, your requests pass through Anthropic's servers and are stored
  there, as in any chat with Remote Control. They contain the ring address and the
  keys for answers, so whoever can read that chat can answer in its name. The
  phone shows up in your list of chats as "Aura Call phone". Requests and answers
  also wait in the app's private storage until they are sent or told, and the last
  five requests stay there. Disconnect deletes them and the keys from the phone.
- Your notes and the remembered facts are kept in the app's private storage and
  sent to Claude at the start of every talk.
- With an online voice, the phone's text-to-speech service, which is usually
  Google's, gets the words that Claude says.
- The microphone is open during a call, also behind other apps. The sound stays in
  memory, is never stored, and only the parts with speech go to the speech recognition.
- That recognition is the phone's speech service, usually Google's, which may use
  its servers. With "On this phone" in Settings, your voice stays on the phone.
  The words then go to Claude in both cases.
- Omega is downloaded from GitHub. It gets the words on the phone only.
- The test report leaves out your account, the ring address, the keys, the main
  chat, names, questions and answers.

## Build

On Ubuntu 24.04, without Gradle or the Google SDK:

    bash .claude/skills/setup/scripts/tools.sh       # the tools and the Android library
    bash .claude/skills/setup/scripts/make-key.sh    # your own key, in ~/.aura-call
    bash build.sh ~/.aura-call/android.jar ~/.aura-call/signing.keystore ~/.aura-call/password out
    bash .claude/skills/setup/scripts/check-build.sh out

This makes `out/aura-call.apk` and `out/update.aura`. For other systems, see
[docker.md](.claude/skills/setup/docker.md). `check-private.sh`, next to the other scripts,
looks for keys, ring addresses and the like before you publish a change.

The programs for the phone are in the repository already. To make them again:

    bash native/build-proot.sh MUSL_SYSROOT app/assets/bin/arm64
    bash native/build-voice.sh SHERPA_FOLDER app/engine/voice/voice

The comments at the top of the scripts say what they need.

## Test

    bash test/get-libraries.sh ~/.aura-call/test
    bash test/phone-test.sh ~/.aura-call/android.jar ~/.aura-call/test/libs ~/.aura-call/test/sdk out/test
    bash test/parts-test.sh ~/.aura-call/android.jar ~/.aura-call/test/libs out ~/.aura-call/signing.keystore ~/.aura-call/password

| Test | What it runs |
| --- | --- |
| `test/PartsTest.java` | Alarm times, messages, letters to the main chat and its encrypted answers, alarm orders, tools and update files, with JUnit. Needs `openssl` and a finished build |
| `test/PhoneTest.java` | Calls, alarms, the main chat and restarts on the Android 16 framework, with Robolectric. `fake-claude.py` answers in place of Claude Code |
| `test/HearingTest.java` | Hearing a person over Claude's voice, echo and noise, in a simulated room |
| `relay/test` | The relay in Cloudflare's own runtime, with Node.js: `npm install` and `npm test` in `relay` |
| `test/VoiceTest.java` | Download, measuring and speech of Omega with the real model on a Linux computer |
| `test/CoreTest.java` | Setup, the sign-in page and a conversation with the real Claude Code on a Linux computer |

`test/phone-test.sh` builds and runs PhoneTest and HearingTest, `test/parts-test.sh`
PartsTest. The other two need more, which stands at the top of each.
`test/make-test-voices.py` makes the voices in `test/voices`, and
`test/pack-speech-detector.py` the file with the weights of the speech detector.

## If you give the app to others

- Building it for yourself and signing in with your own plan is what this repository is
  for. Anthropic's page on
  [legal and compliance](https://code.claude.com/docs/en/legal-and-compliance) says that
  running Claude Code in a product or service for other people requires agreeing to its
  Commercial Terms. Read it before you hand out an APK or offer this as a service.
- The same page asks that Claude Code stays unmodified, that every way to sign in stays
  open, and that each person uses their own account. The app does not change Claude Code.
  It offers the sign-in with a Claude account and has no page for an API key.
- With an APK, the GPL also asks you to pass on this source.

## License

GNU General Public License, version 3, see [LICENSE](LICENSE). Parts by others and their
terms are in [THIRD-PARTY.md](THIRD-PARTY.md).

Aura Call is an independent project. It runs Claude Code, and it is not made or
endorsed by Anthropic.
