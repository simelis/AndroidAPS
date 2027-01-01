# Linux cloud sessions (this fork only)

Work on this fork now runs in Linux cloud sessions (Claude Code on the web), not on a Windows PC.
`CLAUDE.md` and most files under `.claude/` come from upstream (nightscout/AndroidAPS) and are written
for Windows and macOS. **When `uname` says `Linux`, the rules in this file replace the Windows rules
there.** Rules that are not about the machine (code style, strings, imports, tests, when to commit)
still apply exactly as written. The macOS section of `CLAUDE.md` is unchanged: the Mac is still the
only place for iOS simulator tests.

Why a separate file: upstream changes `CLAUDE.md`, the skills and the agents almost every week. Edits
to them in this fork would conflict at every sync with upstream. Keep fork-only rules in this file and
leave the upstream files as they are.

## Shell

- The shell is bash. There is no permission allowlist that prompts, so the Windows list of forbidden
  command prefixes in `CLAUDE.md` does not apply. `awk`, `cut`, `tr`, `sort`, `uniq`, `diff`, `chmod`,
  `tar` and compound commands with `&&` are normal commands here.
- `which` (or `command -v`) works, `where` does not.
- There is no `powershell.exe`, `cmd` or `wsl`. Ignore any advice to wrap a command in one of them.
- Still work from the root of the checkout you are in, and do not copy a fixed path such as
  `E:\GitHub\AndroidAPS`. In a git worktree a fixed path reads another checkout. This reason is not
  about Windows.
- Files use LF line endings. Do not write CRLF.

## Gradle

- **Use `./gradlew`, never `./gradlew.bat`.** Every `./gradlew.bat` example in `CLAUDE.md`, the
  skills, the agents and `.claude/procedures/` means `./gradlew` here. Stop daemons with
  `./gradlew --stop`.
- Everything else about Gradle in `CLAUDE.md` still holds: `--no-daemon`, redirect to a log and grep
  it (a pipe hides the exit code), and never two builds at once. The cloud machine is small, so a
  second build runs out of memory sooner than on the PC.
- The advice about file locks is for Windows only.
- `runtests.bat` and `connectwsa.bat` are for Windows. `runtests.sh` starts with `#!/bin/zsh`, and
  zsh may not be installed; its content is plain shell, so run it as `bash runtests.sh`. The command
  in `.github/workflows/unit-tests.yml` is still the real gate before a push.

### Check that the session can build at all

Builds need the "AndroidAPS" cloud environment. Its setup script installs the Android SDK and writes
`local.properties`, and its network allows `dl.google.com`, the JetBrains download hosts and
`jitpack.io`. A session on another environment has no SDK (`ANDROID_HOME` is empty, no
`local.properties`) and these hosts are blocked.

The Gradle cache is not kept between sessions, so the first build downloads everything again.
Maven Central answers `429 Too Many Requests` to a cold cache, and running again does not help. So
the setup script also writes two user-level Gradle files:

- `~/.gradle/init.d/maven-mirror.gradle` sends Maven Central downloads to Google's mirror
  (`maven-central.storage-download.googleapis.com`), also for plugins.
- `~/.gradle/gradle.properties` sets smaller memory values (4 GB Gradle, 3 GB Kotlin daemon,
  2 workers). They win over the repo's `gradle.properties`, whose values run out of memory on this
  machine (4 cores, 15 GB, no swap).

The environment also sets `LANG` and `LC_ALL` to `C.UTF-8`. Without a UTF-8 locale, a test report
fails on test names with non-ASCII characters (for example `—`).

If you still get 429 errors from `repo.maven.apache.org`, the session did not run the current setup
script. Say so, and do not retry in a loop.

If a build cannot start or finish for one of these reasons, say so plainly and do not report the
change as compiled or tested. Do not try to work around the network policy. Only the user can change
the cloud environment settings.

### What each machine can run

This replaces the Windows column of the table in `CLAUDE.md`:

| Task | Linux cloud | macOS |
|---|---|---|
| `jvmTest`, `testFullDebugUnitTest`, `testAndroidHostTest` | runs on the AndroidAPS environment | runs |
| `compileKotlinIosArm64` | should work, as it did on Windows (klib cross compile), not yet tried | runs |
| `iosSimulatorArm64Test` | does not run | runs |

Where `CLAUDE.md` or an agent says "on Windows, say the iOS tests were not run", the same holds on
Linux.

## Temporary files

- Put screenshots, logs and scripts in the session scratchpad. Where `CLAUDE.md` or a procedure says
  `%TEMP%`, use the scratchpad, or a new folder from `mktemp -d` when there is none. Do not write
  straight into `/tmp`: two runs would use the same file.
- **The container is temporary.** Files that are not committed and pushed are lost when the session
  ends. The rule "never commit until the user asks" still holds. So when you stop with uncommitted
  work, tell the user clearly that it exists and that it will be lost, and ask whether to commit and
  push it to the session branch.

## Devices

There is no phone, emulator or `adb` in the cloud. On-device testing (install, uiautomator, logcat,
the pump emulator scenarios) needs the user's own computer, through a Remote Control session there,
and still only on explicit request, as `CLAUDE.md` says. The `cmd /c ... avdmanager.bat` line in the
`pump-emulator-scenarios` skill is for a Windows computer only.

## Agents

When you start a subagent that runs commands, tell it that it runs on Linux, that it must use
`./gradlew`, and point it to this file. The agents under `.claude/agents/` show the Windows form of
Gradle commands.
