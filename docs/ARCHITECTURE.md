# Suslik app architecture

The full system (app, gateway, OpenClaw, deployment) is described in the
[suslik](https://github.com/jagajaga/suslik) repository, in
[suslik/docs/ARCHITECTURE.md](https://github.com/jagajaga/suslik/blob/main/suslik/docs/ARCHITECTURE.md); the
gateway's API is [suslik/docs/API.md](https://github.com/jagajaga/suslik/blob/main/suslik/docs/API.md). Suslik is
three repositories: `suslik` (the assistant stack, the gateway under `suslik/`, the meetings server under
`suslik/meetings`, the setup page under `setup/`), `suslik-android` (this one) and `suslik-mac`. This page covers
the Android app.

## Telegram X without TDLib

Telegram X talks to TDLib through `org.drinkless.tdlib.Client` and the generated `TdApi`
object model. Suslik keeps both interfaces and replaces what is behind them:

- `tdlib/` holds only `TdApi.java` (vendored, `toString` in Java) and a Java `Client` that
  delegates to a `Client.Provider` loaded by name: `me.jagajaga.suslik.core.SusProvider`.
- `sus/` (pure Java, unit-tested on the JVM):
  - `SusEngine` — one per client, single "TDLib thread". Serves the TdApi functions the kept
    screens call and emits TDLib-style updates. A bot chat is a private chat with a bot
    user whose id equals the chat id; gateway message ids map to TDLib ids by `<< 20`.
  - `GatewayBackend` — REST + WebSocket client for the gateway (resumable uploads,
    ranged downloads). `FakeBackend` — offline demo (server and password "demo").
  - `Markdown` — CommonMark + GFM to TdApi entities (headings bold, lists with bullets and
    indentation, task lists ☐/☑, rules as a dash line, tables as aligned monospace blocks;
    `Markdown.tables()` exposes table data for the table view). Used for bot and user text.
  - `SusFiles` — TDLib-style integer file ids, upload/download state, media content (photo, video, voice note,
    audio, document), TDLib "file generation" (voice recordings). File ids are unique per
    process, never per engine: Telegram X closes an unused client and starts a new one in the same process (Tdlib
    pause) and keeps per-id state (image cache, pending downloads with their last `TdApi.File`), so an id handed out
    again showed the other file's picture or none. A sent file is copied under its
    gateway id once uploaded (where a downloaded one would be), so it keeps showing when the camera or temporary
    source goes away and after a restart; a file whose copy is gone is reported as downloadable, never as on the
    phone. Photos (up to 20 MB) are fetched by the engine as soon as a message with one is handed out, whatever
    Telegram X's own auto-download decides (its data saver is on while roaming by default, and the gateway sends no
    thumbnail, so a declined photo was an empty bubble). A send whose generated input is not a readable path (a
    content:// pick: system photo picker, a gallery or screenshot share without storage permission) goes through
    TDLib's file generation: Telegram X's generator reads the URI and writes the file, then it is uploaded. The device
    diagnostics report carries counters (`FileStats`: sends, generated sends, kept copies, downloads asked, prefetched,
    done, failed, the last problem; never names or contents). Tests: `SentFilesTest`; emulator:
    `suslik://settings/demo-photo[-share|-bot|-restart|-gone]`, smoke pages `settings/demo-photo`,
    `settings/demo-photo-share`.
  - Several files, one message (`AlbumPlan`, `Outbox.Part`, `ui/SusPaste`): the bot takes one gateway message as one turn, so
    everything sent together is one `SendMessageAlbum` whatever its kinds, where Telegram X split by kind and into tens. One
    outbox item holds all its files: uploaded largest first (the server's size refusal comes before the others), posted once,
    retried and resent as one with its client id. It shows as one bubble per file, grouped into Telegram's albums within it
    (`TdFactory.albumIds`: pictures and videos apart from files, 10 to an album). Past the gateway's 20 files per message the
    rest are failed bubbles saying so, in one failed message per 20, and Resend sends them as the next message; a file over
    the upload limit or unreadable is a failed bubble with its name, and the others still go. Everything put into a composer (paste from the field's menu or a keyboard's
    clipboard panel, a keyboard's picture (`commitContent`), a drop, the "+" pickers, a share from another app) becomes a
    row above the field (`ui/SusPaste`, `MessagesController.suslikAttachMore`, added after the rows already there);
    pictures are copied at once and show their thumbnail. Nothing is sent on its own: Send makes every row and the
    field's text one message, the text under the files (owner: "send as a part of messages, plus text, not
    separately"). A share into an existing chat opens its composer the same way (`ShareController.Args.setSuslikOpenChat`)
    instead of sending the comment and the files apart. A text clip is Telegram X's paste, unchanged (`PasteContent`).
    Tests: `AttachFlowTest`, `AttachPlanTest`, `AttachInComposerGuardTest` (with mutants); emulator: smoke pages
    `settings/demo-attach`, `settings/demo-attach-files`, `settings/demo-attach-limits`.
  - The composer's "+" (`ui/SusAttach`, `AttachChoices`): Telegram X's option sheet with two choices, Media and Files,
    both the system's pickers. Media is Android's photo picker (`PickMultipleVisualMedia`, `ACTION_PICK_IMAGES`; cloud
    photos with Google Photos; Google Play services' backport, else the document picker, on older phones), pictures and
    videos (the gateway's upload takes any type), up to 20; Files is `ACTION_OPEN_DOCUMENT` with multi-select. Picks are
    read through the ContentResolver (name and size from `OpenableColumns`) and become the composer's rows, pictures
    copied first (`AttachChoices.copyFirst`); one message with the text on Send. The app asks for no photo or video
    storage access (Meeting Sync's recordings folder keeps its audio access). The mic records voice messages only: no
    tap switch to round videos, the recorder never opens the round camera, chats say `canSendVideoNotes` false and the
    engine refuses an `InputMessageVideoNote`. Tests: `AttachChoicesTest`, `NoVideoMessagesTest`,
    `ComposerPickersGuardTest` (no attach sheet or round-video recorder from the composer, with mutants); emulator: smoke
    page `attach-plus`.
  - Unsent messages (`Outbox`, `SendRetry`): every outgoing message has a client id that the gateway stores (unique per
    chat) and passes to OpenClaw as `idempotencyKey`; every attempt reuses it, so the bot hears a message once however
    often it is sent. A failure that is the connection or a restarting gateway (no answer, 408, 429, 500, 502, 503, 504)
    keeps the bubble "sending" and is retried after 2, 4, 8, 16, 32, 60, 60 s (8 attempts, ~3 min), at once when the live
    connection comes back; any other answer, or the last attempt, makes it failed (Telegram's red mark; Resend, Copy,
    Edit, Delete, Share, select). Resend moves the bubble to the bottom; editing a failed message sends the new text.
    Sending and failed messages are kept in `suslik-outbox.json` next to the session: after a restart failed ones show
    again and sending ones go out. Demo: `suslik://settings/demo-send-fail-<off|400|503|503x2|net|lost>`.
  - Drafts (`Drafts`): Telegram X's `setChatDraftMessage` (sent when a chat loses focus) is kept per chat in
    `suslik-drafts.json` next to the session (text with simple entities, the replied message and quote, the date) and
    comes back as `chat.draftMessage` (chat list's red "Draft:" row, the composer and its reply bar on reopen, also
    after a restart); `updateChatDraftMessage` carries the chat's new position (a draft's date counts as activity, as in
    TDLib). Sending the text (`clearDraft`), emptying it, deleting the chat or signing out removes it. A replied message
    not held after a restart is fetched for `getMessage`. Phone only, not synced to the gateway. Tests: `DraftsTest`;
    emulator: smoke page `drafts`.
  - Replies: Telegram X's own reply bar (swipe a bubble, the menu's or the selection bar's Reply, or Quote on selected
    text) sets `replyTo` on `SendMessage`; the engine keeps it on the outbox item (`replyTo` = the target's gateway
    id, `replyQuote` = the selected part; kept in `suslik-outbox.json`) and sends it as the gateway's `replyTo`.
    Messages carry TDLib's `MessageReplyToMessage` (from the gateway's `Message.replyTo`, so also after a reload);
    for a quote the engine fills who wrote the target (Telegram X titles a quote header from `origin`) and where the
    quote sits in its text. `GetRepliedMessage` answers the header, fetching a target that is not held; tapping
    the header jumps to it (Telegram X's highlight). A failed message (no server copy) is quoted into the composer
    as text instead. Before, Reply put a `>` quote into the composer and a swipe's reply was dropped by the engine.
    Tests: `RepliesTest`; emulator: smoke page `reply`.
  - Comments on selected text (`TextComments`, app `ui/comments/`): the selection
    toolbar's Comment opens a compact glass input with the fragment (Telegram X's alert, at the bottom over the keyboard);
    saved comments are kept per chat in `suslik-comments.json` next to the session (message, range, exact fragment,
    comment, the message's date and author) and show as a soft highlighter in the bubble (`SusComments.draw`: overlaps
    paint as one range; the range follows the fragment if the message changes, and with the fragment gone nothing is
    highlighted but the comment stays). A tap on a highlight edits or deletes the comment under it (the narrowest one).
    `SusCommentsTray` (glass, the reply bar's card) sits above the composer and moves the messages up like the reply bar;
    its list (`SusCommentsSheet`) jumps, edits and removes. The tray's Send and the composer's normal send go through
    `MessagesController.sendText`, which turns the comments and the field's text into one `SusFunctions.CommentsMessage`:
    the numbered list for the bubble (`displayText`, markdown; the gateway's Telegram copy shows the same) and the
    structured request for the bot (`prompt`, kept on the outbox item, sent as the gateway's `prompt`). The chat list
    shows "Draft: 3 comments" (`TGChat`), and saved comments count as activity like a draft (`CommentsChanged` →
    `updateChatDraftMessage` with the new position). Phone only, not synced. Comment is offered where Quote is: a sent
    message of a chat with a composer. Tests: `TextCommentsTest`; emulator: smoke page `comments`,
    `suslik://settings/demo-comments-<chat|clear|seed|select|compose|sheet|options|edit|send|where>`.
  - Chat menus (the chat list's long-press menu, the chat preview's actions, the selection bar, the chat header's ⋮, the
    message menu): every item either works or is hidden; none is answered Ok with nothing done (`SusEngine.ACK_ONLY`
    is housekeeping only). Mute and "Mark as unread" are kept on the gateway (`PATCH /api/v1/chats/:id {muted,
    markedUnread}`; a muted chat gets no Google push, and no notification on the phone), opening or reading a chat takes
    the mark back, pin/archive/rename/delete go to the gateway as before; pinned chats get the highest order (Telegram X
    sorts by order alone). Chats muted on the phone by older versions move to the gateway once. No mute durations, no
    folders, no "clear history", no "Delete and Block", no per-chat cache clearing, no Pause in the message menu.
    `MenuFunctionsTest` reads the menus from the sources: an unclassified item, or a menu function that is ack-only,
    unsupported or unchecked, fails it. Emulator: smoke page `menus` (real taps, both widths and themes, a real restart;
    `suslik://settings/demo-menus-reset|off|preview`).
  - Notifier hook: one call per finished bot reply (not for streaming deltas, not for the
    chat on screen).
  - `ChatStore` (feature `cache.offline`) — the chat list (each chat as the gateway words it, with its last message),
    the folders view and the newest 40 messages of the 40 most recent chats (at most 600k characters of text), kept in
    `suslik-chats.json` next to the session: written 8 s after the chats or their messages change (one write per burst),
    at once when the app leaves the screen and on close; read when the session loads. A cold start answers `LoadChats`,
    `GetChats` and `GetChatHistory` from it at once (also offline or with the gateway hanging) and then asks the server:
    the first chat list replaces it (chats gone there go here too), `CatchUp` fetches what each held window missed, and
    what arrived meanwhile is old news (no notification), as on a start without the file. History older than the
    window that the network cannot fetch answers with what is held instead of an error. The file names the server and
    a hash of the session (never the token); another account reads nothing and signing out deletes it.
    `SusEngine.chatsFreshAt()` / `chatsFromStore()` say how fresh the list on screen is. Demo: `FakeBackend.setNetwork`
    ("offline": every call fails at once; "hang": every call waits `hangMs` and times out). Tests: `ChatStoreTest`.
  - `CatchUp` — what the live stream missed while it was down (paused 30 s after the app leaves when Google push
    works, screen off, network change, a socket that died). Whenever the chat list comes in (reconnect, push wake,
    back in front — `setAppInBackground(false)` always refreshes it), each chat whose messages the engine holds and
    that is behind the chat row (newer last message, a changed last message, or a held reply still streaming) is
    fetched with `GET /api/v1/chats/:id/messages?after=<cursor>` (cursor = the newest held message, or just before
    the oldest held reply that is still streaming; pages of 100, up to 10, else the held window is dropped and
    history reloads). Fetched messages go through the same path as live events, in id order and once per id, so an
    open chat gets ordinary `updateNewMessage` / `updateMessageContent` and a cut reply ends with its final text in
    the same bubble. A streaming copy that is a prefix of what is shown (late event, the gateway's paced reveal) is
    dropped. Unread counts come from the chat row; caught-up messages are not counted again. Before this, the
    engine silently dropped its cached window when the chat row was newer, so an open chat showed nothing until
    reopened. Opening a chat also catches up a held chat that is behind, and a history
    request anchored at the read position (Telegram X opens a chat with an unread reply there, `offset` < 0) fetches the
    newer side up to the head first when it is not held: before, a cold start answered only the messages up to the
    anchor, so the unread reply was missing even after reopening. A catch-up that reaches
    the head also removes the held messages in its range (after its cursor, up to the newest held when it started) that
    no page returned: deleted or hidden on the server while the stream was down, whose `messages.deleted` this phone
    never got (before, such messages, e.g. duplicate replies the gateway merged, stayed until a restart). As the Mac's
    `Merge.recheck`: messages outside that range, replies still streaming, resends waiting here and unsent outbox
    bubbles stay. A chat row whose last message is older than the newest held one (that one is gone) asks for a recheck,
    so a chat not on screen loses it from the chat list too. Tests: `CatchUpTest`, `CatchUpFlowTest`; emulator:
    `resume.sh`.
- Sign-in (`ui/SusLoginController`, sus `SusPairLink`, `SusPair`, `PendingPair`; feature `auth.pair`): a
  setup link, or server + username + password + 6-digit code, or a passkey. The server's setup page shows a QR
  code for `https://<server>/pair?code=<8 symbols>`; that landing page (served by the gateway, it never spends the
  code) hands over to the app with `suslik://pair?server=<url>&code=<code>`. The app opens both forms: the
  `suslik` scheme, and an https `/pair` intent filter for the hosts a self-hosted server is reached at (`*.sslip.io`,
  `*.nip.io`, `*.ts.net`; not `autoVerify`, since those hosts are the users' own; pinned by
  `scripts/test_pair_intent_filters.py`), so the phone may open the landing page in the browser instead, and its
  button then hands over with the `suslik://pair` link. A link opened from another app
  asks to confirm the server first; one pasted into the server field pairs at once. Pairing is
  `POST /api/v1/pair` (code, device name, platform, device id) → a session; invalid, rate-limited (`Retry-After`),
  unsupported (an older server) and offline get their own messages. A link that arrives while signed in never pairs
  or switches the account (a toast names the server signed in to); one that cold-starts the app waits for the
  sign-in screen. There is no field for typing a code.
- `app/src/main/java/me/jagajaga/suslik/ui/` — sign-in, new-chat action, chat
  actions (rename, picture, mute, archive, export as Markdown, delete), message actions
  (`SusMessageActions`: select, select text in a full-screen selectable view, reply (Telegram's reply bar),
  forward to another chat, open with…, save to Downloads/Gallery; `SusShare`: share text as
  Markdown or the real files of one or many messages), table view, self-updater.
- Self-update (`ui/SusUpdater`, `ui/SusUpdateService`, sus `UpdateDownload`): the gateway's `/app/version.json`
  (versionCode, versionName, sha256, size) and `/app/suslik.apk` (ranged, ETag = the sha256). Checked every 6 h from
  the chat list (ask / download on Wi-Fi / off) and by Settings → Updates → Check for updates. The download runs in a
  foreground service whose ongoing notification has the progress bar, "12.3 of 29.2 MB · 1.2 MB/s · 15 s left" and
  Cancel; Settings → Updates shows it in Telegram X's file row (`InlineResultCommon.suslikSetDownload`: the file
  circle with its progress arc and cross, retry, install) and the Settings row says "Downloading N%". A cut download
  stops with Retry, which resumes with `Range` + `If-Range: "<sha256>"` (a newer release then comes whole); the APK
  must match size and sha256 before the installer opens (at once when the app is in front, else from the
  notification). Demo: `suslik://settings/demo-update[-cut|-retry]` downloads the real APK slowed to 600 KB/s.
- **No Compose.** Every screen is built from Telegram X's own components (ListItem rows through
  `SettingsAdapter`, `BetterChatView` chat rows, `HeaderView` / `DoubleHeaderView`, Instant View pages, the
  pinned-message bar), so themes, night mode, transitions, swipe-back and header search work everywhere.
  `scripts/check-native.sh` (run by the build server before Gradle and on the APK, and by CI) fails when Compose or
  `:meetingsync-ui` come back, when Suslik code adds its own list adapter or toolbar, or a custom View that is not
  in `scripts/native-views.txt`.
- Side menu (`ui/SusDrawer.kt`, Telegram X's `DrawerController`): Suslik's picture, name and account; Chats,
  Meetings, People, Graphs, Memory (a "!" badge when something there needs him), Notes, Inbox (unread count),
  Favourites, Files, Settings, Night Mode. A new item is one line in `SusDrawer.items` and `onClick`, its id in
  `DrawerController`'s click list, and its name in the smoke's `nav` list. Sections open right over the chat list
  (`SusDrawer.openSection`), the one on screen is highlighted (`SusSection` or by package). A row's counter is
  `SusDrawer.unreadCount` (Telegram X's counter: a number, or its failed-message "!"), its TalkBack words
  `SusDrawer.describe`.
- Memory (`memory/SusMemoryController`, side menu; suslik://memory, also `graphs/health` and
  `settings/memory-import`, the places its parts had before): one `SusList` page over three answers, each part shown
  when its server has it. The memory import (GET /api/v1/memory-import, `memory/SusMemoryImport`: the status row with
  progress, backlog and pauses, the AI use against the cap, the cap itself set here: `memory/SusMemoryCap`, sus
  `MemoryCap`, GET / PUT /api/v1/memory-import/cap: a subscription's share from Telegram X's option sheet, each choice with
  the time left at it, or an API key's dollars a day or a month in its input alert, the hint showing the time left as
  he types; read-only on a 501); the sources on one card, the history opt-ins as Import
  my history's own rows (`connect/SusImportController.sourceRow` / `bindSource` / `openSource`, GET /api/v1/connect
  `history`) carrying their count once on, the other sources' counts, and a row to Settings ▸ Connections, which keeps
  the sign-ins (linked, not copied); data health (GET /api/v1/graphs/health and /issues, `graphs/SusDataHealth`: each
  source's freshness, warnings, the data problems with their fixes, the graph's counts), which left Graphs. Sections
  and the page's status line are sus `MemoryPage` (a paused or stalled import, a key missing for a source that is on, a source he
  turned on that is behind: "Telegram memory is 8 days behind" when its new data is not in memory yet, "Telegram
  backup is 8 days behind" only when the backup's own last write is old; a source whose import is off is `off` in
  data health and never counts). While the page is on screen it asks the import again every 5 s
  (`SusMemoryImport.LIVE_MS`, stopped on blur and pause): the status row ("Importing · about 2 months left" only while
  something goes in, "Waiting for the next run at 19:00" between runs, "Stalled since 26 Nov" in red with why) and
  four live rows (going in now, last added, speed, next run; values change in place, rows never come or go while it
  runs) from the answer's `live`, `last_episode_at`, `next_run` and `stalled_since` (jagajaga/suslik #11); the
  side menu asks the four again when it opens, at most once a minute (`memory/SusMemoryBadge`), and the page hands it
  what it loads. The badge is on exactly when the page shows a source row under "Needs you" (sus `MemoryHome.badge`
  over `MemoryHome.sourceNeeds`, the rows' own rule; `MemoryHomeTest` guards it): never for the import's pause or
  stall or a source behind only because of it. Demo: `settings/demo-memory-calm` (no badge),
  `settings/demo-memory-attention` (importing; Telegram's import on, its backup behind: its row and the badge),
  `settings/demo-memory-paused` (the same, paused: no row, no badge), `settings/demo-memory-reset` (the start: Telegram's import off), `settings/demo-memory-import-<state>` (also `between-runs`, `stalled`, `subscription-paused`); smoke page `memory`. Tests: `MemoryPageTest`.
- A source's setup (`memory/SusSourceController`, a `SusList` page pushed from a Data health row; sus `MemorySources`,
  GET / PUT /api/v1/memory/sources[/:id], POST /:id/(backup-now|feed-now|remove)): only what the source says it offers,
  each from the answer the list already has (no counting state): the source and how far its memory goes, why it is
  behind and the one fix, memory (feed it or pause it, from what day in Telegram X's date picker, its priority in the
  option sheet, when it runs, Feed now), the backup or sync (on or paused, last run, newest day, WhatsApp's phones,
  Gmail's accounts, Back up / Sync now), what it includes (view only; long lists fold), Gmail's mail filter as its own
  part, "other"'s namespaces each removable, its sign-in (Settings ▸ Connections), a Timeline export sent through a new
  chat's attachment, what is not offered and why, and the danger zone: Remove from memory behind a red confirmation
  naming its episodes. A switch flips at once and goes back on a refusal; the last action's line follows it, asked
  again every 3 s while queued or running. Data health's rows take the source's status from it; a 501 keeps the
  read-only sheet. Fast and offline (`memory/SusSourcesStore`, sus `MemorySourcesQueue`): the last list answer is kept
  with the page cache, so rows and pages show at once and offline ("Offline · updated 5 min ago"); a switch, start
  date, priority, Back up now or Feed now made offline waits in a kept queue, drawn as set and marked "waiting to
  send", and goes out when the server answers again (a refusal drops it and says so); Remove never waits (off offline,
  with a line saying it needs the server). Demo: sus `DemoMemorySources` (a neutral real-shaped answer joined with the
  demo's data health), `settings/demo-memory-source-<id>`, `settings/demo-memory-sources-offline|online`; smoke page
  `memory-sources`. Tests: `MemorySourcesTest`, `MemorySourcesQueueTest`.
- What circles signs (`circles/`, sus `core/circles`): the app signs only what it shows. `Signing` alone turns a change,
  a digest answer or a decision into the lines he reads, and alone makes what `SusCirclesStore.signed` accepts; a change
  with no line, another change than its button's, or a grant under a name the signed log does not have is refused. What
  fits the fingerprint prompt stands in it, the rest on a sheet first (`SusSignSheet`). `Outbox` keeps a signed change in
  the app's files before it is first sent and sends it at launch, on return and when the network is back, until the
  server takes it or refuses it (a 4xx; a server in trouble refuses nothing, and a 401 waits for the next sign-in). What
  is not going through says so with Discard; a decision ends unsent after 24 hours, and a change he takes back (on, then
  off) as soon as he does. An "off" refused as `stale` (the "on" got there, its answer was lost) is signed once more at
  the version the verified log has. A narrowing
  (Stop all, a revocation, Undo, an automatic switch off) also goes straight to the asker page at the same moment, and
  the screen says which of the two has it, and keeps a refusal until he has read it. A server word with a {placeholder} nobody filled is never shown
  (`Circles.filled`). Tests: `AppSigningVectorsTest` (the server's own signed and sealed objects), `SigningTest`,
  `OutboxTest`, `UnfilledWordsTest`, `CirclesScreensGuardTest`.
- Circles' audit keys (sus `core/circles/AuditKeys`, `circles/SusApproverKey`): what the front desk keeps for him is sealed
  to the audit key in force, and every removed device, new recovery code and cancelled one sets a new one. The phone that
  signs such a change draws the seed, keeps it, and wraps it in the same request for exactly the devices and the recovery
  key that go on (`Chains.State.wrapDevices`, `wrapRecovery`); the signed record names the wraps by hash. Each device has an
  X-Wing key-agreement key the chain names by hash, reads its own wraps back after the chain grew
  (`SusCirclesStore.learnKeys`), and keeps the seeds the chain vouches for, so old and new items both open. A device whose
  key is not at hand is left out and named, never a reason to keep a removed one in; a refusal `bad_wraps` is wrapped anew
  once. Tests: `AuditKeysTest` (the server's `devices.json`, then the demo's front desk, which checks as desk-core does),
  `ApproversFoldTest`, `RecoveryWorldTest`.
- Memory ▸ Contours (circles phase 1; `memory/SusContoursController` and the `SusContour*` screens, sus `Contours`,
  `ContoursQueue`; features `contours.review`, `contours.edit`, `contours.floors`, `contours.quote`, `statements.edit`):
  a row on the Memory page only while GET /api/v1/contours answers (a 404, a server without circles, forgets the copy
  and the row). The page's `state` drives the first run (the estimate and "Suggest my contours"; asked again every 3 s
  while `proposing`; the proposal; the floors; the progress bar), then his contours, "Not sorted yet", the links to his
  statements, the source floors and Find items to quote, and the cost line. Screens: the proposal (edited on the phone,
  saved once), a contour (switches, rename, description, merge, split, delete), its review queue and the search over
  its facts (`SusContourReviewController`), source floors, statements, and the add / split form. Thin client: every word
  is the answer's (`title`, `text`, `line`, `label`, `words`; a missing key leaves its button out;
  `ContoursScreensGuardTest`); times only from epoch fields through `When`. Offline: every screen draws the phone's copy
  first; review answers, quotable marks, names, switches, floors and statements wait in `ContoursQueue` (kept with the
  page cache, each with its own Idempotency-Key, drawn at once by the queue's overlays: an answered item leaves at once);
  a preview, asking for a proposal, a description, merge, split, delete or add need the server and are refused offline
  with the cached `words.needsServer`; a description, merge, split, delete or add first shows the server's preview and
  asks with its `confirm`. A stale `version` (409) shows the contour as it is now. Demo: sus `DemoContours` (invented
  data; `settings/demo-contours-<start|proposing|proposal|floors|labelling|ready|off>`), links
  `suslik://memory/contours[/proposal|floors|statements|unsorted/review|<id>[/review|quote]]`. Tests: `ContoursTest`,
  `ContoursQueueTest`, `DemoContoursTest`, `ContoursScreensGuardTest`.
- Connections (Settings ▸ Connections, `app/src/main/java/me/jagajaga/suslik/connect/SusConnections.kt`; sus `Connect`,
  `DemoConnect`; feature `connect.list`): GET /api/v1/connect. Every page that opens a built-in connection goes through
  `SusConnectPage.openConnection` (Google through `openGoogleConnect`, where its setup wizard plugs in). The first run's
  optional "Connect your sources" step (`app/src/main/java/me/jagajaga/suslik/connect/SusSetup.kt`): after a sign-in on the
  sign-in screen, over the chat list, once per server per device and only when GET /api/v1/connect answers; Google,
  Telegram and WhatsApp with what each gives, Connect (the Connections row's own flow) and Skip, "Add a connector…",
  Continue always there. More connectors (docs/API.md "More connectors", `more`; absent on older servers:
  `app/src/main/java/me/jagajaga/suslik/connect/SusConnectors.kt`): the catalog (the built-ins the step does not offer,
  the server's connectors, his own MCP server), a connector's form (`fields`, numbered `steps`, `link`; a `waiting`
  answer brings new fields, as Garmin's emailed code) or its keys in Settings ▸ Secrets, his own MCP server (trust
  warning; "Checking the server…" up to ~2 min), and More Connectors in Connections with Disconnect / Remove. Secret
  fields are taken from the draft and blanked before the request, never kept. Fast and offline: the last answer (no
  sign-ins in it) is kept per server and drawn at once, the app ships the contract's catalog
  (`sus/src/main/resources/connect/more-legacy.json`, states unknown) for a first open, every wait is bounded (20 s to read,
  130 s for a connector's or own server's check, a timeout says so), and out of reach one line says it while Skip and
  Continue keep working. Demo: `settings/setup-connections`, `settings/connectors`, `settings/connector-<id>`,
  `settings/connector-custom`, `settings/demo-connect-offline|online`; smoke page `setup-connect`. Tests: `ConnectTest`,
  `ConnectScreensGuardTest`, `ConnectKeyNamesGuardTest`. The one extension standard (sus `Extensions`): GET
  /api/v1/connect's `extensions`, `accounts`, `destinations` and `backup` (absent on older servers: the fields above),
  read into the schema's kinds (`connect/enums.json`); the bundled catalogue `connect/catalog.json`; both copied from
  the server by `scripts/sync-catalog.sh`. A catalogue row's state is used only before any saved or server answer; its
  icon and name may be used later too. When a server leaves a service out, its sheet says it isn't available as a
  separate service. A read-only row (no way to sign in, no action, not his own) shows its state's word and the server's
  whole text, and only while this visit's last reply has them (`ExtensionSheet.RowVisit`); else "Not confirmed yet". Demo: `DemoExtensions` serves them from the bundled catalogue with one
  state machine per sign-in kind (`DemoConnect.everyKind` lists one `demo-<kind>` extension each,
  `DemoConnect.allBuilt` builds the kinds the server answers 501 for; a catalogue extension the old demo lists starts
  where the old one stands). The screens (`app/src/main/java/me/jagajaga/suslik/connect/SusExtensions.kt`), while the
  server sends `extensions`: Add a service's Services rows are `ExtensionRow` (icon from `iconMaterial`, tile by the
  state's tone, the line from sus `ExtensionSheet.line`), and a connector's sheet (also `settings/connector-<id>`, now
  `settings/ext-<id>`, and from its Memory source) is `SusExtensionSheetController`, whose sections and their order come from
  `ExtensionSheet.sections` (header, sign-in, accounts, what Suslik keeps, runs, memory, backup read-only, settings,
  Turn off / Disconnect / Delete); `SusExtensionRouter` picks one sign-in block per kind (browser, the owner client's
  guided block with `SusLoopback`, device link's QR, the in-app page `SusGoogleWebSignIn` given an address and a cookie,
  token and form fields, keys into Secrets). A 501 `not_enabled` on a sign-in is that block's "not available yet"; the
  page stays. The six built-in connections keep their own pages until their migrations. Demo:
  `settings/demo-every-kind` (`-built`, `-off`). Tests: `ExtensionsTest`, `DemoConnectTest`, `ExtensionSheetModelTest`,
  `ConnectScreensGuardTest`.
- Navigation (`ui/SusNavigation.kt`): a section opened by `SusDrawer.openSection` (drawer rows, section links, Settings)
  is *top-level* (`ViewController.setSuslikTopLevel`): menu button, side menu, and Back opens the side menu instead of
  returning to Chats. Pages below it have a back arrow. A horizontal swipe goes back only in a conversation
  (`MessagesController`, and the recording page while its transcript tab is on screen); on a top-level section it
  opens the side menu, elsewhere it does nothing (Telegram X's `NavigationGestureController` asks `suslikSwipe`). The
  list is pinned by `SusNavigationTest`; `scripts/check-native.sh` fails if Suslik code hard-codes the menu button or
  the Telegram X hooks go. The system Back gesture still goes back on pages in the stack.
- Offline first (`cache/`, feature `cache.offline`; the contract shared with the Mac app and the gateway): every screen
  draws what the phone saved at once and refreshes in the background. `SusCache` keeps each answer per account
  (48 MB, newest kept) with the server's ETag; `SusGet` is a section's GET: the copy first, then `SusFunctions.ApiGet`
  with If-None-Match (a 304 only makes the copy fresh; a server without ETags answers in full). `SusList.api` GETs,
  `SusList.cachedGet` (Notes), Graphs, Memory (import, data health, cap), Connections (`SusConnect.load` with the page's
  sync), Files (its saved pages chained by cursor), a note (opens from its copy), People and Meetings (their own
  `PeopleData` / `MeetingData` copies) all go through it. `SusSync` is the one freshness indicator, a glass capsule
  over the list's bottom left that never moves the rows: hidden while fresh or a refresh is under a second; "Updating…";
  "Offline · updated 5 min ago" when the phone has no network (`SusNet`; asked again by itself when it is back);
  "Couldn't update · Retry" when online but the refresh failed. A page with nothing saved says "You're offline. This
  page hasn't been saved on this device yet." or "The server didn't answer in 15 s." with Try Again instead of a
  spinner. Words and plurals in sus `Freshness` (en/ru, `FreshnessTest`); `SusSyncGuardTest` fails if a screen words
  them or builds its own indicator. The chat list (`SusChatsFreshness` in `MainController`) says how old the chats from
  the engine's `ChatStore` are. Each screen logs its first content once per start ("content <screen>: phone|server,
  N ms after start"). Demo: `suslik://settings/demo-net-<normal|slow|offline|hang>` (the engine's demo server too).
  Every request has a total timeout (`GatewayBackend.clientFor`): a screen's read 15 s (connect 10 s), a change 30 s,
  the gateway's slow reads (a chat's export, a person's dossier) 120 s; uploads and downloads by chunk (60 s with
  nothing read), the live stream by its pings. Settings ▸ Secrets / Connections (`SecretsClient`) the same, and
  meetingsync's `ServerApi.screenReads` / `screenChanges` for People, a person, the map (its `defaultClient` keeps the
  per-chunk timeouts uploads need). Tests: `TimeoutsTest` (a server that never answers ends as a timeout in 15 s).
  Changes made offline wait in the engine's `PendingChanges` (with pins and stars, kept in `suslik-pending-changes.json`):
  a chat's title, archive, mute and unread mark (PATCH, one per chat and field), how far a chat is read (POST …/read;
  before, a read made offline was lost) and the app's own requests (`SusFunctions.QueueRequest`: an Inbox item read or
  dismissed). Each is shown at once (`withPendingChat` lays them over every chat list the server sends meanwhile; the
  Inbox over its reloads), carries its own Idempotency-Key on every try (a 409 "in progress" waits for the next pass;
  one pass at a time), and only a refusal takes it back: the list as the server has it and a message
  (`Notifier.onChangeRefused`, words in `Freshness.refused`). The demo server keeps the key contract (stored answer,
  409, 422). Tests: `ActionsQueueTest`.
- `app/src/main/java/me/jagajaga/suslik/notes/` — Notes (the Obsidian vault, read-only, gateway /api/v1/notes):
  `SusNotesController` (Today with its entry count, folders with sizes, Recent = notes opened on this phone,
  header search = gateway full-text search), `SusNoteFolderController`, and `SusNoteController`, a subclass of
  Telegram X's `InstantViewController` showing a local page: `NotePage` turns the note's markdown into TdApi page
  blocks (title, "Updated … · N meetings", headings, nested lists and tasks, quotes/callouts, code, rules,
  bold/italic/code/links; [[wiki-links]] become suslik://note links that open in place), chips to the person and
  their last meeting (`ui/SusChipsView`), "Linked from". suslik://notes, suslik://note/<path>. Demo: `NotesDemo`.
  Documents in the assistant's workspace (gateway /api/v1/notes/workspace[/file]) open on the same page: "Assistant
  workspace" in the folder's place, no vault parts; a file (`kind` file) has an Open chip (sus `SusFunctions.Fetch`,
  then "Open with…" as a chat's file); 404 file_gone is a "File not found" page. suslik://workspace/<path>; a note link
  with "..", or an absolute path (the bot writes them for its workspace files) goes to the gateway as it is, which maps
  it (sus `SusLink`; the failure's code reaches the screen as `GatewayError`). Demo: sus `DemoWorkspace` (chat "Mutual
  connections"), smoke page `workspace`. Tests: `WorkspaceLinksTest`, `WorkspaceDocTest`.
- `app/src/main/java/me/jagajaga/suslik/map/` — the meetings map: MapLibre under a `DoubleHeaderView` ("N meetings
  in M places", search), clusters in the theme's accent colour, a panel with the chosen place and its meetings in
  chat-list rows; `MapPlaces` (pure, tested) groups places and picks the first view. suslik://map[/person/<id>|
  /meeting/<id>]. Demo: `MapDemo`.
- Thinking steps (`ui/SusThinking*.kt`, sus `ThinkingSteps`): the gateway's live `activity` events (what the bot does
  in a turn: thinking with the model's one-line summary, memory searches, notes read, commands by their human title,
  browsing, helpers, waits — labels sanitized by the gateway) become, in the chat, an incoming-bubble-like element
  under the newest message where the reply will appear: kind icon, the current step with a dithered shimmer
  (`SusShimmer`), elapsed time, chevron; a tap opens the steps so far (icon, label, check / spinner). When the reply
  starts it fades and collapses into a "Thought for 23 s" pill in the same gap, which then stays above the reply
  (finished runs kept in `suslik-thinking-steps.json`, 300 newest); the pill and "Show steps" in the reply's menu open
  the steps in a bottom sheet. Drawn by an `ItemDecoration` of the messages list (offsets make the space, so it
  scrolls with the messages; no extra views). The chat list and header say "thinking…" instead of "typing…" meanwhile
  (`TdlibStatusManager` asks `ThinkingSteps.isThinking`). Never messages, never notifications. Demo:
  `suslik://settings/demo-thinking[-expanded][-sheet][-at-<ms>]` (live, or frozen at ms into the 10.8 s demo turn).
- Deep glass (`ui/glass/DeepGlass`), the default look: four built-in themes (`Deep Green`,
  `Deep Green Light`, `Deep Blue`, `Deep Blue Light`, picked as a pair in Settings → Themes; the classic themes stay in the
  same list). An account moves once on update (`TdlibSettingsManager.suslikMigrateToDeepGlass`), keeping light or dark; a
  custom theme stays. `GlassWallpaper` draws one opaque ARGB_8888 bitmap at the screen's real pixels, rendered once on a
  background thread (`WallpaperPixels`: lobes in floats, ±½-level interleaved-gradient dither; JVM-tested for rings, one
  level of noise and 4.5:1 text), then a textured quad a frame; the first draw waits for a render in progress, so no blank
  first frame. `GlassPages` connects it: `FillingDrawable` page backgrounds are the wallpaper, rows of cards paint nothing,
  and cards, the chat list's sheet and bubbles are real panels with `GlassShadow.drawNine` shadows. With glass off the
  wallpaper stays and rows, bars and the composer are opaque in the theme's colours. Bot text (`TGMessage.isSuslikPlain`:
  every `TGMessageText` from the bot except a forward) keeps all of the bubble's layout and draws no fill, with reading
  typography (`Text.FLAG_SUSLIK_READING`: taller lines, a blank line is an 8 dp gap, inline code a chip); `ui/SusAnswerRow`
  on the answer's last message carries copy, reply, read aloud (Android TTS), share, ⋮, Sources and the time, and waits for
  the reply to finish (`TdFactory.isStreaming`). `ui/SusSources`: `[title](suslik://meeting|inbox|note|person/…)` links
  become chips; the gateway sends no list of sources. The composer has two levels (`GlassComposer(twoLevel)`).
  Demo: `suslik://settings/demo-reading`, `settings/theme-blue-night`, `theme-blue-light`, `theme-classic-night`.
- Interactive cards (the gateway's `suslik/docs/API.md` "Interactive cards"): a bot message's `card` is
  parsed into sus `Card` and kept on the message; `CardMarkup` turns it into the message's reply markup, so it travels
  through Telegram X with the message and an answered card arrives as an ordinary edit. `buttons` is Telegram X's own
  inline keyboard (callback data `sk:<card>:o:<option>`, link options as URL buttons; answered: "✓ Yes" in the primary
  style, the others dimmed, a tap says "Already answered"); the engine answers it in `GetCallbackQueryAnswer`. Other
  kinds travel as a one-button marker with the card JSON, and `TGMessage` draws `ui/cards/SusCardBlock` under the
  bubble instead of a keyboard (height, draw and touch next to the inline keyboard): a glass card with Telegram X's
  checkbox / radio / toggle (`CheckBoxView.drawStatic`, `RadioView.drawStatic`, `TogglerView.drawStatic`). The card is
  a message at full height, never a panel or a sheet: a checklist of more than 10 shows 8 rows and
  "Show all N", which unfolds the rest in place and keeps the card's top still (`CardFold`, `TGMessage.onSusCardResized`);
  an answered card is its title and "✓ answer · date", a checklist with "Show the list (N)" read-only; form fields edit through
  Telegram X's input alert and the date / time pickers (`SusCardInput`). What is picked is `CardDraft` (validation,
  min/max, counts, summary, answer body), kept per card for the process. `SusFunctions.AnswerCard` posts the answer
  with a client id derived from the card and the answer (a retry is the same request), retries network failures and a
  restarting gateway, and applies the frozen card + the owner's answer message; a 409 shows the card as answered first.
  The card's text (and a `buttons` card's title: no card is drawn around a keyboard) ends the message's own text as a
  quote (`CardText`, in `TdFactory`): Markdown, every paragraph, selectable and copied with the reply; once answered
  with an edited draft, the text that was sent. The glass card keeps its title. A draft reply (telegram-chats' Send /
  Edit / Skip, `Card.draftSend`): Edit's data is `sk:<card>:e:<option>`, and `TGInlineKeyboard` opens the draft in the
  input alert (`ui/cards/SusCardEdit`) instead of answering; its Send answers `send:<draft>` with `text`, which tgreply
  sends instead of the draft.
  Tests: `CardTest`, `CardEngineTest`, `CardFoldTest`, `CardTextTest`; demo: `suslik://settings/demo-cards-<checklist|confirm|choice|form|answered|pick|draft|draft-edit>`
  (`DemoCards`, one chat per card kind).
- Meeting chats: a chat made by "Discuss" shows its meeting in Telegram X's pinned-message bar
  (`ui/SusMeetingBar.kt`, `PinnedMessagesBar.setSuslikEntry`); tapping opens the recording.
- `app/src/main/java/me/jagajaga/suslik/settings/` — Settings, Telegram X list pages (`SusList`).
  Sections: account, server, passkeys, devices; notifications (push status); chats appearance;
  meetings (owner only: recordings folder, upload network, shrink — meetingsync-core `Prefs`);
  storage (cache, auto-download); updates (version, check, automatic mode); sign out. There are no
  other settings screens; the drawer only links here. The memory import is on the side menu's Memory page, not here.
- Widgets, mini-apps in chat (the gateway's `suslik/docs/API.md` "Widgets"; OpenClaw's own `show_widget` only renders in its own UIs): a bot
  message's `widget` is parsed into sus `Widget` and travels as its reply markup, one marker button, like a card;
  `TGMessage` draws `ui/widgets/SusWidgetBlock` under the bubble (glass card, title, full-screen button, the page's area)
  and the adapter gives that message a `MessageViewGroup` row (`needSusWidgetRow`, re-bound when a widget arrives on a
  message already in the list). `SusWidgetHost` keeps **one live page**: when the list is idle, the most visible card (at
  least half on screen) gets a `SusWidgetWebView` as a child of its row, so it scrolls with the row in the same frame; it
  goes when the row leaves, the chat closes or another goes live. Every other card shows a snapshot of its last look (per
  theme, on disk, taken ~1 s after the last touch). The first page is created only then, never at app start. The
  document comes from `GET .../widgets/:id` (sus `GetWidgetDocument`), cached by hash. Height: preferred, default 420 dp, at
  most 62% of the screen, so that some chat is always left to grab: a drag that starts in the live page stays in it, and never starts a back swipe or swipe-to-reply (NavigationGestureController and MessageView ask `SusWidgetHost.ownsTouch`; smoke page `widget-swipe`).
  Full screen (`SusWidgetController`) moves the same page, without a reload. Demo: chats "Sudoku" and "Widget sandbox",
  `suslik://settings/demo-widget[-probe|-frames|-bot]`, smoke pages `settings/demo-widget`, `widget-flow` (real taps, drag, scroll, restart, full
  screen, send), `widget-probe`, `widget-frames`. The chat "Bot sudoku" holds a document the real bot wrote, unchanged.

  **Sandbox.** The HTML is bot generated and may carry untrusted content. `SusWidgetWebView` is the only WebView in Suslik's
  code (`scripts/check-native.sh` fails on any other, on a new one in Telegram X's files, and when a line below is lost);
  rules are in sus `WidgetPolicy`, pinned by `WidgetTest`, and proved on the emulator by the probe page:
  - Network: every request goes through `shouldInterceptRequest`, which answers the document and gives a 403 to all else;
    network loads are blocked in the settings; the header CSP is `default-src 'none'`, inline code only, `connect-src`,
    `frame-src`, `worker-src`, `form-action`, `base-uri` none, `webrtc 'block'`.
  - Origin: a host per widget (hash of the id, under `.invalid`) and CSP `sandbox allow-scripts allow-forms`: an opaque
    origin, so no cookies, localStorage, IndexedDB or caches of any origin, and popups, modals and top navigation off.
  - Files and devices: file and content access off, geolocation denied, every permission request denied, no file chooser;
    a `Permissions-Policy` header turns off motion, orientation and other sensors, which no permission guards in a WebView.
  - Bridge: `suslikNative` is hidden in the page's first script and has exactly three methods. `save`/`load` work on this
    widget's `WidgetState` (a 200 KB map in `files/widgets/<hash of id>/state.json`; ids and keys never make a path).
    `send` only counts within 4 s of a real touch on the view, and opens a sheet: Send, Edit before sending (to the
    composer), Cancel. Sent: `POST .../widgets/:id/result`; the bot gets it marked as the widget's data, not an instruction.
  - Links: only http(s) on a tap, after a sheet naming the host, in the system browser. Everything else (`file:`,
    `intent:`, `suslik:`, script redirects, sub-frames) is refused. A crashed renderer costs that page only (`onRenderProcessGone` returns true, the host destroys the view; full screen goes back to the card, which says "tap to start it again"), never the app: smoke page `widget-crash` kills it for real through `demo-widget-crash`.
  - Names: a link element (`rel=dns-prefetch`, `preconnect`) resolves its name past the CSP and past `shouldInterceptRequest`
    (measured: the probe's names were in the Android guest's capture), so a page could spell data into a DNS query. None can
    be made: links are rewritten when the page is composed, the CSP's Trusted Types send every HTML string through GUARD's
    default policy, which drops them, the DOM calls are replaced and XML parses as HTML. `X-DNS-Prefetch-Control: off` for
    anchors. The probe tries every route with its own name; smoke checks the guest's capture against a fresh control name.
  - WebRTC and frames: no header stops WebRTC (measured: STUN packets leave a `srcdoc` frame under `webrtc 'block'`), and a
    frame would hand a page a fresh copy of what was removed. So sus `WidgetPolicy.GUARD` runs at document start in every frame
    (`WebViewCompat.addDocumentStartJavaScript`; no support for that means no widget) and first in the page: WebRTC, WebTransport,
    battery and vibration go, frames are removed as they appear (also in shadow roots), and any frame that loads has no bridge.

- `app/src/main/java/me/jagajaga/suslik/meetings/` — Meetings (native, Telegram X components):
  `SusMeetingsController` (chat-list rows, newest recording first, this phone's upload on top with its ring),
  `SusRecordingController` (a `ViewPagerController` whose header is the recording's cover with title, "date ·
  length · place" and a play button; it collapses as the summary scrolls or another tab comes in; tabs SUMMARY /
  TRANSCRIPT / PEOPLE / NOTES in `RecordingPages.kt`), `SusVoiceNaming` ("Who is Speaker N?" popup with the
  sample's real waveform), `SusMeetingPlayer` (MediaPlayer on the gateway proxy with the session). The transcript is
  Telegram X's own `MessagesController` on a read-only *local chat*: `sus` `LocalChats` (via
  `SusFunctions.PutLocalChat`) serves a basic group whose members are the speakers and whose outgoing messages are
  the owner's lines; Telegram X then renders names, colours, avatars, selection, copy and share as in any chat.
  Hooks: line tap seeks (`MessageView` → `SusTranscript.onLineClick`), speaker tap names the voice or opens the
  person (`TGMessage`), times show the offset into the recording (`TGMessage.genTime`), no composer and no ticks
  for local chats; Reply quotes into the meeting's discussion chat. Demo data: `MeetingsDemo`. Data: meetingsync-core's `ServerApi` through
  the gateway's `/api/v1/meetings` proxy to the meetings service (`suslik/meetings` in the suslik repository;
  meeting-sync's Compose UI module is gone), and
  `SusUploads`: meetingsync-core's folder watcher + resumable uploader for this phone's recordings
  (one upload at a time, foreground worker, adaptive chunks, 409 resync, shrink only on slow links). Off until
  turned on in Settings → Meetings. A new recording is noticed by independent paths that all start one expedited
  scan (`Monitor.kick`): the MediaStore content trigger (a JobScheduler job: deferred in Doze and by standby
  buckets), a MediaStore `ContentObserver` while the process runs (`MediaWatch`), the app coming to the front
  or its process starting (`SusNotifier` → `SusUploads.onForeground` → `Monitor.onForeground`: at once on a
  background thread, waiting and partial uploads queued again without WorkManager's backoff, then every unsent
  recording queued as expedited work; CI: app stopped, opened → first upload request in 5–8 s), a 15-minute sweep. The scan waits the 60 s settle time inside the
  same run (`WatchPlan`); before, it scheduled a delayed ordinary job, which a battery-optimised background app got
  minutes to hours later. Turning uploads on asks for the battery exemption
  (REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, one-line reason); the "Background activity" row shows the state and opens
  the request or the app's system page (Samsung: plus a hint for "Never sleeping apps"). "Upload instantly — keeps a
  small notification" runs `SusConnectionService` for uploads (`UploadPower.serviceWanted`), so the observer sees a
  recording at once even in Doze; never on without that switch. The device diagnostics carry `uploads`: the
  watcher's timeline (`WatchLog`: wakes by source, last scan / enqueue / worker run / request, saved → found and
  saved → request seconds), standby bucket, background restriction, battery optimisation, Doze; counts and times
  only. Tests: sus `UploadPowerTest` (the folder watcher itself has no JVM test here); emulator: smoke page `uploads`
  (`.github/scripts/upload-latency.sh`, Doze forced). A worker started in a cold process
  starts the engine to load the stored session. The tus upload id is the file's SHA-256, so the
  server stores a recording once and another uploader of the same file continues a partial upload.
- `app/src/main/java/me/jagajaga/suslik/people/` — People and a person's page, native (Telegram X parts):
  `SusPeopleController` (SusList: "Voices to name" row, letter headers, BetterChatView rows with
  coloured initials, header search over the list and the people registry), `SusVoicesController`
  (unnamed voices: the naming sheet), `SusPersonPicker` (who a voice is, picked like a contact in Telegram X's "New
  message": the search field is the header, the voice's suggestions with match % and "It's me" on top, the people
  registry searched as you type — names in any script, other names, emails, phones; ranking in `PersonSearch`, exact
  name or other name first, then prefix, then contains — and "Create new person “…”" at the bottom; the pick names the
  voice with the registry `person_id`, so it links to that person. Every naming path ends here: the sheet's "Someone
  else…" from a transcript speaker, the PEOPLE tab or Voices to name, and the person page's Edit → "Name this voice" /
  "This voice is someone else…"), `SusPersonController`
  (ComplexHeaderView header that collapses with the visible tab, header-coloured ViewPagerTopView tabs
  INFO / MEETINGS / CHATS / NOTES over an RtlViewPager of SettingsAdapter lists; chat button opens the
  chat about the person, bound to their recordings via POST /api/v1/discussions; ⋮ → Edit renames and
  adds/removes other names, `SusPersonEdit`). INFO's voice section lists the samples the voice is built from (each
  plays in its row with its real waveform; tap beside the play button: Listen, Open the meeting, "Not <name>"
  (counter-example), split off as a new voice, move to another voice), then "Same voice as…" (merge) and "Not the same
  as…" through a Telegram X list page of voices (`SusVoiceActions`, pure rules in `VoiceSamples`). Every voice change
  (a pick, "It's me", a suggestion, merge, split, "not them") opens `SusVoiceProgress`: a Telegram X bottom sheet
  following the meetings service's voice task (`POST …?async=true`, polled at `GET /v1/voices/tasks/<id>`): saving → learning
  from N samples → searching other recordings (k of N voices, the similar ones listed with their %, each "same person" /
  "not them" / open) → updating K transcripts, Telegram X's progress circle on the running step; it collapses to a
  summary, refreshes the screen it came from plus People and the person page (`VoiceTaskEvents`), keeps going when
  closed (a toast says how it ended) and offers "Try again" on errors. State and wording in `VoiceTask.kt` (JVM-tested).
  Demo: `?tab=progress[-done|-failed|-live]` on a recording link. Data: meetingsync-core
  `ServerApi` through the gateway proxy, notes from /api/v1/notes/person, chats by TdApi.SearchMessages;
  demo data in `PeopleDemo`. Links suslik://people[/voices], suslik://person/<id>[?tab=].
- `app/src/main/java/me/jagajaga/suslik/notify/` — message notifications per chat (tap opens
  the chat; one per reply, cleared when read elsewhere) and how replies reach a closed app:
  - **Google push** (`FirebasePushTransport`, `SusFirebaseService`, `SusPush`): the gateway
    sends a high-priority, data-only push with no content (`kind`, `chatId`, `messageId`); the
    app wakes the engine (`SusFunctions.PushWake`), which fetches the chat list over HTTPS and
    notifies. No foreground service; the live WebSocket is closed 30 s after the app leaves the
    foreground. Only Firebase Messaging is linked (no Analytics); it is configured by hand from
    `app/google-services.json`, which the build server writes from the
    `GOOGLE_SERVICES_JSON_BASE64` secret and which is never committed. Builds without it have no
    push.
  - **Background connection** (`SusConnectionService`, fallback for phones without Google Play
    services or when the gateway has no push): a quiet foreground service keeps the WebSocket
    open; boot receiver restarts it.

## Removed

Phone login and Telegram intro, calls (WebRTC/tgcalls native code, the Calls tab and its
button), contacts (sync prompt, contacts permission), location, the bot START button and
the "bot" subtitle (a chat with the bot has no subtitle at all: the title sits centred in the bar, and only live
states show under it — "typing…", the connection while it is not up; `ui/SusChatSubtitle`), Telegram settings/profile pages (replaced by Suslik's own), message actions the
server can't do (Telegram forwarding, translate, report, reactions…), attachment kinds other than
files and photos, Telegram X's attach sheet and gallery grid (the "+" opens the system pickers) and round video messages
(the mic records voice only), every user-visible "Telegram" string, TDLib and OpenSSL native builds, legacy
flavors. Telegram-only requests (stickers, channels, groups, contacts,
stories, Premium, payments…) are answered with a quiet "unsupported" error and their entry
points are not offered.

## APK size

The per-push build is not minified (R8 runs nightly) but compresses dex and native libraries
(`useLegacyPackaging=true` in `gradle.properties`, so `extractNativeLibs=true`), and uses
no Compose (removed with the last Compose screens). 108.9 MB → 38.3 MB (icons trimmed) → 35.8 MB (Google
libraries removed) → smaller again without Compose; the build job's "APK size" step reports the current size in
the run's summary.

## CI

Every job runs on self-hosted runners on the project's Linux CI build server (runner label `suslik-linux`); while the
repository is private there are no GitHub-hosted runners. Every self-hosted job is limited to this repository's own
branches, never a fork's pull request, and the APK builder runs no pull request at all (`scripts/check_workflows.py`,
run by the safety guards).

- `ci.yml`: every pull request and every push to `spike`/`main`, behind one check, **CI verdict** (the one to require
  on `spike`: every job that had to run passed, and none that had to run is missing). `scripts/ci-changes.py` decides
  what runs and writes why in the run's summary: the safety guards always (gitleaks, the workflow guard, the tests of
  `ci-changes.py`, of the release job and of the setup-link intent filters); the engine tests
  (`scripts/engine-tests.sh`, 6 JVMs side by side), the source guards (`check-native.sh`, `check-features.sh`), the
  APK, the minified build (R8 rules, versions; also nightly and by hand) and the launch smoke (`.github/scripts/`)
  only when the change touches them. A pull request never runs on the APK builder: its verdict waits for the
  builder's run of its head commit, which its branch's push started. A newer push cancels the run of the one before.
  With the repository variable `USE_BUILDER` off, `ci.yml` builds the APK itself (job "APK (CI runners, build server
  off)") on the same runners.
- `android-builder.yml`: builds a branch's push (when it changes the APK) and, called by `ci.yml`, `spike`/`main`, on
  the CI build server (toolchain set up by `.github/builder/setup-builder-linux.sh`; persistent checkouts in build
  slots, a build takes the slot that last built its branch (`.github/builder/workspace.sh`); warm Gradle daemon, local
  build cache, configuration cache and ccache). Each build goes to the draft release `emulator-apk-<branch>`
  (`.github/scripts/drafts.py`: the upload is retried and checked, a draft left without its APK is deleted); a build
  for `spike`/`main` also hands its APK to the gate as the run's artifact `built-apk`, so the gate always runs the APK
  its own run built.
- `drafts.yml`: deletes CI's draft releases (`emulator-apk-*`, `captures-*`) once they are a day old, and a branch's
  as soon as the branch is deleted; never a published release, `spike`'s or `main`'s APK draft, or the drafts of a
  branch with a run in progress.
- On `spike` and `main` the launch gate (in `ci.yml`) then runs the APK of that commit on the build server's x86_64
  KVM emulator (`smoke.sh` with `SUSLIK_GATE=1`: the chat list must appear and a chat must open; then
  `offline.sh`: every main screen, opened once online, is cold-started with the demo's network down, failing at once
  and hanging until the timeout, and must show its saved content from the phone within the cold-start budget, no
  "Loading…", and the freshness indicator's "Offline · updated …" / "Updating…"). Its parts run side by side, one
  emulator each (a job matrix; `SUSLIK_GATE_PARTS`: the launch checks, the four sent-photo passes, the offline screens
  in two halves), each booted from its runner slot's boot snapshot (`emulator-slot.sh`, made once by
  `emulator-snapshot.sh`, never saved over). Only a gated APK
  goes out, and only as a GitHub release: the release job checks it is signed with the release key
  (`.github/release-cert.sha256`) and makes the GitHub release `v<version>` with `suslik.apk`, `SHA256SUMS` and
  `update.json` (version, SHA-256, size and Changelog notes) as a prerelease: the upstream channel, never marked
  latest. `promote.yml` (by hand) makes an existing prerelease a full release marked latest, without a rebuild: the
  stable channel. Every Suslik server fetches the newest release of its channel (prereleases only on upstream) and
  serves it as `/app/version.json` and `/app/suslik.apk` for the in-app updater. The setup page's download is
  `releases/latest/download/suslik.apk`, the stable one. The server's `/.well-known/assetlinks.json` names the same
  release certificate (link handling and passkeys). A hung app fails the gate, so it is never released.
- Suslik Exp, the experimental app: the branch `experimental` is `spike` plus experimental features, merged up from
  `spike` by `experimental-sync.yml` every morning, by hand, and on a push to `spike` once spike's oldest commit that
  experimental lacks is 20 hours old (GitHub fires the schedule late or not at all; a merge or a fast-forward, never a
  force push; a conflict opens an issue). Its pushes build `-PsuslikApp=exp` (`app/build.gradle.kts`): a separate app installed next to Suslik, with
  Suslik's application id plus `.exp` (its own data; every provider authority is `${applicationId}.…`, checked by
  `scripts/manifest_check.py`), the name "Suslik Exp" and the launcher icon with an orange EXP badge
  (`app/src/exp/res`, drawn by `scripts/exp-icon.py`), signed with the same key. Every branch build makes it too. It is
  gated like Suslik and released by the job `release-exp` as the prerelease `exp-<version>` (never latest, never
  promoted) with `suslik-exp.apk`, `SHA256SUMS` and `update-exp.json` (the fields of `update.json`): never Suslik's
  file names, so stable and upstream servers never take it, and an experimental server reads only `exp-` releases.
  The self-update installs only an APK of its own application id, so neither app ever installs the other.
- `emulator.yml`: manual captures on the same self-hosted emulator, jobs in parallel; the screenshots go to the draft
  release `captures-<branch>`. `.github/scripts/captures.sh <branch> "<pages>" [outdir]` starts it from `spike` for a
  branch's newest APK and unpacks the screenshots.
- Google push needs `app/google-services.json`, written at build time from a repository secret and never committed
  (`.gitignore`, `.gitleaks.toml`). The Firebase client values in it are public by design: they end up in every APK.

Every workflow (generated from its header comment and triggers by `scripts/docs_check.py --write`; CI fails when it
is out of date):

<!-- generated:workflows -->
| Workflow | Triggers | What |
|---|---|---|
| `android-builder.yml` | push, workflow_call, workflow_dispatch | Fast dev build on the project's Linux CI build server (the repository's runners there, label suslik-linux; toolchain set up by .github/builder/setup-builder-linux.sh): the checkouts are kept between … |
| `cancel-closed.yml` | pull_request | A pull request that is merged or closed stops its CI at once. |
| `ci.yml` | pull_request, push, workflow_dispatch, schedule | Every pull request and every push to spike, main or experimental: one run, one verdict (the job "CI verdict", the only check a merge into spike needs to wait for). |
| `dependency-submission.yml` | push, workflow_dispatch, schedule | Submits the Gradle dependency graph of spike to GitHub, so Dependabot alerts (and Dependabot's security updates) cover the libraries the app builds with. |
| `drafts.yml` | schedule, delete, workflow_dispatch | Deletes CI's temporary draft releases (emulator-apk-&lt;branch>, captures-&lt;branch>[-&lt;tag>]) so they do not pile up: a branch's drafts as soon as the branch is deleted, the rest once they are a day old … |
| `emulator.yml` | workflow_dispatch | Runs the arm64 APK of a branch's newest build-server run (draft release "emulator-apk-&lt;branch>") on an x86_64 emulator with ARM translation (KVM, on the CI build server's runners), in the offline … |
| `experimental-sync.yml` | schedule, push, workflow_dispatch | Merges spike into experimental (the branch of Suslik Exp, the separate experimental app: spike plus experimental features) every morning and by hand, so the experimental app never falls behind Suslik. |
| `promote.yml` | workflow_dispatch | Makes an existing prerelease (the upstream channel: every gated build ci.yml releases) the stable release: a full release marked latest, so .../releases/latest/download/suslik.apk and every server on … |
<!-- /generated:workflows -->

## Testing

- `sus` unit tests (`EngineFlowTest`, `MarkdownTest`): the TdApi conversation against the demo.
- `.github/scripts/smoke.sh`: on the CI emulator, signs in to the offline demo with the `suslik://demo-sign-in` link
  (no typing: adb text input on the emulator garbles it; the link only acts on the sign-in screen), captures every
  native screen by deep link in light and Night Blue at two widths, and checks the app neither crashed nor exited;
  screenshots, UI dumps and logcat go to the draft release `captures-<branch>`. Page token `failed` runs
  `.github/scripts/failed-send.sh` (failed bubble, its menu, Copy to the clipboard, Resend, automatic retry, kept across a kill).
