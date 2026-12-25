# On the phone, one step at a time

Name one step, wait for "done" or for what they see, then go on. Steps 1 to 5 are needed. Ask before each of the others.

## Needed

1. **Setup.** Open Aura Call and tap **Set up**. It downloads about 200 MB, so Wi-Fi is best, and 1.5 GB must be free. Keep the app open until it is finished. It takes a few minutes. After a stop, **Continue setup** goes on where it was.
2. **Sign-in.** Tap **Open sign-in page**. Anthropic's page opens in the browser. They sign in there with their own Claude account, and come back when the page says that it worked. Nobody else ever needs their password or code, and neither do you.
3. **Language.** Home asks "Which language do you speak?". Tap **Choose**, and pick it under **You speak**.
4. **Permissions.** Home shows one line for each that is missing, with **Fix**. They also are under Settings, More, Permissions, which disappears once all are on.
   - Microphone: allow while using the app.
   - Notifications: on, with "Calls and alarms" on.
   - Full-screen calls (Android 14 and later): on.
   - Run in the background: allow. Some makers have a battery page of their own as well. There, set Aura Call to unrestricted.
   - Show over other apps, optional: a call then fills the screen while the phone is in use. If Android says that the setting is restricted: the app's info page, three dots at the top, Allow restricted settings, and try again.
5. **Test call.** Slide **Call Claude** on Home, and talk. On the first talk, Claude greets them and offers to explain what is left. Then the real test: say "Call me in two minutes", hang up, lock the phone and wait. It must ring full screen. Slide to answer.

## Optional

6. **Voice.** Settings, More, Voice. **Play** gives a sample, **Use** chooses. For Hindi there is also Omega, made on the phone itself: a download of 380 MB that stays only if the phone is fast enough. **Say a sentence** compares the two ways in which the phone understands speech.
7. **What Claude knows.** Settings, What Claude knows: a few lines about themselves. They are sent to Claude at the start of every talk. No passwords and no card numbers.
8. **Alarms.** Alarms, then a time. **Wake me** talks until they are up, **Call** is a call at that time, **Alarm** only rings. Or they say it on a call.
9. **Power button.** Settings, More, Buttons, **Choose the assistant**, and choose Aura Call. Holding the power button then calls Claude. The assistant that they have now no longer opens that way.
10. **Headset, car or scooter button.** Works by itself with most Bluetooth headsets. If theirs only answers phone calls: Settings, More, Buttons, **Ring like a phone call**, then **Open calling accounts** and switch on Aura Call.
11. **Main chat.** Only for people who use Claude Code on the web. They open the chat that should do the work, copy its link, and paste it on the phone under Settings, More, Main chat, and tap **Connect**, then **Send a test**. The answer should show there within a minute or so. That chat needs access to `ntfy.sh` in its network settings, or to their own relay (step 13). Its requests contain the ring address and the keys for answers, so whoever can read that chat can answer in its name.
12. **Ring address.** Lets another chat or a script ring the phone. Settings, More, Ring address, **Copy ring address**. It is a secret: whoever has it can ring the phone. They must not paste it to you or put it in a repository. Give them the line to run by themselves, with the address in place of RING_ADDRESS:

        curl -d '{"type":"call","say":"This is a test"}' RING_ADDRESS
13. **A relay of their own.** Only when messages from outside fail with HTTP 429, mostly from a main chat on the web. ntfy.sh limits messages for each internet address, and cloud addresses are shared. A free Cloudflare account solves that. Go through [relay/README.md](../../../relay/README.md) with them, one step per message. They make the account and sign in by themselves. The phone gets a new ring address with it. Without a relay, everything stays with ntfy.sh, which needs no account.
