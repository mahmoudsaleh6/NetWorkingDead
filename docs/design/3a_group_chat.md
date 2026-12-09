## 3a. Group Chat

**What it does:** a user creates a named group of 3 or more people and chats with all of them at once. Every member sees each message on all their devices, live or after reconnecting; nobody outside the group ever sees it. A Protocol A user and a Protocol B user can be in the same group.

**How it works**
- **Create:** the client sends `GROUP_CREATE` (`msgId`, `groupId`, `members`). `DefaultGroupService` checks the name (3-32 letters, digits, `_` or `-`), checks that every member is a registered user, adds the creator, and requires at least 3 distinct members (sorted, no repeats). The group and all its members are saved in one SQLite transaction.
- **Announce:** `createGroup` returns a `GROUP_INFO` message. It is stored like a chat message (gets a `serverSeq`) and routed to every member, so each member's sidebar shows the group, including members who were offline (they get it in their next `SYNC_BATCH`).
- **Send:** a group message is a `CHAT` with `groupId` instead of `to` (the validator rejects having both). The dispatcher rejects it unless the sender is a member.
- **Retry-safe create:** creating the same name with the same members again is treated as a retry after a lost ACK and gets the same answer; the same name with different members is rejected ("group already exists"). `createGroup` is `synchronized`, so two simultaneous creates of one name cannot both win.

**Main design decision: one stored copy, fan-out on delivery.** A group message is stored once with its `groupId`, not once per member. `DefaultMessageRouter` asks `GroupService.members()` and enqueues the message to every live session of each member. Offline members need nothing special: `messagesForUser` returns the messages of every group the user belongs to, so the normal reconnect with `lastSeq` delivers them.
- One `serverSeq` per message, so every member sees the group in the same order, and de-duplication by `msgId` works exactly as for 1-on-1 messages.
- Storage does not grow with group size.

**Privacy: no broadcast anywhere.** The router builds a set of allowed users (sender + recipient for 1-on-1, members for a group) and sends only to their sessions. Because it is a set, each session gets a message once, even a message to yourself. The web client keeps conversations under separate keys (`u:bob`, `g:team`), so a group log and a private log never mix.

**Verified by:** `DefaultGroupServiceTest` (creator included, retry, bad names/members), `DefaultMessageRouterTest` (group reaches members only; a private message never reaches a third phone), `RubricScenarioTest.t8_groupWithOfflineMember` on A and B (an offline member catches up on all 5 messages in order; a non-member gets nothing), and `ProtocolBEndToEndTest` (group chat across A and B).

**Known limits:** members are fixed at creation (no add, remove or leave); no group admins; group names are global, first come first served; if a different user creates an existing group with exactly the same members, it is accepted as a retry and members see a second "created the group" notice; delivery work grows with the number of members (fine for small groups).

**Code:** `DefaultGroupService` (`createGroup`), `DefaultMessageRouter` (`route`, `targets`), `InboundDispatcher` (membership check), `SqliteMessageStore` (`saveGroup`, `messagesForUser`).
