# When something goes wrong

Read the message, find it here, and try the smallest step first. Do not guess. If nothing fits, say so.

## On the computer

| What you see | What helps |
| --- | --- |
| `Unable to locate package` | `sudo apt-get update`, then `tools.sh` again. On Ubuntu, the part "universe" must be on: `sudo add-apt-repository universe`. |
| A download is refused, or stops | A network rule. In a session on the web, its network settings must allow Ubuntu's archive, and `repo1.maven.org` or `maven-central.storage-download.googleapis.com`. Run the script again, it continues with what is missing. |
| `The library is not the expected one` | The download was changed or cut. The script removed it. Run it again. If it happens twice, stop. |
| `sudo` asks for a password | The person runs that line in a terminal of their own. |
| `package android... does not exist` | `~/.aura-call/android.jar` is missing or damaged. Delete it and run `tools.sh`. |
| `invalid source release` or `Files.readString` | Java is older than 17. `tools.sh` installs 21. If both are there, choose with `sudo update-alternatives --config java`, and the same for `javac`. |
| `keystore password was incorrect` | `password` and `signing.keystore` do not belong together. Look for the right copy. Never make a new key over an installed app. |
| `UNSUPPORTED CLASS FILE` or lambdas in an error of `dalvik-exchange` | A change to the code uses something newer than Java 8, or a lambda. The tools do not take those. |

## Installing

| What you see | What helps |
| --- | --- |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, "App not installed", "conflicts with an existing package" | The installed app has another key. Look for the key it was built with. Without it, the only way is to uninstall the app, which deletes its alarms, notes and sign-in. Say that first and wait for their yes. |
| `INSTALL_FAILED_NO_MATCHING_ABIS`, or "This phone cannot run Claude Code" | The phone has no 64-bit ARM processor or less than 4 GB of memory. There is no way around it. |
| The downloaded file ends in `.bin` and does not open | Some phones save an APK from a chat that way. Rename it in the phone's file app so that it ends in `.apk`, then open it. |
| `unauthorized` in `adb devices` | Unlock the phone and allow this computer. If nothing shows, unplug the cable and plug it in again. |
| Play Protect stops the install | It does not know the maker. "More details" may offer to install anyway. That is their decision. |
| "No update." after opening `update.aura` | The file is damaged, not newer, or signed with another key. The line in the app says which. |

## In the app

Ask for the exact words on Home or on the call first. **Copy test report** under Settings, More, Update and help has phone details, times and errors, and no names, address or keys. They can paste it to you.

| What they see | What helps |
| --- | --- |
| Setup stops | Tap **Continue setup**. Check Wi-Fi and 1.5 GB of free storage. Some phones stop apps in the background, so keep it open. |
| Sign-in page does not open, or "Sign-in did not finish" | Close the page, tap **Cancel sign-in** and try again. It must be the same phone, and finished within 10 minutes. The plan must include Claude Code. |
| "Claude Code stopped by itself" | Android needed the memory. Close other apps, and allow **Run in the background**. |
| Calls do not ring, or late | All permissions, above all **Run in the background** and **Full-screen calls**. Also the maker's own battery page. |
| It rings, but the screen stays off or only a banner shows | **Full-screen calls** and **Show over other apps**. |
| Claude does not hear them | Microphone permission, and the phone's speech service: the Google app with voice typing must be there and up to date. Then Voice, **Say a sentence**. |
| Claude stops while it speaks, or hears itself | Less volume, or the earpiece. It learns the echo of the phone over the first calls. |
| A limit or plan message | Their Claude plan has a limit. The app says when it ends. |
| Ringing from outside gives HTTP 429 | ntfy.sh limits messages for each internet address, and cloud addresses are shared. Wait, or set up a relay of their own: step 13 in [phone.md](phone.md). Alarms on the phone do not depend on it. |
| Ring address says "Needs a look" | The reason stands inside. With a relay: open its address in the phone's browser, over Wi-Fi and over mobile data. It must say "The Aura Call relay is running." If only one network works, the other blocks it. |
| Ringing from outside gives HTTP 404 | No phone listens at this address. After a new address or another server, copy the ring address again. |
| The main chat does not answer | Its session must exist and must reach `ntfy.sh`, or their relay. Settings, More, Main chat shows the reason. |
