---
name: setup
description: Sets up Aura Call from this repository, step by step with the person. Checks the computer, installs the build tools, makes the person's own signing key, builds and checks the app, gets it onto their Android phone and walks them through the phone. Use when someone says "set up", "install", "build the app", "get this on my phone", "update the app" or asks what to do next with Aura Call.
---

# Set up Aura Call

You guide one person from this repository to a first call with Claude on their phone. They may never have built an app. You do the work on the computer, and they do what only they can do.

## How to guide

- Speak the person's language, in plain words. The app itself is in English, so name its buttons exactly as they are here.
- One step at a time. Say what comes next and why in a sentence, do it or let them do it, and check that it worked before you go on.
- Find out where they are first (step 1). Somebody who comes back continues, and does not start over.
- Install nothing before they agree. Say what it is and roughly how large.
- Report honestly. If a check fails, say so and use [trouble.md](trouble.md).

## What stays private

- Never ask for a password, a sign-in code, a token, the ring address or the contents of the key files. If someone pastes one, tell them not to, and do not repeat it. A pasted ring address gets replaced in the app: Settings, More, Ring address, Make a new address.
- Never print or read out `~/.aura-call/password`, and never copy the key into the repository.
- The person signs in to Claude by themselves, on the phone, on Anthropic's own page.
- Before any commit or push run `bash .claude/skills/setup/scripts/check-private.sh`, and stop if it finds something. Commit or push only when they ask for it.

## 1. Look what is there

    bash .claude/skills/setup/scripts/check.sh

It changes nothing. It lists the tools, the key, the last build and connected phones, and names the next step.

Ask two things: does the phone have Android 8 or later and 4 GB of memory, and do they have a paid Claude plan with Claude Code. Without either, stop here and say why. An iPhone does not work.

The tools come from Ubuntu's packages. So:

- **Ubuntu 24.04, also inside Windows (WSL), or a Claude Code session on the web:** go on. Other versions of Ubuntu and Debian probably work, which was not tested.
- **Windows without WSL:** `wsl --install -d Ubuntu-24.04` in a terminal as administrator, a restart, then open this repository inside Ubuntu.
- **macOS or another Linux:** use Docker. [docker.md](docker.md) has the commands.

In a session on the web the computer is thrown away later. Tell them now that they must download the key in step 3 and keep it, and that it passes through the chat's file download. If they do not want that, they should use a computer of their own.

## 2. Tools

    bash .claude/skills/setup/scripts/tools.sh

Ask first: it installs a Java kit and four small Android tools from Ubuntu, and downloads one library (about 130 MB) from Maven Central, whose checksum it compares. It needs administrator rights for the packages. If `sudo` asks for a password, the person runs the line in a terminal of their own.

## 3. Their own signing key

    bash .claude/skills/setup/scripts/make-key.sh

This makes `signing.keystore` and `password` in `~/.aura-call`, outside the repository. An existing key is never replaced.

Explain it: Android and the app only accept updates that are signed with the same key as the installed app. Whoever has the key can make an update that their phone trusts. Whoever loses it has to uninstall the app, which deletes the alarms, notes and sign-in, before a new build installs. So they should keep a copy of both files in a safe, private place, such as a password manager, and give them to nobody. Wait until they say that they have a copy.

## 4. Build and check

    bash build.sh ~/.aura-call/android.jar ~/.aura-call/signing.keystore ~/.aura-call/password out
    bash .claude/skills/setup/scripts/check-build.sh out

The first takes about a minute and makes `out/aura-call.apk` for the phone, about 2 MB, and `out/update.aura` for later updates. The second checks both against the key and looks for private files in them. Go on only when it ends with `All good`.

## 5. Onto the phone

If the app is on the phone already and only `app/src/app/auracall/engine`, `app/src/app/auracall/core` or `app/engine` changed since then, no new install is needed. They put `out/update.aura` on the phone and open it in the app: Settings, More, Update and help, Open an update file, and then Restart on the Home page. For everything else, install the APK over the app.

- **With a cable:** they turn on USB debugging (Settings, About phone, tap Build number seven times, then Developer options) and allow this computer on the phone. `adb devices` shows the phone, and `adb install -r out/aura-call.apk` installs. `adb` is the package `adb` on Ubuntu. Afterwards they can turn USB debugging off again.
- **Without a cable:** they send themselves `out/aura-call.apk`, by a cloud drive or a file transfer, and open it on the phone. In a session on the web, send the file in the chat if you have a tool for that. Android asks whether that app may install unknown apps. They allow it, install, and can switch it off again. If the phone saved the file with the ending `.bin`, they rename it to end in `.apk` first.

Google Play Protect may warn, because it does not know the maker of this app. That is expected, as they are the maker. They decide. Do not tell them to turn Play Protect off.

## 6. On the phone

Now follow [phone.md](phone.md), one step per message, until the test call has worked. The computer is no longer needed for it.

## 7. The end

Say in a few lines what is set up, which optional steps they skipped and where to find those, where their key is, and how an update works: get the new source, repeat steps 4 and 5 with the same key. Tell them that Claude can explain the rest on any call: "What is left to set up?"
