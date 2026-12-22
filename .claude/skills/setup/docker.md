# Tools in Docker, for macOS and other systems

Docker Desktop (macOS, Windows) or Docker Engine must be there. If not, ask before you install it. Run everything from the folder of the repository.

Make the image with the tools once:

    docker build -t aura-call-tools -f .claude/skills/setup/Dockerfile .claude/skills/setup

Then put this in front of each command of the skill. It keeps the key in `~/.aura-call` of the real computer:

    docker run --rm -u "$(id -u):$(id -g)" -e HOME=/home/you -v "$HOME/.aura-call:/home/you/.aura-call" -v "$PWD:/app" -w /app aura-call-tools COMMAND

Make the folder first, so that it belongs to the person: `mkdir -p -m 700 ~/.aura-call`.

- Step 2 (tools): `bash .claude/skills/setup/scripts/tools.sh` only downloads the library, as the image has the rest.
- Step 3 (key): `bash .claude/skills/setup/scripts/make-key.sh`
- Step 4 (build): write `/home/you/.aura-call/` in place of `~/.aura-call/`:

        bash build.sh /home/you/.aura-call/android.jar /home/you/.aura-call/signing.keystore /home/you/.aura-call/password out

- `adb` for the cable runs on the real computer, not in Docker. On macOS, `brew install android-platform-tools` has it.

On a Mac with Apple silicon, add `--platform linux/amd64` to both commands if a package is missing. That was not tested.
