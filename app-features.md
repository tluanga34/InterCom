> The original idea, kept for history. `plan.md` has the current decisions.

### Problem
Communication with crew members can be challenging in a poor cellular signal venue. Having a wifi isn't guaranteed either. Walkie talkie can be great but add another device to deal with.

### App Idea
A LAN based client-server software system that allow us to chat and voice call. They all will be connected via a wifi router which isn't connected to the Internet. Every crew members install the client app on their android phone.

### Proposed feature
- CRUD of Team, join via id or qr code, leave
- Groups within a team
- Support Text chat and voice call, and conference call
- Support always online voice conference call, which will also require battery optimisation.

### Architecture.
- Root folder contains these folders
  - android-client
  - backend
- Backend language and framework (golang or nodejs)
- Use sqlite if it could practically handle it. This app isn't for millions of users connected to the same server anyway