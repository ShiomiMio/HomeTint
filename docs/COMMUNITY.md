# Community libraries and the community server

**English** · [简体中文](COMMUNITY.zh-Hans.md) · [繁體中文](COMMUNITY.zh-Hant.md) · [日本語](COMMUNITY.ja.md)

## 1. Network access and switch

Community libraries are on by default and can be switched off under Settings › Community libraries.

- When they are off, the community entry is not shown and the app does not connect to community servers to check for
  updates; libraries installed from the community keep working.
- Apart from the community, the app connects to GitHub when the About page is opened, for the list of contributors and
  their avatars (at most once a week), and to check for a new version of itself: when the app is opened, at most once a
  day, unless that is turned off in Settings, and when you check. The changelog comes from shiomi.moe, and a new version
  is downloaded from GitHub only when you install it; see the [privacy policy](PRIVACY.md).
- From Android 10, when an app that requests permissions hides its launcher entry, the system adds an "App info" icon
  to the launcher, unless the system setting `show_hidden_icon_apps_enabled` is 0 (the LSPosed manager has a switch for
  it).
- Building: `gradlew distApk` produces `dist/HomeTint-v<version>.apk`. The server the app connects to by default is
  set by `hometint.communityServer` in `gradle.properties`; if it is empty, users have to add a source themselves.

## 2. How users use the community

On the Icon libraries page, tap + → Community libraries.

- **Source**: the address of a community server. Several sources can be added (`https://` only) and switched between.
- **Browsing and downloading**: tap a library → Download. Once the download finishes, the file's size and SHA-256 are
  checked against the catalogue; then the import preview opens, and the library is installed after confirmation.
- **Signing in**: uploading, deleting and reporting require signing in with a GitHub account. The app opens a browser;
  after you confirm on GitHub's page, the browser brings you back to the app to complete the sign-in.
- **Uploading**: on the Icon libraries page, tap a library → Upload to community. A licence must be given, and the
  library is public as soon as it is uploaded. Uploading the same library again updates its version in the community.
- **Reporting and deleting**: you can report other people's libraries (Copyright infringement, Inappropriate content,
  Doesn't work, Other) and delete libraries you uploaded. A library reported by enough different users is hidden first,
  until an administrator deals with it.
- **Likes and bookmarks**: once signed in, you can like other people's libraries (only the total is public, and you
  cannot like your own) and bookmark them (only you can see your bookmarks). The catalogue can be sorted by Newest,
  Most liked, Most downloaded, Best rated or Name, or show bookmarked libraries only.
- **Wishing well**: once signed in, you can wish for an app's icon in someone else's library, from the library's page
  or from the wishing well in the community. Type the app's name or choose an installed app. If the library already
  has the app, you are told so and can still wish. Only you see your wishes; the author sees which apps were wished
  for and by how many people, never by whom. When a new version brings a wished-for app, the author is asked whether
  the wish came true, and only their answer changes its status. Authors can also mark wishes as planned, came true or
  not planned, delete them, report one, or stop taking wishes for a library. When declining, they can say why; the
  wishers see it and can report it. The author can copy the list or export it as CSV, and can answer on the website
  too.
- **Feedback**: once signed in, tell the author of someone else's library about a problem, from the library's page or
  its menu: with its icon for an app you choose, or with the library as a whole. The author reads it but not who wrote
  it, and marks it as fixed or won't fix, deletes or reports it, or stops taking feedback for a library. "Feedback" on
  the You tab shows what became of yours. When a new version changes the icon for an app with open feedback, the
  author is asked whether it is fixed. When marking feedback as won’t fix, they can say why; its writer sees it and
  can report it. The author can answer on the website too.
- **Search**: the search bar at the top searches names, descriptions (in every language), authors, uploaders and
  licences, with name matches first. The search runs on the device over the downloaded catalogue, and search terms are
  not sent to the server; they are compared as plain text only (not as regular expressions or query syntax), using at
  most the first 100 characters and 8 words, and ignoring case, full-width/half-width differences and invisible
  characters.
- **Support**: authors can add ways to support them in their account (https web pages such as 爱发电, Ko-fi or GitHub
  Sponsors, blockchain addresses, or payment codes), shown next to their libraries and on their author page. When a
  payment code image is added, the app first looks for a standard QR code in it on the phone: if it finds one, only the
  QR code's text (such as a payment link) is uploaded, not the image, and the app and the web pages draw the QR code
  from that text; if it finds none, the image is uploaded. HomeTint handles no money.
- **Profile pictures**: users' profile pictures are shown next to libraries, on author pages and in the author list.
  The default is the GitHub profile picture; a user can instead upload a picture in their account (the app first crops
  it to a square and shrinks it, to at most 1 MB), or show none (the first character of the name is shown).
- **Privacy**: each source's privacy policy is on its `/privacy` page (content in [PRIVACY.md](PRIVACY.md)).
  Before the first sign-in to a source, the app asks the user to read and agree to it. From the account menu, users can
  export their data or delete their account: the account is hidden at once and deleted permanently after 14 days; until
  then the deletion can be cancelled, and signing in again also cancels it.

## 3. Security and privacy

### The app

- Connects only to https addresses (the only exception is 127.0.0.1 on the device itself, for a local test server);
  sign-in credentials are sent only to the source itself and never follow a redirect to another address.
- Sign-in follows RFC 8252 and PKCE (RFC 7636): the app generates a random verifier on the device, stores it encrypted
  and sends only its SHA-256 to the server; after confirmation on GitHub, the browser returns to the app with a one-time
  authorisation code (through the app's own link scheme, that is, its package name), and the app exchanges the
  authorisation code and the verifier for a sign-in credential. The verifier never appears in a URL, and the
  authorisation code is useless on its own. Even if you confirm in your browser a sign-in link that someone else sent
  you, the authorisation code returns only to your own phone, and since your app did not start that sign-in, it
  rejects it and tells you so.
- The sign-in page belongs to the first browser that opens it (a cookie for this site only: named `__Host-ht_login`
  when `publicUrl` is https, Secure, `Path=/`, without Domain, so no other site or subdomain can set or overwrite it;
  `ht_login` in local http testing); opening it in another browser, or completing the callback in another browser, is
  refused. Right after reading the GitHub user name, user number and account registration time, the server revokes the
  whole authorisation (the registration time is used only to decide whether the account was registered at least
  `seasonedDays` days ago, and is not kept), so no HomeTint authorisation remains in the GitHub account, and every
  sign-in asks again.
- Text in the catalogue is cleaned and limited in length; addresses must be https or the source itself.
- A downloaded file must match the size and SHA-256 in the catalogue, or it is discarded at once; then, like any
  imported library, it goes through every format and security check, and every image is redrawn.
- The app never handles GitHub passwords or tokens. The session credential issued by the server is stored encrypted
  with a key in the Android Keystore.
- When community libraries are installed, once a day in the background (when a network is connected and the battery
  is not low) the app fetches the catalogues of the servers those libraries come from, to check for updates; for
  libraries with "Update automatically" on, new versions are downloaded and installed in the background, on a network
  that is not metered. Over a metered network, a library larger than 64 MB is downloaded only after you confirm.
  Otherwise, it goes online only when a community page is opened or when you choose to upload. It collects no usage data.
  Requests for the catalogue carry only the `HomeTint/<version>` identifier and no personal information.

### The server

- Uploaded zips are checked with exactly the same code as in the app (the `:format` module): paths that escape the
  archive are refused outright, and a zip in which the same name appears twice (`\` and `/` count as the same) is
  refused as a whole (`unsafe_paths`: what is checked and what is read might not be the same file); names, sizes and
  image dimensions are limited; icons that aliases add for other apps total at most 40000 (counted as the most that
  could be added on any phone; beyond that, 413 `too_large`); the zip must have an information file, a name, a
  licence and at least one icon. The server decodes and runs nothing in it and stores it as it is.
- Limits: 25 MB per file, 200 MB of total space per person, 10 uploads per person per day, and request rate limits per
  client (IPv4 by address, IPv6 by /64; web sign-in at `/sign-in` is counted separately from app sign-in) (all
  configurable). A zip that someone else has already made public (or that was public and has been hidden) cannot be
  uploaded again (409 `duplicate`); a zip identical to someone else's "Only you" library is accepted as usual (refusing
  it would tell the uploader that someone had uploaded it privately), and the two libraries share one file, but at most
  one library with the same content can be public (making the other public returns 409 `duplicate`). When one of your
  own libraries already is this zip, uploading it again as a new upload only changes that library's visibility; as a
  new version of another library (uploaded or taken from a GitHub repository), it returns 409 `duplicate`, and neither
  library changes.
- Downloads: each signed-in user can download at most `userDownloadMbPerDay` (default 1024 MB) and 500 libraries a
  day; all downloads together are capped at `downloadGbPerDay` a day (default 80 GB, which leaves room for web pages
  and images within 3 TB of traffic a month), of which signed-out visitors together get `anonymousGbPerDay`. Beyond
  that, 429 `rate_limited` is returned (if signed-out visitors have used up only the signed-out allowance, 401
  `signed_out` is returned, prompting sign-in). Only bytes actually sent count: HEAD requests, refused requests and the
  part of an interrupted download that was never sent do not. The site-wide total is kept in `dataDir/traffic.json` and
  is not reset by a restart; per-address and per-person counts are kept in memory only.
- Load: 64 requests are handled at once, with at most 256 queued and at most 400 connections; connections beyond that
  are closed at once. Each client can have at most 8 requests and 3 library downloads at once (24 site-wide); images
  requested without a body (icons, previews, profile pictures, payment codes) are counted separately, at most 40 at
  once (48 site-wide). Beyond that, 503 `busy` is returned at once (with `Retry-After: 10`); the web pages request a
  refused image again, twice at most. Request headers are limited to 32 KB; a request not received in full within the
  time limit (the largest file at 32 KB/s plus 2 minutes, at least 5 minutes; about 15 minutes for 25 MB) and a
  response read too slowly (time limit computed from the largest file at 16 KB/s) are cut off; for a refused request,
  its body is not read any further and the connection is closed at once. Web forms check the sign-in before reading
  the body, which is limited to 2–24 KB depending on the kind of form (appeals 24 KB, profile 16 KB, administrator
  actions 12 KB, reports 8 KB, all others 2 KB). These JDK parameters can be overridden with `-D`
  (`sun.net.httpserver.maxReqTime`, `maxRspTime`, `maxReqHeaderSize`, `drainAmount`, `jdk.httpserver.maxConnections`).
- An upload can be set to "Only you": it is not listed in the catalogue, others cannot like, bookmark or report it, and
  it is deleted with its file once it has been "Only you" for `privateDays` (default 30) days in all: making it public
  stops the count and making it "Only you" again carries on from where it stopped (409 `private_used_up` once nothing
  is left); a new version keeps the count. Such uploads count towards the space limit.
- When a library file is deleted (by its uploader, with their account, at the end of its "Only you" time, or replaced
  by a new version), the server keeps a copy in `kept/` (outside `files/`, never served) for 30 days, for
  administrators dealing with reports, appeals and requests from authorities; it does not count towards the space limit
  (a person's libraries and copies together may take five times that; beyond it, 413 `quota`) and is deleted automatically (see section 8 of [PRIVACY.md](PRIVACY.md)).
- Up to 8 ways to support, of which at most 4 payment code images (`qr` counts only towards the 8). Payment code
  images are accepted only as PNG, 64–1024 px per side: after reading the dimensions, the server redraws the image pixel
  by pixel as its own PNG, and all other data in the original file (text chunks, appended data) is discarded; files are
  named by SHA-256, and the app checks the hash after downloading. Images not used by any profile are deleted after
  a day. A way to support of kind `qr` stores only the text in the QR code (up to 1024 characters, one line,
  spaces allowed, no other whitespace or control characters) and has no image; the app and the web pages draw it as a
  QR code. Ways to support are subject to reports and moderation together with the display name, about text and
  contacts: while the profile is hidden after reports or removed by an administrator, or the account is banned, ways to
  support are not shown at all (payment code images can be opened only by their owner and administrators, and are not
  cleaned up either); once the hiding ends, the decision is reversed or the ban is lifted, they are shown again as they
  were.
- Profile pictures: the server requests GitHub profile pictures from `avatars.githubusercontent.com` by user number
  (the request contains only that number and uses no token), fetching and keeping one when the user signs in or uses
  the community while signed in, at most once a day. Uploaded profile pictures are accepted only as PNG, square,
  64–512 px per side, at most 1 MB, 10 times per person per day. Every profile picture is redrawn as the server's own
  288×288 PNG, and no part of the original file is kept (metadata such as where a photo was taken is removed with it);
  it is named by SHA-256 as `files/avatar-<sha256>.png`. Profile pictures not used by any profile are deleted after
  a day. A profile picture reported as "Inappropriate profile picture" by enough different users is hidden first
  (the first character of the name is shown while it is hidden or removed) until an administrator deals with it; an
  administrator can remove the profile picture and stop the user from showing one until allowed again (uploads then
  return 403 `avatar_locked`). Removal only stops it from being shown: the profile picture the user uploaded and their
  choice are both kept (its file can be opened only by the user and administrators, and is not cleaned up), and it is
  shown again as it was once allowed again; the user can still delete it.
- Only hashes of session credentials are kept; each person keeps at most their 10 most recent sessions (signing in
  again ends the oldest), and expired sessions are cleared regularly. The GitHub token is used only once (to read the
  user name, user number and account registration time) and revoked right after; the server does not keep it.
- The web pages set a strict Content Security Policy, and all output is escaped; files are served only under their
  content hash, and no other file can be reached. A file's content never changes, but whether it may be shown can:
  library zips in the catalogue are cached only in the downloader's own browser
  (`private, max-age=31536000, immutable`; shared caches do not keep them, or they would still be distributed after a
  take-down and would get around the daily download limits); previews, payment codes and profile pictures are cached
  for at most a day (`public, max-age=86400`, so they leave caches within a day of a take-down or removal; asked for
  again after that with their `ETag`, they are answered with 304 and not sent again); files that only some people may
  open are not cached (`private, no-store`), and neither are other zips. The web pages' style sheet and script are
  cached for a year under the address the pages give them, which names their content (`?v=`), and for an hour under
  any other.
- The server does not record visitors' IP addresses (rate limits are kept in memory only; `traffic.json` holds only
  the site-wide total of bytes downloaded that day).
- Files are first written to disk (fsync) and then moved into `files/`, and so is the state file; temporary files left
  by a shutdown midway (the server's own temporary file names such as `upload*.zip`, `repo*.zip`, `add*.zip` and
  `*.tmp`, if older than an hour) are cleaned up at startup. Likes, bookmarks, follows and download counts are written
  to `state.json` together, at most 2 seconds late, and at once when the server stops.
- Likes store only user numbers, and only totals are public; bookmarks and exported data are available only to the
  user themselves. When an account deletion is due, its libraries, files, likes, bookmarks and profile are all deleted;
  reports are kept but without the account name (see section 8 of [PRIVACY.md](PRIVACY.md)).
- Wishes store the user number, the app's name as typed (up to 60 characters, one line), its package name if an
  installed app was chosen, the day and time, and the author's answer. Authors get one row for each app with a count
  and whole days only, under an id that says nothing about the people. One person can have one open wish per app and
  20 open wishes in a library, and make 20 wishes a day. An open wish stays until it is withdrawn or the library or
  the account is deleted; an answered one is removed a year after the answer. A withdrawn wish can be restored for 10
  minutes (kept in memory only); if it had been reported, the server keeps it until an administrator has looked at it,
  for at most 30 days. When the author says why they decline a wish or feedback, that is kept with the answer (up to
  200 characters, one line).
- Feedback stores the user number, the text (up to 1,000 characters), the name and package name of the app chosen, the
  library's version at the time, the day and time, and the author's answer. The author isn't told who wrote it, and gets
  whole days only. One person can have 10 open ones on a library and write 20 a day. Open feedback stays until it is
  withdrawn or the library or the account is deleted; everything else is as for wishes.

## 4. Server API (v1)

Every endpoint returns JSON. Errors return `{"error": "<code>"}`.

| Method and path | Sign-in | Description |
|---|---|---|
| `GET /api/v1/catalog` | No | Catalogue (see section 5); supports `ETag` / `If-None-Match`. The app reads at most 4 MB of it: from 3.75 MB on, no more libraries can be made public, and a new version that would bring it close to 4 MB is refused (507 `server_full`) |
| `GET /api/v1/apps` | No | The apps of every library in the catalogue, by library file: `packages` lists package names, `libraries` maps a file's SHA-256 to positions in that list. The app matches it against the installed apps on the device; supports `ETag`. It stays below 4 MB as well: the libraries with the longest lists are left out if it would get larger |
| `GET /api/v1/info` | No | Server information shown before sign-in: `name`, `operator`, `contact`, `location`, `privacy` and `rules` (addresses of the policy pages), `policies` (policy versions), `available` (whether the service is available in the requester's region) |
| `GET /files/<sha256>.zip`, `/files/<sha256>-<n>.png`, `/files/code-<sha256>.png`, `/files/avatar-<sha256>.png` | No | Libraries, previews, payment code images and profile pictures; a library is cached permanently, a picture for a day; "Only you" libraries, and payment codes and profile pictures not shown during moderation, are served only to their owner and administrators (`private, no-store`); for download limits see section 3 |
| `POST /api/v1/login` | No | Starts a sign-in; request body `{"challenge": base64url(SHA-256(verifier)), "app": app's link scheme}`: returns `request`, `url` (to open in the browser), `interval`, `expires`; returns `update_required` when `challenge` or `app` is missing (or malformed) |
| `POST /api/v1/login/<request>` | No | Polls progress: 202 `{"pending": true}`, with `"confirmed": true` added once GitHub has confirmed; never returns the sign-in credential |
| `POST /api/v1/login/<request>/redeem` | No | The `code` brought back by the browser and the `verifier` from the start: only if both are right, returns `session`, `login`, `expires` (returned only once; void after 5 wrong attempts) |
| `POST /api/v1/logout` | Yes | Ends the current session |
| `GET /api/v1/me` | Yes | Your own libraries (including hidden and "Only you" ones, with `private`, `expires`), space used, limits, `liked`, `favorites`, `support`, `deleteAt`, `deleteDays`, `privateDays`; profile pictures: `avatar` (address of the profile picture shown, `null` when none is shown), `avatarChoice` (`github`, `custom` or `none`), `githubAvatar` and `customAvatar` (addresses of the GitHub profile picture and of the uploaded one, `null` when there is none), `avatarLocked` (an administrator has stopped the user from showing a profile picture) |
| `PUT /api/v1/me/profile` | Yes | Each key is changed only when it is sent: `{"name": "…"}` sets the display name (up to 40 characters; empty: the GitHub user name is shown); `{"bio": "…"}` the about text (up to 300 characters, 6 lines); `{"contacts": [{"kind": "telegram\|x\|wechat\|qq\|coolapk\|email\|link\|text", "label": "…", "value": "…"}]}` the contacts (up to 8; `coolapk` is a user number, `link` must be https, `email` a plain ASCII address), all shown publicly on the author page; `{"avatar": "github\|custom\|none"}` chooses the profile picture shown: the GitHub one, the uploaded one or none; `{"support": [{"kind": "code\|qr\|address\|page", "label": "…", "value": "…"}]}` sets the ways to support, in order (an empty list deletes them all); for `code`, the `value` is an id returned by `/me/codes`; for `qr`, the `value` is the text in the QR code (up to 1024 characters, one line, spaces allowed, no other whitespace or control characters). |
| `POST /api/v1/me/codes` | Yes | Uploads a payment code (request body is a PNG); returns `id` (the SHA-256 after redrawing) and `url` |
| `POST /api/v1/me/avatar` | Yes | Uploads a profile picture (request body is a PNG, square, 64–512 px per side, at most 1 MB, 10 times a day); returns 403 `avatar_locked` when an administrator has stopped the user from showing a profile picture |
| `DELETE /api/v1/me/avatar` | Yes | Deletes the uploaded profile picture |
| `GET /api/v1/me/export` | Yes | Exports all of your data that the server holds (JSON, without any credentials) |
| `DELETE /api/v1/me` | Yes | Deletes the account: hidden at once, other sessions end, deleted permanently after `deleteAfterDays` days; returns `deleteAt` |
| `POST /api/v1/me/restore` | Yes | Cancels the deletion (signing in again also cancels it) |
| `PUT` / `DELETE /api/v1/libraries/<id>/like` | Yes | Like / unlike; returns `likes` (you cannot like your own libraries) |
| `PUT` / `DELETE /api/v1/libraries/<id>/favorite` | Yes | Bookmark / remove bookmark |
| `GET /privacy` | No | Privacy policy (filled in with this server's operator and contact details) |
| `POST /api/v1/libraries[?replace=<id>][&private=0\|1]` | Yes | Upload (request body is a zip); `replace` updates one of your own libraries (a library taken down cannot be updated: 403 `taken_down`); `private=1` makes it "Only you", `private=0` public; without it, a new library is public and a new version is seen by whoever sees the library |
| `PUT /api/v1/libraries/<id>/visibility` | Yes | `{"private": true\|false}` changes the visibility of your own library; returns `library` |
| `DELETE /api/v1/libraries/<id>` | Yes | Deletes your own library. An administrator doing this to someone else's library does not delete it but takes it down, the same as `ban` below: request body `{"rule": "…", "note": "…"}`; 400 when `rule` is missing |
| `POST /api/v1/libraries/<id>/report` | Yes | Report: `{"reason": "copyright\|inappropriate\|broken\|other", "note": "…"}` |
| `POST /api/v1/users/<login>/report` | Yes | Reports an author: `{"reason": "inappropriate\|other\|avatar", "note": "…"}`; `avatar` is "Inappropriate profile picture", the others concern the display name, about text and contacts (`other` requires `note`). Only authors with public libraries in the catalogue can be reported, and only for what others can currently see; otherwise always 404 `not_found` (it does not reveal whether someone has ever signed in) |
| `GET /api/v1/authors[?q=&sort=&offset=&limit=]` | No | Authors with public libraries: `login`, `name`, `libraries`, `likes`, `downloads` (total), `week` (downloads in the last 7 days), `followers`, `updated`, `cover`, `avatar` (address of the profile picture shown, `null` when none is shown); `sort=popular\|likes\|downloads\|followers\|libraries\|new`, at most 100 authors per request, `total` is the total number |
| `GET /api/v1/authors/<login>` | No | One author: the items above, plus `bio`, `contacts`, `support`, `joined`, `entries` (their public libraries), `reportable`; when signed in, `following` says whether you follow them |
| `PUT` / `DELETE /api/v1/authors/<login>/follow` | Yes | Follow / unfollow; returns `followers`. The people you follow appear only in your own `/me` (`following`) and in your exported data |
| `GET /api/v1/me/repos` | Yes | The public GitHub repositories under your own name (most recently pushed first, at most 100), to choose one to link; linked ones carry `library` |
| `POST /api/v1/repos` | Yes | `{"repo": "owner/name", "private": false}`: publishes a new library from the latest release of one of your public GitHub repositories, then updates it automatically (see 6.5.5) |
| `PUT` / `DELETE /api/v1/libraries/<id>/repo` | Yes | `{"repo": "owner/name"}` links your own library to a repository (the latest release is taken once, right away) / unlinks it |
| `POST /api/v1/libraries/<id>/repo/sync` | Yes | Checks for a new release now; returns `library` and `updated` |
| `GET /api/v1/libraries/<id>` | No | One library, as the catalogue has it (section 5); its uploader and administrators also get one that isn't public |
| `GET /api/v1/libraries/<id>/reviews?filter=up\|down&offset=` | No | Reviews with words, newest first: `ratings`, `total`, `counts`, `reviews`, your own (`mine`), and whether you can write one |
| `PUT` / `DELETE /api/v1/libraries/<id>/review` | Yes | `{"up": true, "text": "…", "anonymous": false}` rates a library, with or without words (up to 500 characters, 10 lines), or changes your review / deletes it |
| `POST /api/v1/reviews/<id>/report` | Yes | Reports a review, or with `"part": "reply"` the answer to it: `{"reason": "spam\|inappropriate\|other", "note": "…"}` (`other` requires `note`) |
| `PUT` / `DELETE /api/v1/reviews/<id>/reply` | Yes | `{"text": "…"}` answers a review of your own library (one answer, which you can change) / deletes the answer |
| `GET /api/v1/me/reviews?offset=`, `POST /api/v1/me/reviews/seen` | Yes | Reviews of your libraries, new ones marked / marks them as read |
| `GET /api/v1/me/written`, `POST /api/v1/me/replies/seen` | Yes | The reviews you wrote, new answers marked / marks the answers as read |
| `GET /api/v1/me/wishes`, `POST /api/v1/me/wishes/seen` | Yes | Your own wishes, newest first (`id`, `library`, `libraryName`, `name`, `package`, `status`: `waiting`, `planned`, `granted`, `declined` or `removed`, `version`, dates), those granted since you last looked marked / marks them as seen |
| `DELETE` / `PUT /api/v1/me/wishes/<id>` | Yes | Withdraws a wish / restores one withdrawn in the last 10 minutes |
| `POST /api/v1/libraries/<id>/wishes/check` | Yes | `{"name": "…", "package": "…"}` (`package` optional), before wishing: the library's own icon for the app (`has`; `exact` is `false` when it was matched by name; widely used apps are also known by their names in several languages), your own open wish for it (`mine`), whether the author said no to it (`declined`), and up to a few other public libraries that have it (`others`) |
| `POST /api/v1/libraries/<id>/wishes` | Yes | The same body: makes the wish (201). Errors: 403 `own_library`, 403 `wishes_off`, 409 `already_wished`, 409 `too_many_wishes`, 429 `rate_limited` |
| `GET` / `PUT /api/v1/libraries/<id>/wishes` | Yes | For the library's author: figures (`open`, `granted`, `recent`, `apps`, `new`, `confirm`) and one row for each app with its count; `maybe` names the version that may have granted it / `{"on": false}` stops taking wishes |
| `POST /api/v1/libraries/<id>/wishes/answer` | Yes | For the author: `{"changes": [{"app": "<row id>", "action": "grant\|plan\|decline\|reopen\|delete\|keep"}]}` (`keep`: not granted by this version, don't ask again for it), `"reason"` optional with `decline` (400 `too_long` over 200 characters), answered with `undo`; `{"undo": "…"}` takes that back |
| `POST /api/v1/libraries/<id>/wishes/report` | Yes | For the author: reports a wish's text: `{"app": "<row id>", "reason": "spam\|inappropriate\|other", "note": "…"}` |
| `GET /api/v1/me/pools`, `POST /api/v1/me/pools/seen` | Yes | Your libraries with the figures of their wishes / marks the wishes received as seen |
| `GET /api/v1/me/feedback`, `POST /api/v1/me/feedback/seen` | Yes | Your own feedback, newest first (`id`, `library`, `libraryName`, `text`, `name`, `package`, `status`: `open`, `fixed`, `declined` or `removed`, `version` it was fixed in, dates), what was fixed since you last looked marked / marks it as seen |
| `DELETE` / `PUT /api/v1/me/feedback/<id>` | Yes | Withdraws feedback / restores what was withdrawn in the last 10 minutes |
| `POST /api/v1/me/wishes/<id>/report`, `POST /api/v1/me/feedback/<id>/report` | Yes | `{"reason": "inappropriate\|other", "note": "…"}`: reports why the author declined your wish or feedback (`other` requires `note`) |
| `POST /api/v1/libraries/<id>/feedback` | Yes | `{"text": "…", "package": "…", "name": "…"}`: sends feedback to the library's author (201). `package` and `name` say which app's icon it is about and are optional. Errors: 400 `too_long`, 403 `own_library`, 403 `feedback_off`, 409 `too_much_feedback`, 429 `rate_limited` |
| `GET` / `PUT /api/v1/libraries/<id>/feedback` | Yes | For the library's author: the feedback received (`id`, `text`, `name`, `package`, `day`, `libraryVersion`, `status`, `version`, the library's `icons` for the app) and figures (`open`, `new`, `fixed`, `confirm`); `maybe` names the version that may have fixed it / `{"on": false}` stops taking feedback |
| `POST /api/v1/libraries/<id>/feedback/answer` | Yes | For the author: `{"id": "…", "action": "fix\|decline\|reopen\|delete\|keep\|undo", "reason": "…"}`, or `"ids"` for several (`keep`: this version didn't fix it, don't ask again for it; `undo`: takes the last answer to it back; `reason` optional with `decline`) |
| `POST /api/v1/libraries/<id>/feedback/report` | Yes | For the author: reports feedback: `{"id": "…", "reason": "spam\|inappropriate\|other", "note": "…"}` |
| `GET /api/v1/me/inboxes`, `POST /api/v1/me/inboxes/seen` | Yes | Your libraries with the figures of their feedback / marks the feedback received as seen |
| `GET /api/v1/me/stats` | Yes | Downloads, likes and new followers of your libraries for each of the last 30 days, with totals and ratings |
| `POST /api/v1/decisions/<id>/appeal` | Yes | `{"text": "…"}` appeals a decision about you: once, within 30 days (up to 2000 characters) |
| `POST /api/v1/me/admin` | Yes | `{"action": "accept\|decline\|resign"}`: answers the site owner's invitation to be an administrator, or steps down |
| `GET /api/v1/admin/reports` | Admin | List of reports |
| `POST /api/v1/admin/libraries/<id>` | Admin | `{"action": "hide\|show\|ban", "rule": "…", "note": "…"}`: hide for the time being / put back (also reverses a take-down decision) / take down. `ban` requires `rule` (`copyright\|inappropriate\|broken\|other`; `other` requires `note`) and makes a decision the uploader can appeal (409 `already_banned` if already taken down). `delete` is treated as `ban` and does not delete the library |
| `POST /api/v1/admin/users/<user number>` | Admin | `{"action": "ban\|unban\|sign-out\|remove-name\|show-name\|remove-avatar\|show-avatar\|allow-avatar", "rule": "…", "note": "…"}`: ban the account (no report needed) / lift the ban (reverses the ban decision, with `note` as the reply; 409 `not_banned` if not banned) / end all its sessions; remove the profile text / restore a profile hidden after reports; remove the profile picture and stop it from being shown / restore a profile picture hidden after reports / allow showing a profile picture again. `rule` (the category broken) and `note` are used for `ban` and `remove-name` |
| `GET /api/v1/admin/overview?days=30` | Admin | Data overview (`days` from 1 to 400): `days` the list of dates (UTC); `series` one number per day: `pages` (web pages, not counting automated programs), `robots`, `catalog` (the app fetching the catalogue), `downloads` (`downloadsApp`, `downloadsWeb`), `counted` (downloads counted for libraries), `bytes`, `uploads`, `versions`, `signins`, `newAccounts`, `likes`, `keeps`, `follows`, `reports`, `appeals`; `pages` totals by page kind; `referrers` referring sites; `appVersions` app versions; `totals`, `waiting` (pending), `server` (uptime, memory, disk, today's traffic); `popular` (most downloaded in the last 7 days), `newest`, `authors`; when `siteVisitsFile` is configured, also `site` (the operator's own website): `pages` and `robots` in `series`, `sections` by section, `referrers`, `updatedAt` (when the count file was written, in milliseconds). Only daily totals are kept; see the privacy policy |
| `GET /api/v1/admin/search?q=…` | Admin | Finds people by user number (`123` or `#123`), user name or display name, and libraries by the start of the id, name (in any language), author or uploader (including hidden, private and taken-down ones); 50 results each |
| `GET /api/v1/admin/users/<user number>` | Admin | User record: profile, all libraries, decisions (`banned` is the ban in force), reports about the user (without reporters), reports the user made, risk signals, events, number of sessions and last sign-in, numbers of likes / bookmarks / follows, likes received and downloads |
| `GET /api/v1/admin/libraries/<id>` | Admin | Library record: `state` (`public\|hidden\|taken-down\|private\|owner-banned\|owner-leaving`), reports (without reporters), decisions, likes / bookmarks / downloads (total, last 7 days, last 30 days), linked GitHub repository, other libraries with the same content, the uploader's risk signals |
| `GET /api/v1/admin/audit?limit=50&offset=0&action=…&target=…&admin=…` | Admin | Audit log, newest first; `action` filters by prefix (such as `user:ban`), `target` by substring; `next` is the `offset` of the next page |
| `GET /api/v1/admin/kept`, `GET /api/v1/admin/kept/<sha256>.zip` | Admin | Copies of deleted library files, newest first (`sha256`, `library`, `name`, `ownerId`, `why`: `deleted`, `replaced`, `expired` or `account`, `at`, `until`, `size`, `url`); one copy's zip (not cached, recorded in the audit log as `kept:download`) |
| `GET /api/v1/admin/queue` | Admin | Everything waiting for an administrator: reported libraries, appeals, accounts, names, profile pictures, reviews, wishes and feedback |
| `GET /api/v1/admin/reviews`, `POST /api/v1/admin/reviews/<id>` | Admin | Reviews reported or hidden / `{"action": "remove\|show\|remove-reply\|show-reply", "rule": "…", "note": "…"}` |
| `POST /api/v1/admin/wishes/<id>` | Admin | `{"action": "done"}`: settles a reported wish; its author no longer sees it in the wishing well |
| `POST /api/v1/admin/feedback/<id>` | Admin | `{"action": "done"}`: settles reported feedback; its author no longer sees it |
| `POST /api/v1/admin/decisions/<id>` | Admin | `{"action": "uphold\|overturn", "answer": "…"}`: answers an appeal (`uphold` requires `answer`) or reverses a decision |
| `GET` / `POST /api/v1/admin/admins` | Admin | The administrators / `{"login": "…", "action": "invite\|revoke"}`: the site owner invites someone or ends their appointment |

The sign-in credential goes in the request header `Authorization: Bearer <session>`.

Catalogue entries also carry: `downloads` (total downloads; one person counts once a day, and the uploader is not
counted), `previewKinds` (one for each item of `previews`: `cover`, `color` or `mono`; Monet icons are white glyphs on
a transparent background and should be tinted with the theme), `ownerName` (the display name the uploader set),
`ownerAvatar` (address of the uploader's profile picture shown, `null` when none is shown), `github` (`false` means a
local account added by the operator, with no corresponding GitHub user), `wishes` (whether the library takes wishes; a
server without this field has no wishes), `feedback` (the same for feedback).

### 4.1 Web pages

The same server also serves web pages to browsers. They load only this server's style sheet, images and script, and
are shown in the browser's language (or the one chosen on the language page):

- `/`: the catalogue; `?q=` searches (with the same rules as the app), `?sort=new|likes|downloads|rating|name` sorts,
  `?kind=mono|color` shows only Monet icons or only colour icons, `?n=` sets the number shown (48 more each time, Show
  more);
- `/authors`: the author list; `?q=` searches, `?sort=popular|likes|downloads|followers|libraries|new` sorts, `?n=` as
  above;
- `/library/<id>`: the library's images, details, download button and the uploader's ways to support; `?icons=` starts
  its icons at that position (240 of each kind at a time, Show more);
- `/user/<GitHub user name>`: the author's profile picture, display name, about text, statistics, contacts, GitHub
  account, ways to support and public libraries; signed-in users can follow the author.
- `/sign-in?next=<page on this site>`: signs in with GitHub (a consent page is shown first), then returns to that
  page; while signed out, the like, bookmark and follow buttons sign in first. When the browser is opened from this
  site, from another page of the same site or from the app, sign-in starts directly; requests for it as an image, frame
  or script from other sites are refused (403, by the browser's `Sec-Fetch-Dest`), and when it is opened from a link on
  another site (`Sec-Fetch-Site: cross-site`), a page is shown first and sign-in starts only when its button is tapped.
- `/me`: My uploads, with upload-related content only: uploading (choose a file or drag a .zip onto the page), new
  versions, visibility, GitHub repositories, deleting.
- `/account`: the account (opened from the profile picture menu at the top right): display name, about text and
  contacts (one per line, https links or e-mail addresses), author page, `/me/export` to download your data (the same
  as `GET /api/v1/me/export`), signing out, and `/me/delete-account` to delete the account after confirmation (during
  the waiting period, the deletion can be cancelled on `/account` or `/me`).
- `/saved`: bookmarked libraries; followed authors are shown first on `/authors`. A library's page lists the uploader's
  other libraries.
- `/privacy`, `/rules`: the Privacy Policy and the Usage Policy (shown in the browser's language; `?lang=` switches
  it); `/regions`: available regions.
- `/admin`: the moderation page (see section 6); `/language`: chooses the language of the web pages; `/favicon.svg`:
  the site icon.

Library pages and author pages can be shared (through the system share sheet where there is one, otherwise by copying
the link). Pages that do not exist show "This page doesn't exist" (the API and files still return JSON errors). Every
change on the web pages is submitted with a form, which must carry the session's form token and come from this site
(`Origin`). The web sign-in cookie is named `__Host-ht_session` when `publicUrl` is https (Secure, `Path=/`, without
Domain, so no other site or subdomain can set or overwrite it), and `ht_session` in local http testing. The `ht_login`
cookie used during sign-in is likewise named `__Host-ht_login` over https. Pages seen while signed in carry
`Cache-Control: private, no-cache` (they stay only in the user's own browser). Library pages and author pages carry
link preview information (`og:title`, `og:description`, `og:image`).

Error codes: `bad_link`, `bad_address`, `bad_image`, `too_many`, `signed_out`, `not_a_zip`, `unsafe_paths`, `no_info`,
`no_name`, `no_license`, `no_icons`, `too_large`, `quota`, `rate_limited`, `duplicate`, `not_owner`, `own_library`,
`not_found`, `not_admin`, `bad_request`, `expired`, `login_denied`, `login_github`, `login_mismatch`,
`update_required`, `server_error`,
`account_deleting`, `already_admin`, `already_appealed`, `appeal_closed`, `bad_contact`, `bad_origin`,
`bad_token`, `not_pending`, `note_required`, `server_full`, `too_long`,
`unknown_app`, `version_not_higher`; authors and repositories: `bad_email`, `own_profile`, `repo_not_found`,
`repo_not_yours`, `repo_private`, `repo_linked`, `no_release`, `no_library_asset`, `github_unavailable`; regions:
`region_unsupported` (HTTP 451); profile pictures: `avatar_locked` (HTTP 403); take-downs: `taken_down` (HTTP 403:
content that was taken down, or a new version uploaded for a library that was taken down); load: `busy` (HTTP 503, too
many simultaneous requests or downloads, with `Retry-After`); `rate_limited` is also used when the day's download bytes
are used up (HTTP 429).

## 5. Catalogue format

```json
{
  "format": 1,
  "name": "HomeTint Community",
  "privacy": "https://example.org/privacy",
  "libraries": [
    {
      "id": "28661a5c00f9",
      "name": "Sea Salt Icons",
      "author": "Tester",
      "description": "A set of blue icons.",
      "translations": { "zh-CN": { "name": "海盐图标" } },
      "license": "CC BY-NC 4.0",
      "homepage": "https://example.com/icons",
      "version": "1.0",
      "mono": 2,
      "color": 3,
      "size": 4843,
      "sha256": "5dfbf968…",
      "url": "https://example.org/files/5dfbf968….zip",
      "previews": ["https://example.org/files/5dfbf968…-0.png"],
      "owner": "github-login",
      "ownerAvatar": "https://example.org/files/avatar-0b7d….png",
      "updated": 1795782579277,
      "likes": 12,
      "support": [
        { "kind": "code", "label": "WeChat Pay", "value": "9c1e…", "url": "https://example.org/files/code-9c1e….png" },
        { "kind": "qr", "label": "Alipay", "value": "https://qr.alipay.com/…" },
        { "kind": "page", "label": "Ko-fi", "value": "https://ko-fi.com/github-login" }
      ]
    }
  ]
}
```

- The compatibility rules are the same as for the library format: fields are only added, and unknown fields are always
  ignored; a catalogue with a higher `format` is read as far as possible, and the user is prompted to update HomeTint.
- `support` holds the uploader's ways to support (checked by the same rules as on icon pack pages); for `qr`, the
  `value` is the text in the QR code, which the app draws as a QR code.
- `id` contains only lower-case letters, digits and hyphens; `sha256` is 64 hexadecimal digits; `size` is at most
  256 MB; `url` and `previews` must be https addresses or addresses of the source itself. Entries that do not meet these
  rules are skipped.

## 6. Deploying the server

### 6.1 Building and running

```
gradlew :server:serverJar
java -jar server/build/libs/hometint-community.jar --config community.properties
```

Running it requires Java 21 (as in `server/Dockerfile`), with no other dependencies. All settings are listed in
`server/community.example.properties`.

### 6.2 GitHub sign-in

1. Create an OAuth App on GitHub under Settings → Developer settings → OAuth Apps.
2. Set Authorization callback URL to `<publicUrl>login/callback`, for example
   `https://icons.example.org/login/callback`.
3. Put the Client ID in `githubClientId` in the configuration file; provide the Client secret through the environment
   variable `HOMETINT_GITHUB_SECRET`, and do not write it in the file.

The server requests only public information (it asks for no scopes), reads only the user name, user number and
account registration time, and then revokes the token at once. GitHub profile pictures are fetched separately from
`avatars.githubusercontent.com` by user number, without a token.

### 6.3 Operator commands

These change the data directory directly while the server is stopped:

```
java -jar hometint-community.jar --config community.properties add <zip> <user name> <user number> [--private] [--replace <id>]
java -jar hometint-community.jar --config community.properties profile <user number> <user name> [--name display-name] [--page label=https://…] [--address label=address] [--code label=image.png] [--qr label=text]
```

`add` publishes a library under the given account (with the same checks as an upload), or as a new version of that account's library `--replace` names; `profile` sets that account's
display name and ways to support. A negative user number means a local account that corresponds to no GitHub user (for
example for test libraries); the user name should preferably contain `--`, which GitHub does not allow in user names,
so it cannot clash with a real user.

### 6.4 HTTPS

The server itself listens only on HTTP (127.0.0.1:8787 by default); a reverse proxy provides HTTPS. For an example
with Caddy, see [SELF_HOSTING.md](SELF_HOSTING.md#reverse-proxy-caddy-example).

### 6.5 Administration

- Administrators: list GitHub **user numbers** in `admins` in the configuration file (comma-separated; user names can
  change hands, numbers cannot. User names work only in the `mockGithub` development mode).
- Moderation page: administrators sign in on the web pages and open `/admin`. The page lists libraries to review
  (hidden after reports or by an administrator, and not yet decided), libraries reported but not hidden, appeals
  waiting, reported display names, accounts with repeated violations, and the decisions made in the last month (which
  can be reversed). Each library comes with a download link, the reports and anything that counts against the uploader.
- How content is handled ([RULES.md](RULES.md), the Usage Policy, is a promise to users):
  - Reports and automated processing only hide for the time being; taking down a library, removing a display name and
    banning an account are each confirmed by an administrator on `/admin`, choosing the category broken. Choosing
    Other requires a note.
  - Moderation only hides; it does not delete users' data: libraries taken down (files, likes and bookmarks), removed
    profile text (display name, about text, contacts and ways to support) and profile pictures are all kept for their
    owner and are not shown while the decision stands; they are shown again as they were once the decision is
    reversed, showing a profile picture is allowed again or the ban is lifted. If the user writes new profile text, the
    new text is shown. Data is deleted only when the user deletes it or when an account deletion is due. Neither
    administrators nor the operator have any way to delete someone else's library: "Delete" in the API and on the web
    pages takes down someone else's library, while an administrator deleting their own library deletes it as usual.
  - A library taken down cannot receive a new version (403 `taken_down`); a decision always refers to the content as it
    was when taken down.
  - Users can appeal each decision once within 30 days; upholding a decision requires a reply, and the reply is the
    final decision. An administrator who finds a decision was wrong can reverse it at any time under Decisions made.
  - Content taken down cannot be uploaded again while the decision stands (403 `taken_down`, recorded as "Taken-down
    content sent again"): it is recognised by file hash and also by icon fingerprint (the paths, CRC-32 and sizes of
    all Monet and colour icons), so the same set of icons is recognised even with a changed information file, zip
    comment, outer folder, file order or other files. Content its uploader deleted after it was hidden following
    reports (again by hash and fingerprint) goes straight to review, whoever uploads it again.
  - While an uploader has a library awaiting review (hidden and not decided), has recently had a library taken down,
    or has recently deleted a hidden library, all their uploads (new libraries and new versions) are hidden first
    until an administrator looks at them; the number of days that counts as "recently" is one of the moderation
    parameters (6.5.3).
  - For a library, profile text or profile picture that an administrator found unproblematic and put back, further
    reports of the same content by users who had reported it are still recorded for administrators, but no longer
    count towards the number of people needed to hide it; counting starts again once the content changes (a new
    version, rewritten profile text, a different profile picture).
  - "Accounts with repeated violations" are ranked by all factors together: libraries taken down, display names
    removed, the number of people with pending reports, taken-down content sent again, unsafe files uploaded, upload
    limit reached, sign-in through a data-centre network (lowest weight). These are shown to administrators only, and
    the criteria are not published to users; whether to ban is up to an administrator.
- In the app, administrators can only hide libraries (which can be reversed); taking down is done on `/admin`, so that
  the uploader can see the reason and appeal.
- Command line (commands that write require the server to be stopped first, or they are refused): `list`, `reports`,
  `hide <id>`, `show <id>` (also reverses the library's take-down decision), `takedown <id> <rule> [note]` (takes the
  library down, the same as an administrator's take-down: recorded as a decision, the uploader sees a notice and can
  appeal, reversed with `show`; `rule` is `copyright`, `inappropriate`, `broken` or `other`, `other` requires a note,
  and the note may be several words). There is no delete command; `delete` is refused with a hint to use `takedown`
  instead. `hide`, `show` and `takedown` are all recorded in the moderation page's action log, with actor number `0`
  (the operator).
- Backups: all data is in `dataDir` (`state.json`, its previous copy `state.json.bak`, the day's download total
  `traffic.json`, and `files/`); copying it is enough. If `state.json` is damaged, the server reads `state.json.bak`; if
  neither can be read, it refuses to start rather than start from empty data.

### 6.5.1 Notices

Put a `notice.json` in `dataDir`, and the app's community page and the web home page show a notice, which disappears
by itself when it expires:

```json
{ "until": "2026-12-31", "text": { "zh-CN": "……", "zh-Hant": "……", "en": "…", "ja": "…" } }
```

Language keys are matched in this order: the full language tag (such as `zh-TW`), for Chinese the script (`zh-Hant`
for zh-TW, zh-HK and zh-MO, `zh-CN` for the rest), the language (such as `ja`), `en`, then any one.

### 6.5.2 Data-centre network list (optional)

Put a `networks.txt` in `dataDir` (one IPv4 range per line, such as `203.0.113.0/24`; lines starting with `#` are
comments), and the server treats requests from these ranges as "Data centre network":

- the daily limit for signed-out downloads drops to a fifth;
- sessions signed in through such a network get half the upload limit, and their reports do not trigger hiding by
  themselves (they still reach the moderation page);
- it counts as the factor with the lowest weight in "Accounts with repeated violations".

The server makes this check with the IP address in memory only; all that is kept is a "yes/no" flag on the session
(section 3 of [PRIVACY.md](PRIVACY.md)). Without this file, no distinction is made. The operator has to maintain
the list and update it regularly; many ordinary users use proxies, so it cannot be a reason to ban.

### 6.5.3 Moderation parameters (private)

Numbers such as the weight of each factor in moderation, the score for appearing on the moderation page,
the signed-out download limits, the ratio applied to data-centre networks, how long an administrator's sign-in stays
valid and the number of days new uploads are hidden first have only placeholder defaults in the code. A production
server puts a file outside the repository (for example `/etc/hometint/moderation.properties`, with the same permissions
as `community.properties`) and points to it with `moderationFile=` in the configuration; the key names are in
`server/src/main/kotlin/moe/shiomi/hometint/server/Moderation.kt`. The Usage Policy promises that these numbers are
not published: do not commit this file to any repository, and do not write its values in documentation or
screenshots.

### 6.5.4 Regional restrictions (optional)

To stop offering the service in certain countries or regions:

1. Put a `geoip.csv` in `dataDir`: each line `start address,end address,country code` (IPv4 and IPv6 both work; for
   example DB-IP's free "IP to Country Lite" CSV, CC BY 4.0, which requires attribution; the server writes "IP
   Geolocation by DB-IP" on the page that refuses access). The file is read again automatically within a minute of
   being updated.
2. Set `blockedCountries=XX,YY` (ISO 3166-1 two-letter codes) in the configuration and restart the server.
   `allowedCountries=XX,YY` instead offers the service only there (those in `blockedCountries` stay excluded).

Visitors from these regions can open only `/privacy`, `/rules`, `/regions` (the "Available regions" page), `/language`
and `GET /api/v1/info` (in which `available` is `false`, and the app tells the user so), and can sign in and out; view,
export and delete their own data (including deleting libraries, reviews, the profile picture and the account); correct their
author profile on the web pages; unlink GitHub repositories; and appeal. Other endpoints return 451
`region_unsupported`, and the web pages show "The community isn't available in your country or region." IP addresses
are looked up in memory only, and the results are not kept. Without `geoip.csv`, or when an address is not in the
table, no one is blocked. `server-setup/update-geoip.sh` can download and replace this file (the operator runs it by
hand when needed or adds it to a scheduled job).

### 6.5.5 Publishing from a GitHub repository

Authors can keep a library in a public GitHub repository of their own, and the server takes it from the latest
release:

- The release must have the library `.zip` attached; if there are several `.zip` files, the library's file ends in
  `.hometint.zip`. Drafts and pre-releases do not count.
- Only public repositories owned by the user themselves (by GitHub user number) are accepted, not repositories owned
  by an organisation; a repository can be linked to one library only.
- The server calls `api.github.com` as the OAuth app (with the client id and secret, never with any user's token);
  downloads follow redirects only to GitHub's file domains (`objects.githubusercontent.com`,
  `release-assets.githubusercontent.com`, `github-releases.githubusercontent.com`), use HTTPS only, are limited to
  `maxZipMB` and have timeouts. A file taken this way goes through the same checks as an upload and counts towards the
  daily upload count and the space limit, and the new version number must be higher.
- Checks run about every 6 hours and ask with `ETag`, and an unchanged release does not count towards GitHub's rate
  limit. Once the repository is made private, transferred to someone else or deleted, fetching stops; nothing is
  fetched while the library is taken down or the account is banned or being deleted. The reason for the last failure
  is stored on the link, and only the author can see it.

### 6.6 Privacy compliance checklist

Before going live, confirm each item ([PRIVACY.md](PRIVACY.md) is a promise to users):

- Fill in `operator`, `contact` and `location` (the two-letter code of the country where data is stored, such as `JP`)
  in the configuration. They appear on the `/privacy` page, in the consent dialog before the first sign-in (in the app,
  through `GET /api/v1/info`) and on the consent page (on the web).
- `apps` in the configuration can restrict which app package names may start a sign-in (comma-separated).
- The place where data is actually stored matches section 7 of PRIVACY.md (official server: StarryDNS, Osaka, Japan;
  files are served directly by the server, not through a CDN). If it does not, change the document first.
- The reverse proxy keeps no access logs (Caddy writes no access log by default; do not add a `log` directive to the
  community site). On the official server, the `log` of the shiomi.moe site only hands page requests, stripped of
  addresses, request headers and query parameters, to a counting program on the same machine, which records only daily
  totals and writes no log file (PRIVACY.md section 3, setting `siteVisitsFile`).
- Backups of `dataDir` are kept for at most 30 days.
- Requests for export, deletion or correction are handled within 15 days. An account can be deleted through the
  `DELETE /api/v1/me` flow (the user must be signed in), or by editing `state.json` by hand while the server is
  stopped.

### 6.7 Local testing

With `mockGithub=true` in the configuration, the server provides a mock GitHub sign-in page at `/mock/github` (usable
only on the local machine). Add `-Phometint.communityServer=http://127.0.0.1:8787/` when building a test version, then
forward the port to a phone or emulator with `adb reverse tcp:8787 tcp:8787`.

## 7. Compliance notes

- Uploaders are responsible for what they upload, but the operator has to handle infringement complaints. On receiving
  a complaint, you can first hide the library with `hide`, then take it down with `takedown <id> copyright <note>` once
  the complaint is verified; if the uploader's appeal succeeds or a mistake is found, restore it with `show`.
- When the server is deployed in mainland China, the domain needs ICP filing; platforms offering user-uploaded content
  may also have obligations such as real-name verification and content review. Check these yourself before deploying.
- It is advisable to state the community rules on the server's home page or in the project description: upload only
  icons you have the right to share, always state a licence, and the contact for infringement complaints.
