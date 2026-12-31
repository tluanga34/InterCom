# InterComm backend

Runs LiveKit, and stores crew and teams in SQLite. Requires Node 24, on Windows or Ubuntu
(see [Ubuntu](#ubuntu)).

1. While online, run once: `npm install -g pm2`, `npm install`, then `npm run setup` (downloads LiveKit and checks its
   hash).
2. Connect the laptop to the crew router and reserve a fixed address for it there.
3. Run `npm start`. The app finds the server by itself, or you can type in the address that `npm run logs` shows.

`npm start` uses pm2, which runs InterComm in the background, so you can close the window:
- `npm run logs`: the server's address and any problems, with their times. Ctrl+C stops watching, not the server.
- `npm run restart` and `npm run stop`
- `pm2 status`: whether it's running, and how often it has restarted

If the server crashes, or the laptop gets a different address, pm2 starts it again after 5 seconds. The settings are in
`ecosystem.config.cjs`.

If it can't tell which network to use, set `LAN_IP`, for example in PowerShell:
`$env:LAN_IP = "192.168.0.10"; npm start`

## At the venue
1. On a new laptop, run `npm run windows-setup` once and accept Windows' question. It opens the firewall for
   phones on the same network. `npm run windows-remove` closes it again.
2. Run `npm start` yourself after each time you restart the laptop or sign in again. `pm2 status` shows whether the
   server is running.
3. Keep the laptop plugged in with the lid open. InterComm stops Windows from sleeping by itself while anyone is on
   shift and for 30 minutes after, but closing the lid still puts it to sleep.
4. Use either `npm start` or `npm run dev`, not both: they need the same ports. Run `npm run stop` before `npm run dev`.

## Ubuntu
Works on Ubuntu 22.04 or newer. The commands above are the same, except `windows-setup`:
1. Install Node 24 (from nodejs.org or with nvm; Ubuntu's own package is too old). While online, run
   `npm install -g pm2`, `npm install` and `npm run setup`. Don't copy `node_modules/` or `bin/` from Windows.
2. Run `npm start`.
3. Only if you want it to start at boot: run `pm2 startup`, run the `sudo` command it prints, then run `pm2 save`.
4. If the firewall is on (`sudo ufw status`), open the ports, with your router's own network in place of this one:
   `sudo ufw allow proto tcp from 192.168.0.0/24 to any port 7880,7881,8080`
   `sudo ufw allow proto udp from 192.168.0.0/24 to any port 7882,7883`
5. On a laptop, turn off Automatic Suspend in Settings, Power. InterComm only keeps Windows awake, not Ubuntu.

To move the server there with its team, chats and logins: stop the old server, then copy `data/` and `app/` into
`backend/` on the new one. Never run both at once. Phones find the new address by themselves.

## Giving phones the app
In `android-client`, raise `versionCode` and `versionName` in `app/build.gradle.kts`, then run `gradlew publishApp`.
It builds the signed app into `backend/app/`. New phones download it from `http://<server address>`, and phones that
have it show "Update ready".

The signing key is `android-client/release.jks`, with its password in `keystore.properties`. Keep a copy of both
somewhere safe and private. Without them phones can't be updated, only reinstalled, which deletes their chats.

## Backups
The database is copied to `data/backups/` at each start and every hour. The last 24 copies are kept, and one a day for
14 days. Set `BACKUP_DIR` to use another disk, such as a USB stick, which also covers losing the laptop.

To restore: stop the server, move `intercomm.db`, `intercomm.db-wal` and `intercomm.db-shm` out of `data/`, copy a backup
to `data/intercomm.db`, and start the server. Copy the file as it is: the server sees that it's a backup and skips
ahead in its message numbers, so that phones don't miss new messages. Anything sent after the backup was made is gone
from the server, but stays on the phones that already had it.

## If the owner's phone is lost
Co-owners can still edit the team, change the token and remove ordinary members. To choose a new owner, run
`npm run make-owner` on the laptop and pick someone who is in the team. The server can keep running.

## Firewall
On Windows, `npm run windows-setup` opens these. Phones need these ports on the laptop:
- TCP 8080: backend
- TCP 7880: LiveKit signalling
- UDP 7882: voice
- TCP 7881: voice fallback
- UDP 7883: lets phones find the server

`data/` holds the generated secrets and the database (`intercomm.db`). Don't share it or commit it.

## API
Phones sign up once with `POST /crew`, then send `Authorization: Bearer <id>.<secret>`.
- `POST /crew` `{name}`: sign up. The only time the secret is sent.
- `GET /me`, `PATCH /me` `{name}`: the crew member and their team.
- `POST /teams` `{name, description?}`: create a team and join it.
- `POST /teams/join` `{token}`: join a team.
- `PATCH /team` `{name, description}`, `POST /team/token` (a new token): owner and co-owners.
- `DELETE /team`: owner only.
- `PATCH /team/members/:crewId` `{role}`: owner only. `role` is `owner`, `co-owner` or `member`. An owner who hands over the team becomes a co-owner.
- `DELETE /team/members/:crewId`: leave, or remove someone (owner and co-owners, but only the owner can remove a co-owner). Removing ends their login and changes the token.
- `GET /team/crew`: the team, your groups, and everyone in the team with status `on`, `away` (out of range) or `off`.
- `POST /groups` `{id, name, members}`: create a group. The phone chooses the id, so repeating it is safe.
- `PATCH /groups/:id` `{name}`, `DELETE /groups/:id`: owner only.
- `POST /groups/:id/members` `{members}`: any member can add crew.
- `DELETE /groups/:id/members/:crewId`: leave, or remove someone (owner only).
- `/live`: WebSocket, open while on shift. Close with code 4000 to go off shift; any other ending counts as out of range. The server closes with 4003 when you're no longer in the team.
  - From the server: `{type: "team", team}`, `{type: "crew", crew}` and `{type: "groups", groups}` on every change, `{type: "calls", calls}` on every change (each call's `statuses` says why someone isn't in it), `{type: "messages", messages}`, and `{type: "refused", id, error}`.
  - From the phone: `{type: "sync", after}` first, with the highest message number (`seq`) it has, then `{type: "send", id, chat, text}`. Getting its own message back means delivered.
  - Group calls: the phone sends `{type: "group-call", chat, state}`, where `state` is `ringing`, `joining`, `declined`, `missed`, `busy` or `none`.
  - Private calls: the phone sends `{type: "call", id, chat}`, `{type: "answer", id}` or `{type: "end", id}`. Both phones get `{type: "private", call: {id, chat, incoming, answered}}` on every change, and `{type: "private", call: null, ended: {id, reason}}` when it's over.
  - A chat is `group:<group id>` or `crew:<the other person's id>`.
- `GET /app`: the newest app this server has. `GET /` and `GET /intercomm.apk` are for downloading it.
- `POST /calls` `{chat}`: a LiveKit address and token for that chat's call. Starts a group's call if there isn't one. A private call must first be answered over `/live`.

While changing the code, use `npm run dev`: it restarts the backend on each save and keeps calls running.
Changes to the LiveKit settings still need a full restart. Use `npm start` for real use.

Checks: `npm test` and `npm run typecheck`

## Seeing who is connected

Open `http://<server address>/status` in a browser on the laptop itself. It shows each phone's status, app version and
battery, and refreshes by itself. Other devices are refused, because the page shows everyone's names.

After an update to the backend, run `npm run restart`. Phones reconnect by themselves within a few seconds, and calls
have to be joined again.

## Messages for alerts, receipts and test calls

All go over `/live`. Ids are chosen by the phone.

- Phone: `alert` (id, text), `alert-reply` (id, state `seen` or `on-it`), `alert-end` (id). Server: `alerts`, the whole list.
- Phone: `got` (seq) and `read` (chat, seq). Server: `marks` with everything on connecting, then `got` and `read` changes.
- Phone: `test-call` (id, seconds) and `test-cancel`. Server: `test-ring` (id) when it's time.
- Phone: `phone` (version, battery, charging), for the status page.
