# Contributing

Bug reports and pull requests are welcome. For a larger change, open an issue first, so
that we can agree on it before you do the work.

## Report a bug

Use the bug report form under Issues. Issues are public: leave out your ring address,
chat links, keys, passwords and anything else that is private.

## Change the code

1. Build the app as in [Build](README.md#build), with a signing key of your own.
2. Make your change. [CLAUDE.md](CLAUDE.md) has the rules for the code. The main ones:
   - Java 8, without lambdas and method references.
   - Calls and alarms must also work offline.
   - Claude Code itself stays unmodified.
   - Everything is in English, except for words that the app says or understands in Hindi.
3. Run `test/phone-test.sh` and `test/parts-test.sh` as in [Test](README.md#test).
4. Look for private things before you commit:

       bash .claude/skills/setup/scripts/check-private.sh

5. Open a pull request. Say what changes and why, what you tested, and what only a phone
   can show.

Contributions are under the same license as the project, the
[GNU General Public License, version 3](LICENSE). If you add something made by others,
list it with its license in [THIRD-PARTY.md](THIRD-PARTY.md).
