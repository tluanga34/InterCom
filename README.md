# InterComm

Team chat, voice calls and alerts for crews on Android phones, over a Wi-Fi router with **no internet and no mobile
signal**. It's made for venues where phones don't work and walkie-talkies are one more thing to carry.

One laptop on the crew's Wi-Fi runs the server. Everyone installs the app from that laptop.

## What it does
- **Teams and groups:** create a team, or join one with a QR code or a token.
- **Chat:** group and private messages, showing Sent, Delivered and Seen. Messages written out of range send by themselves later.
- **Voice:** group calls that can stay open all shift, and private calls that ring over the lock screen. Group calls also
  have hold to talk.
- **Alert everyone:** sounds an alarm on every phone on shift, even on silent, and shows who is on it.
- **On shift and off shift:** see who can be reached. Off shift means no calls or messages.
- **Updates:** phones get new versions of the app from the laptop.

## What you need
- **A Wi-Fi router.** It doesn't need internet. Give the Wi-Fi a password: chat isn't encrypted on the network, though
  voice is.
- **A laptop** with Windows, or Ubuntu 22.04 or newer, and Node.js 24. Keep it plugged in with the lid open.
- **64-bit phones** with Android 8 or newer. It's planned for up to 10 people connected at once.

## Setting up the server
In short, on the laptop. The first two steps need internet:

```sh
cd backend
npm install -g pm2
npm install
npm run setup          # downloads the voice server, LiveKit
npm run windows-setup  # Windows only: opens the firewall for the crew's phones
npm start              # connect to the crew's Wi-Fi first
```

Run `npm start` again each time the laptop has been restarted. `npm run stop` stops the server.

[`backend/README.md`](backend/README.md) has the details: a fixed address for the laptop, Ubuntu, the firewall, backups,
and what to do if the owner's phone is lost.

A fresh copy of this code doesn't include the app itself. Build it once, as described under
[Developing](#developing), so that phones can download it.

## Setting up a phone
1. Connect to the crew's Wi-Fi and open `http://<server address>` in the browser. `npm run logs` shows the address.
2. Download and install the app. Android may ask you to allow the browser to install apps.
3. Follow the phone setup in the app. The battery steps matter: without them, some phones close the app when the screen is off.
4. Enter your name, then create a team or scan your team's QR code.
5. In the team menu, open **Phone setup** and run **Test a call** with the phone locked.

Open the app at the start of each shift. It goes on shift by itself unless you switched that off.

## If something goes wrong
| Problem | Try |
|---|---|
| The app can't find the server | Check that the phone is on the crew's Wi-Fi and the server is running (`pm2 status`). Then type the address from `npm run logs`. |
| The server says it can't tell which network to use | Set `LAN_IP`, as shown in `backend/README.md`. |
| A phone doesn't ring when locked | Go through **Phone setup** again, and run **Test a call**. |
| Someone shows as "Out of range" | They're too far from the router, their Wi-Fi is off, or Android closed the app. Ask them to open it. |
| You want to see every phone at once | Open `http://<server address>/status` on the laptop. It shows status, app version and battery. |

## Developing
| Folder | What it is |
|---|---|
| `backend/` | The server: Node.js 24, TypeScript, SQLite and WebSocket. LiveKit carries the voice. |
| `android-client/` | The app: Kotlin, Jetpack Compose, Room and the LiveKit SDK. |

The app keeps one connection to the server while on shift, for chat, status, ringing and alerts. Voice goes through
LiveKit, which the server starts and gives out access to.

**Tools for the app:** JDK 21 and the Android SDK, platform 37.2. [`CLAUDE.md`](CLAUDE.md) has the steps for a new computer.

**Run the server while changing it:** `npm run dev` in `backend/`. Stop the real one first with `npm run stop`.

**Check your changes:**
```sh
cd backend && npm run typecheck && npm test
cd android-client && ./gradlew testDebugUnitTest
```
Then try them on real phones. Tests can't show whether ringing, the lock screen or voice work.

**Release the app:** raise `versionCode` and `versionName` in `android-client/app/build.gradle.kts`, then run
`./gradlew publishApp` in `android-client/`. Every phone is then offered the update.

### Keep these safe
None of them are in Git:
- **`android-client/release.jks` and `keystore.properties`:** the signing key. Without it, installed phones can't be updated,
  only reinstalled, which deletes their chats. Keep a private copy somewhere else.
- **`backend/data/`:** the database, its backups and the server's secrets.

## Where to read more
- [`plan.md`](plan.md): decisions, screen designs, and what has and hasn't been tested on real phones. Read it before
  changing how something works.
- [`backend/README.md`](backend/README.md): running the server, and its API.
- [`CLAUDE.md`](CLAUDE.md): a code map and the rules that must not be broken. Written for coding agents, but useful to anyone.
- [`app-features.md`](app-features.md): the original idea, kept for history.
