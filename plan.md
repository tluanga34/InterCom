# InterComm: decisions and build plan

Goal: LAN-only team chat and voice calls for crews on Android phones, with no internet or cellular signal.

## App screens: strict guideline
**Build the screens to match this design: https://claude.ai/artifact/7MzbhB7YRZ6yWwbWeEw3ym**
- Match its layout, wording, colours, type, sizes and navigation. Don't add, remove or rearrange anything that is drawn without approval.
- If a screen isn't drawn, add it to the design, build it, then report what was added. No approval is needed (decided 2026-12-30).
- If something can't be built as drawn, update the design before the code, and report the change.
- Names, groups, messages, tokens and the QR pattern in it are samples.
- Screens: 0 Set up your phone (0b Ready to continue), 1 Your name, 2 Join your team (2a Scan QR code, 2b Server not found, 2c Wrong token, 2d No longer in the team), 3 Create team, 4 Invite your crew, 5 Main screen, 5b Group call alert, 5c You are out of range, 5d Someone off shift, 5e No one else yet, 5f Microphone not allowed, 5g New messages, 5h Main screen during a call, 5i Team menu, 5j Update ready, 5k Set up this phone, 5l Alert going on, 6 Group, 6b Private chat, 6c Group with a call in progress, 6d Group members, 6e Add crew, 6f Edit group, 6g Leave group, 6h Chat during a call, 7 New group, 8 Group call, ringing (8b Everyone joined, 8c Bigger group, 8d Holding to talk), 9 Incoming call, 9b Incoming during a group call, 9c Incoming group call, 10 Private call, 10b Calling, 11 Team members (11b Remove someone, 11c Edit team, 11d New team token, 11e Leave team, 11f Delete team, 11g Manage someone, 11h Hand over the team, 11i Leave team while out of range), 12 Phone setup (12b Test a call, 12c Ringing, 12d It works, 12e It didn't ring, 12f Waiting), 13 Alert everyone (13b Received, 13c Who's on it), 14 Server status.

## Decisions
- **Name:** InterComm. Android app ID `app.intercomm`, which must not change once the app is installed on phones.
- **Database:** SQLite on the server, with WAL, `synchronous=FULL` and foreign keys on. No audio, files or live status in it.
- **Backend:** Node.js 24 + TypeScript, `node:sqlite`, WebSocket.
- **Voice:** self-hosted LiveKit with `use_external_ip: false` and `node_ip` set to a fixed LAN address.
- **Android:** Kotlin, Jetpack Compose, LiveKit Android SDK, Room for history and unsent messages.
- **Android only (decided 2027-01-01):** no iPhone app. iOS restricts what InterComm depends on: staying connected and ringing in the background without internet, and installing from the laptop. Crew with iPhones use a spare or cheap 64-bit Android phone, which needs no SIM.
- **Talking:** group and private voice calls with mute and unmute. Group calls also have hold to talk (added in phase 9).
- **Teams:** anyone can create a team in the app, or join by QR code or typed token.
- **Groups:** only the owner, at first the creator, can rename or delete a group or remove someone. Any member can add crew or leave.
- **Main screen:** one searchable list of groups and crew, an on/off shift switch, no tabs yet.
- **Group calls:** Call group, or Join if one is running. Starting one rings everyone in the group who is on shift. Anyone already in a call, or being called, gets a banner instead (changed in version 0.11.0).
- **Private calls:** full-screen incoming call with Accept and Decline.
- **Message sync:** increasing server-side message numbers; phones request everything after the last one they have.

## Constraints to design around
- Crew must open the app, which then goes on shift by itself; Android blocks starting the microphone from the background.
- A foreground service keeps calls and chat connected. Off shift means no calls or messages, since push notifications need internet.
- All traffic, including voice, must be bound to the Wi-Fi network, or Android may use mobile data.
- Ringing over the lock screen needs a special Android permission; test it on each phone brand.
- Targeting Android 17 requires the local network runtime permission.

## Build phases
Each phase ships the app and backend parts together and ends with a check on real phones. Screens not drawn yet are added to the design before they are built.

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
- **Approved 2026-12-30:** 5c-5f, leaving groups and **New group** out of the app until phase 4, and a temporary shortcut: hold the team name to open the voice test. Removed in phase 5.
- **On shift is the default:** the app goes on shift when opened. Switching off is remembered until the person switches back on.
- **Rows (changed 2026-12-30, version 0.10.0):** each person's status is on the right. Under every name is the last message, bold and blue with a count when there are new ones. A group in a call shows "2 in call" instead.
- **App:** crew list, search, on/off shift switch, + menu. The switch runs the foreground service from phase 1.
- **Backend:** WebSocket with login; live on-shift and out-of-range status, kept in memory.
- **Done when:** status changes show on every phone within a few seconds, including when someone walks out of range.
- **Status (2026-12-30):** backend and app built. Automated tests pass, including going on shift, losing Wi-Fi, reconnecting and going off shift on a real server. Not yet run on a phone. The shift has its own foreground service; calls keep a separate one.

### Phase 4: Groups and chat (screens 6, 6b, 7)
- **Approved 2026-12-30:** 5g-6g, the group rules, and a notification for each new message. The user approved all screens and asked not to be prompted again: draw what is missing, build it, then report.
- **App:** new group, group and private chat, history in Room, unsent messages that send by themselves. Call buttons arrive in phases 5 and 6.
- **Backend:** groups and members; messages with increasing numbers; resync after a gap; only members can read a chat.
- **Done when:** messages sent out of range arrive once, in order, after reconnecting.
- **Status (2026-12-30):** backend and app built. Automated tests pass, including a chat on a real server through a lost connection. The user tried it on the vivo and OnePlus: working. New members see only messages sent after they join. If the owner leaves, the longest-standing member takes over.

### Phase 5: Group calls (screens 5b, 5h, 6, 6c, 6h, 8, 8b, 8c, 9c)
- **Design:** the "In call" bar is drawn as 5h and 6h. A group call lasts for as long as anyone is in it, so it can stay open all shift. People join muted.
- **App:** Call group and Join, call screen with real crew, Join call on the main screen, call banner and notification.
- **Backend:** a LiveKit room per group, with tokens for members only; who is in each call, checked with LiveKit every second; call started and ended messages.
- **Done when:** two groups hold calls at once without hearing each other, and the "in call" counts are right on every phone.
- **Status (2026-12-30):** built, and version 0.5.0 is installed on the vivo and OnePlus. Automated tests pass. On a real LiveKit server, two groups talked at once without hearing each other, and someone removed from a group was cut off at once. Not yet tried: a group call between the phones. The temporary voice test and its join code are gone, so the remaining phase 1 tests use group calls. The call keeps its own foreground service instead of merging with the shift's. Going off shift ends the call.
- **Ringing (added 2026-12-30, version 0.11.0, screen 9c):** a new group call rings everyone in the group who is on shift for up to 30 seconds, also on a locked phone. It rings only when the call starts. Someone already in a call, or being called, gets the 5b banner instead. Declining stops the ringing on that phone only, and the call can still be joined later. People join muted. If nobody answers on a phone, the banner or a notification takes over. Not yet tried on the phones.
- **Who's in the call (added 2026-12-30, version 0.12.0, screens 8, 8b, 8c):** the call screen shows everyone in the group from the start. People in the call have a filled card. Everyone else has an outlined card saying Ringing, Joining, Declined, No answer, In another call, Left, Out of range, Off shift or Not in the call (such as someone who came on shift later). Cards keep their place, by name with yourself last, and stay for the whole call. Each phone tells the server what it's doing about a call, and everyone in the group sees the same.

### Phase 6: Private calls (screens 6b, 9, 9b, 10, 10b)
- **App:** Call button, incoming call over the lock screen, private call screen.
- **Backend:** ring, accept, decline, cancel, no answer, busy and off shift; a LiveKit room per call, for those two people only.
- **Done when:** ringing works with the screen locked on each phone brand, and every way a call can end clears both phones.
- **Rules:** a call rings for 30 seconds. Someone in a group call still rings, and accepting leaves that group call; only another private call counts as busy. If one phone stays out of range for 30 seconds, the call ends. Private calls start unmuted and at the ear. Restarting the backend ends private calls.
- **Status (2026-12-30):** built, and version 0.6.0 is installed on the vivo and OnePlus. Automated tests pass, covering every way a call can end. On a real LiveKit server, two people talked and both were cut off when one hung up. Not yet tried: a call between the phones, and ringing over the lock screen on any brand.

### Phase 7: Managing teams and groups (screens 2d, 5i, 11-11h, and 6d-6g from phase 4)
- **Design first:** members, add crew, edit, leave and remove, for both groups and teams. Who can do what is under Rules.
- **App:** those screens and their confirmations.
- **Backend:** edit, delete, leave and remove, with permission checks. Removing someone also disconnects their calls, blocks new voice tokens and ends their login. New team token on request.
- **Done when:** a removed phone loses chat and calls at once and can't rejoin with the old token.
- **Leaving without the server (added 2026-12-30, version 0.12.1, screen 11i):** leaving a team always works. If the server is out of reach, the phone leaves at once and tells the server the next time the app is open and can reach it. Until then the crew still sees that person in the team. Deleting a team still needs the server.
- **Rules:** anyone can see the members, invite and leave. The team's owner and co-owners can edit the team, get a new token and remove ordinary members. Only the owner can delete the team, choose co-owners, remove a co-owner and hand the team over, after which they stay as a co-owner. Groups have an owner but no co-owners. Removing someone changes the token, because they know the old one. If the owner leaves, the longest-standing co-owner takes over, or else the longest-standing member. If the owner's phone is lost, `npm run make-owner` on the laptop chooses a new one. The last one to leave deletes the team. Leaving or being removed deletes that person's private chats from the server.
- **Status (2026-12-30):** built, and version 0.7.0 is installed on the vivo and OnePlus. Automated tests pass, including removing someone, joining again and leaving on a real backend. Someone who comes back to a group call with an old voice token is removed within about a second. Not yet tried by the user on the phones.
- **Co-owners (2026-12-30):** added in version 0.9.0. Automated tests pass, including `make-owner` changing a database that is in use. Not yet tried on the phones.

### Phase 8: Venue readiness
- **Design:** Get the app (4b), Update ready (5j), Set up this phone (5k), Phone setup (12), and "Phone setup" in the team menu.
- **App:** setup steps for each phone brand, an APK signed with our own key, and updates from the crew's server.
- **Backend:** hourly backups, a download page for the app, no sleep while anyone is on shift, pm2 to run the server in the background and restart it (`npm start`), and `npm run windows-setup` for what pm2 can't do on Windows: the firewall and starting at sign-in. Steps are in `backend/README.md`.
- **Status (2026-12-30):** built. Both phones run the signed app, now 0.14.0. The OnePlus updated from 0.8.0 to 0.9.0 through the app. Automated tests pass. On the vivo, an update downloaded and opened Android's installer. `windows-setup` has been run on this laptop. Not yet done: starting through pm2 at a real sign-in, checking the setup steps on Xiaomi, OPPO, realme and Samsung phones, and the rehearsal.
- **Phone setup comes first (2026-12-30, version 0.13.0, screens 0 and 0b):** a new phone starts with its setup, then asks for the name. The list is: connect to Wi-Fi, turn off mobile data (fine without a SIM), microphone, notifications, run in the background, and calls over the lock screen. Android lets the app check these but not change the first two, so they open the phone's own pages. **Continue** is greyed out until Wi-Fi, microphone and notifications are done, and there's no way to skip them. Mobile data, run in the background and calls over the lock screen are optional. While any of those isn't done, the main screen keeps the reminder (5k).
- **Done when:** the whole crew completes a rehearsal using only the offline router and laptop.

### Phase 9: Crew tools (screens 5l, 8d, 12b-12f, 13-13c, 14)
- **Alert everyone:** anyone on shift can send a short alert. It sounds the alarm at full volume on every phone on shift for up to a minute, also on silent and over the lock screen, but only briefly during a call. Each person taps **I'm on it** or **Close**, and everyone sees who is on it. Phones that come back into range or on shift get it then. Its sender or an owner can end it; otherwise it ends after 30 minutes.
- **Quick replies:** On my way, Done and Need help, above the message box. One tap sends.
- **Test a call:** in Phone setup. The server calls the phone after 20 seconds or 30 minutes, and the app says whether it rang and whether the phone was locked.
- **Sent, Delivered, Seen:** Sent means the server has it, Delivered that the phones have it, Seen that people opened the chat. Groups count people, leaving out anyone added after the message.
- **Hold to talk:** in group calls only, with a button or by holding a volume button while the call screen is showing. A short press still changes the volume. With the screen off, the volume buttons don't work for this.
- **Server status:** `http://<server address>/status`, only in a browser on the laptop itself. Shows each phone's status, app version and battery.
- **Status (2026-12-30):** built in version 0.14.0. Automated tests pass, including alerts, receipts and a test call through a real backend. Not yet tried by the crew.
- **Done when:** an alert reaches every phone while locked and on silent, and the 30-minute test call passes on each phone.

## Answers (2026-12-29)
- **Crew size:** up to 10 connected at once. Start with one good 5 GHz router; add an access point only if the venue walk shows gaps.
- **Phones:** mixed brands, so include battery setup guidance per brand. The voice test must include at least one Xiaomi/Oppo/Vivo/Realme phone.
- **Server:** Windows laptop, plugged in with the lid open. pm2 runs the server. Ubuntu also works (steps in `backend/README.md`). On Windows, run `npm run windows-setup` once, and give it a fixed address on the router.
- **Install:** phones download the APK from the laptop. Keep a private copy of the signing key: without it, phones can't be updated. Register for Google's developer verification before it reaches your country; the free limited account covers up to 20 devices.

## Suggested, not confirmed yet
- The app finds the server automatically, with a manual address box if that fails. The QR code also carries the address.

## Still to find out
- Exact phone models and Android versions, which set the minimum supported version.
- How many people talk at once.
