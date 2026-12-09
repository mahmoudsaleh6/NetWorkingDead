## 3b. Registration and Persistent Storage

**What it does:** users register and log in from any device; a new device shows the full history; a server restart loses no accepted message.

**How it works**
- Passwords are hashed with BCrypt (random salt), never stored in plain text. Login returns a random token, saved so phones reconnect silently, even after a restart.
- One SQLite file (`data/chat.db`), WAL mode with `synchronous=FULL`: a message is on disk when `save()` returns. Groups are saved in one transaction. Queries use PreparedStatements only.
- A phone sends its highest `serverSeq`; a new device sends 0 and receives everything.

**Main design decision: persist before ACK.** The server saves a message before ACKing it, and the client resends until ACKed (duplicates are caught by `msgId`). An ACKed message is never lost.

**Known limits:** one SQLite file is a single point of failure and does not scale out; tokens never expire; no password reset; data is unencrypted on disk; BCrypt uses only the first 72 bytes of a password.

**Code:** `SqliteMessageStore` (`save`, `messagesForUser`), `DefaultAuthService` (`register`, `login`).
