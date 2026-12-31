# InterComm

Chat, voice calls and alerts for crews on Android phones, over a Wi-Fi router with no internet. A laptop runs the
server. The folder is called `local-chat`; the app is InterComm.

## Read first
1. `plan.md`: the source of truth for decisions, rules, screens and what has been tried on real phones. Record agreed
   changes there. When one changes an earlier decision, also update the Decisions section, not only the phase.
2. `backend/README.md`: running the server, the HTTP and `/live` API, backups and releases.

`app-features.md` is only the original idea. Don't build from it.

## Screens
- Match the design linked in `plan.md`: layout, wording, colours, type and sizes. Colours and type are in `Theme.kt`.
- If a screen isn't drawn, add it to the design first, then build it and report what was added. No need to ask for
  approval. If you can't open the design, say so instead of guessing.
- The Android tests save pictures of the screens in `android-client/app/build/screens/`, named by screen number.
  Compare them with the design after changing a screen.

## Code map
**`backend/src/`** (Node 24 runs the TypeScript directly, with no build step)
- `main.ts` starts everything. `app.ts` has the HTTP routes and their permission checks.
- `live.ts`: the WebSocket for each phone on shift, with status, messages, receipts, alerts and test calls.
- `store.ts`: all SQL, and the database migrations.
- `calls.ts`: group calls, read from LiveKit every second. `privateCalls.ts`: ringing, answering and ending.
- `chat.ts`: chat names. Phones use `group:<id>` and `crew:<other person's id>`; the database uses `pair:<id>:<id>` for
  private chats.

**`android-client/app/src/main/java/app/intercomm/`**
- `ShiftService`: runs while on shift, holds the live connection (`CrewLink`) and handles all that the server sends.
- `CallService`: the voice of one group or private call, through LiveKit. Separate from the shift's service.
- `PrivateCalls`, `GroupRings`, `Alerts`, `TestCalls`, `Marks`: the state and rules behind the screens.
- `SetupModel` is behind the setup screens (0-4), and `TeamModel` behind everything after joining a team.
- `Messages.kt`: the Room database, with unsent messages. `Settings.kt`: everything else that is saved.
- `*Screen.kt` and `*Screens.kt`: the Compose screens. `RingActivity`: calls and alerts over the lock screen.

## Building the app on a new computer
- Install JDK 21 and set `JAVA_HOME`, and install the Android SDK with platform 37.2. Gradle comes with `gradlew`.
- Create `android-client/local.properties` with the SDK's folder, such as `sdk.dir=C\:/Users/<name>/AppData/Local/Android/Sdk`.
- Run the first build and tests online and without `--offline`, so that Gradle can download what it needs.
- For releases, copy `release.jks` and `keystore.properties` into `android-client/` from the private copy. Never make a new
  key: phones refuse updates signed with another one. Tests and debug builds don't need these files.
- For the server, follow `backend/README.md`.

## Checks
Backend, in `backend/`: `npm run typecheck` and `npm test`.

Android, in `android-client/`: `./gradlew testDebugUnitTest --offline` (about 2 minutes).

Five Android tests are **skipped, not failed**, without a running backend. Run them after changing the API, `/live` or how
the app connects. Use a throwaway server, never the real one:
```sh
# In backend/, and leave it running. Stop it afterwards.
LAN_IP=127.0.0.1 PORT=18080 DATA_DIR="$(mktemp -d)" LIVEKIT_EXTERNAL=1 node src/main.ts
# In android-client/
INTERCOMM_TEST_SERVER=127.0.0.1:18080 ./gradlew testDebugUnitTest --offline --rerun --tests '*SetupTest*real server*' --tests '*SetupTest*out of reach*'
```
Tests can't show that ringing, the lock screen, battery saving or voice work. Only real phones can, so say what is untested.

## Rules that must not be broken
- **No internet.** Nothing may need it while running: no push notifications, cloud services, or web fonts.
- **Wi-Fi only.** All of the app's traffic, voice included, goes through `WifiBinder`, or Android may use mobile data.
- **Migrations.** Never edit a released entry in `MIGRATIONS` in `store.ts`. Add a new one. The app's Room database has no
  migrations yet, so changing an entity needs a version bump and a migration, or the app crashes on updated phones.
- **Message numbers (`seq`) only go up.** Phones ask for everything after the highest they have, and skip anything lower.
- **Ids for messages, groups, calls and alerts come from the phone,** so that sending again is safe. Keep it that way.
- **Old apps meet new servers.** Phones update one at a time, so the API must keep working for the previous version.
- **Microphone.** Android won't let the app start using it from the background. That's why the shift's service has the
  microphone type from the start, and why both services return `START_NOT_STICKY`.
- **No times of day between devices for running calls and alerts.** Clocks differ, so send seconds since the start.
- **Permissions are checked on the server.** Hiding a button in the app isn't enough.
- **Never change** the app ID `app.intercomm` or the signing key, or installed phones can't be updated.
- **Secrets and real data:** never commit or print `release.jks`, `keystore.properties` or `backend/data/`.

## The real server
This laptop may be running the crew's server through pm2, with their real data in `backend/data/`. Ask before running
`npm start`, `npm run restart`, `npm run stop` or `gradlew publishApp`: a restart ends private calls and drops people from
group calls, and publishing offers the update to every phone.

Before a release, raise `versionCode` and `versionName` in `android-client/app/build.gradle.kts`. Releases are for 64-bit
phones only, on purpose, to keep the APK small.

## Style
- Comments explain why, briefly. Text in the app and docs is plain and short, with British spelling ("colour").
- Prefer small changes and few dependencies.
