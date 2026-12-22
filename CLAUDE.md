# Aura Call

An Android app through which Claude calls its user. `README.md` explains how it works.

- Someone wants to install, build, set up or update the app: use the skill `setup` in `.claude/skills/setup/SKILL.md`.
- Never put a signing key, password, ring address, chat link or token into the repository, a commit, a log or an answer. Run `.claude/skills/setup/scripts/check-private.sh` before a commit.
- Claude Code itself stays unmodified, and each person signs in by themselves with their own account.

When you change the code:

- Java 8 without lambdas and method references, because `dalvik-exchange` does not take them. The Android library is API 29, so newer Android features need their names as text, or reflection.
- Engine and page (`engine/`, `core/`, `app/engine/`) reach a phone as `update.aura`. The shell, the manifest and the resources need a new APK.
- Calls and alarms must also work offline. Settings shows only what people need.
- Everything in the repository is in English, except for words that the app says or understands in Hindi.
- Run the tests that README.md lists before you call a change done, and say what only a phone can show.
