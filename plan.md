# InterComm: decisions and build plan

Goal: LAN-only team chat and voice calls for crews on Android phones, with no internet or cellular signal.

## App screens: strict guideline
**Build the screens to match this design: https://claude.ai/artifact/7MzbhB7YRZ6yWwbWeEw3ym**
- Match its layout, wording, colours, type, sizes and navigation. Don't add, remove or rearrange anything without approval.
- If something can't be built as drawn, or a screen isn't drawn, stop and agree the design first. Then update the design before the code.
- Names, groups, messages, tokens and the QR pattern in it are samples.
- Screens: 1 Your name, 2 Join your team (2a Scan QR code, 2b Server not found, 2c Wrong token), 3 Create team, 4 Invite your crew, 5 Main screen, 5b Group call alert, 5c You are out of range, 5d Someone off shift, 5e No one else yet, 5f Microphone not allowed, 6 Group, 6b Private chat, 6c Group with a call in progress, 7 New group, 8 Group call, 9 Incoming call, 10 Private call.

## Decisions
- **Name:** InterComm. Android app ID `app.intercomm`, which must not change once the app is installed on phones.
- **Database:** SQLite on the server, with WAL, `synchronous=FULL` and foreign keys on. No audio, files or live status in it.
- **Backend:** Node.js 24 + TypeScript, `node:sqlite`, WebSocket.
- **Voice:** self-hosted LiveKit with `use_external_ip: false` and `node_ip` set to a fixed LAN address.
- **Android:** Kotlin, Jetpack Compose, LiveKit Android SDK, Room for history and unsent messages.
- **Talking:** group and private voice calls with mute and unmute. Hold to talk is not a priority and is out of the first version.
- **Teams:** anyone can create a team in the app, or join by QR code or typed token.
- **Main screen:** one searchable list of groups and crew, an on/off shift switch, no tabs yet.
- **Group calls:** Call group, or Join if one is running. Starting one shows a banner, not a full-screen ring.
- **Private calls:** full-screen incoming call with Accept and Decline.
- **Message sync:** increasing server-side message numbers; phones request everything after the last one they have.

## Constraints to design around
- Crew must open the app, which then goes on shift by itself; Android blocks starting the microphone from the background.
- A foreground service keeps calls and chat connected. Off shift means no calls or messages, since push notifications need internet.
- All traffic, including voice, must be bound to the Wi-Fi network, or Android may use mobile data.
- Ringing over the lock screen needs a special Android permission; test it on each phone brand.
- Targeting Android 17 requires the local network runtime permission.

## Build phases
Each phase ships the app and backend parts together and ends with a check on real phones. Screens not drawn yet must be designed and approved before their phase starts.

### Phase 1: Voice test (screen 8)
- **App:** one fixed group call with mute, speaker and leave; foreground service; Wi-Fi binding; test log. Replace hold to talk in the draft code, then compile it for the first time.
- **Backend:** done: LiveKit setup and voice tokens for one room.
- **Status (2026-12-30):** the app matches screen 8 and runs on a vivo I2401 (Android 17). Passed: two phones (with a OnePlus LE2111, Android 14) talk to each other, audio connects over Wi-Fi, sound works in both directions, and a muted call stayed connected for 5 minutes with the screen off, unplugged and in deep sleep. Still to do: three or more phones, talking with the screen off, no internet, and the 4+ hour test. A temporary setup screen stands in for screens 1-4 until phase 2.
- **Done when:** 3-5 phones, including one Xiaomi/Oppo/Vivo/Realme, stay in a call for 4+ hours on an offline router, screens off and mobile data on, with no app kills and automatic reconnection. Record delay, dropouts and battery use. Stop and rethink if this fails.

### Phase 2: Name and teams (screens 1-4)
- **Approved 2026-12-30:** 2a, 2b and 2c. 2c is the pattern for all errors: one line under the box or button. The QR code holds the server address and the team token.
- **App:** theme and navigation from the design, name, QR scan, typed token, create team, invite. Manual server address if discovery fails.
- **Backend:** SQLite with crew, teams and memberships; a secret login for each phone, replacing the trusted device ID; create and join team; a token per team, replacing the server-wide join code; server discovery.
- **Done when:** one phone creates a team, others join by QR and by token, and everything survives a server restart.
- **Status (2026-12-30):** backend and app screens built. Automated tests pass, including a team created and joined on a real server. Not yet run on a phone: the camera, and finding the server over Wi-Fi. The voice test screen opens after joining a team, until phase 3. Started before phase 1 finished; if the long voice test fails, stop and rethink.

### Phase 3: Main screen and shift (screen 5)
- **Approved 2026-12-30:** 5c-5f, leaving groups and **New group** out of the app until phase 4, and a temporary shortcut: hold the team name to open the voice test. Remove it in phase 5.
- **On shift is the default:** the app goes on shift when opened. Switching off is remembered until the person switches back on.
- **App:** crew list, search, on/off shift switch, + menu. The switch runs the foreground service from phase 1.
- **Backend:** WebSocket with login; live on-shift and out-of-range status, kept in memory.
- **Done when:** status changes show on every phone within a few seconds, including when someone walks out of range.
- **Status (2026-12-30):** backend and app built. Automated tests pass, including going on shift, losing Wi-Fi, reconnecting and going off shift on a real server. Not yet run on a phone. The shift has its own foreground service; phase 5 merges the voice test service into it.

### Phase 4: Groups and chat (screens 6, 6b, 7)
- **App:** new group, group and private chat, history in Room, unsent messages that send by themselves. Call buttons arrive in phases 5 and 6.
- **Backend:** groups and members; messages with increasing numbers; resync after a gap; only members can read a chat.
- **Done when:** messages sent out of range arrive once, in order, after reconnecting.

### Phase 5: Group calls (screens 5b, 6, 6c, 8)
- **Design first:** the "In call" bar. Decide whether a group call stays open for the whole shift.
- **App:** Call group and Join, call screen with real crew, Join call on the main screen, call banner and notification.
- **Backend:** a LiveKit room per group, with tokens for members only; who is in each call, taken from LiveKit events; call started and ended messages.
- **Done when:** two groups hold calls at once without hearing each other, and the "in call" counts are right on every phone.

### Phase 6: Private calls (screens 6b, 9, 10)
- **App:** Call button, incoming call over the lock screen, private call screen.
- **Backend:** ring, accept, decline, cancel, no answer, busy and off shift; a LiveKit room per call, for those two people only.
- **Done when:** ringing works with the screen locked on each phone brand, and every way a call can end clears both phones.

### Phase 7: Managing teams and groups (three-dot menu)
- **Design first:** members, add crew, edit, leave and remove, for both groups and teams. Confirm who can do what.
- **App:** those screens and their confirmations.
- **Backend:** edit, delete, leave and remove, with permission checks. Removing someone also disconnects their calls, blocks new voice tokens and ends their login. New team token on request.
- **Done when:** a removed phone loses chat and calls at once and can't rejoin with the old token.

### Phase 8: Venue readiness
- **App:** battery setup steps for each phone brand, signed APK, update method.
- **Backend:** automatic backups, start with Windows, firewall setup, no sleep during a shift.
- **Done when:** the whole crew completes a rehearsal using only the offline router and laptop.

## Answers (2026-12-29)
- **Crew size:** up to 10 connected at once. Start with one good 5 GHz router; add an access point only if the venue walk shows gaps.
- **Phones:** mixed brands, so include battery setup guidance per brand. The voice test must include at least one Xiaomi/Oppo/Vivo/Realme phone.
- **Server:** Windows laptop. Disable sleep, allow the ports through Windows Firewall, and give it a fixed address on the router.
- **Install:** share the APK directly. Register for Google's developer verification before it reaches your country; the free limited account covers up to 20 devices.

## Suggested, not confirmed yet
- A group call stays open for the whole shift, which would cover the always-on conference.
- People join group calls muted, as drawn on screen 8.
- The app finds the server automatically, with a manual address box if that fails. The QR code also carries the address.
- Only a group's creator can edit it, delete it or remove someone; anyone can add crew or leave.

## Not drawn yet
- "In call" bar after minimising a call.
- Group members, add crew, edit group and leave confirmation.
- Team menu: edit, leave, delete, remove someone.

## Still to find out
- Exact phone models and Android versions, which set the minimum supported version.
- How many people talk at once.
