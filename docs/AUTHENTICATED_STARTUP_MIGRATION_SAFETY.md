# First authenticated startup: migration safety

The 98e6a2c startup path used the first reminders snapshot to decide whether
to create and upload example reminders. Firestore listeners may emit a
cache-only empty snapshot before reading a nonempty account from the server.
A fresh signed-in installation must not seed demonstration reminders, even
if the server is genuinely empty. This change removes cloud-account demo
seeding altogether; local-only initialization is unchanged.

No existing reminder is removed, no Firebase rules are deployed, and no
database schema changes are made. The existing cloud listener, recurring
transfer queue, and local upload logic remain unchanged. This is not a
comprehensive account-isolation or restore fix. Previously identified
restore/outbox and account-ownership failure cases remain open.

Validation required: Android unit tests; minified signed release rebuild;
fresh installation on a separate test emulator using the dedicated test
account (never clear the production phone); compare a server-confirmed
backup before and after authentication, accounting for legitimate recurring
occurrence materialization. A cold-cache/no-network first login must not
create example cloud records. Keep the previously validated APK and all
private recovery files; never add them to Git.
