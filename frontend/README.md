# InstaKlon frontend

React + TypeScript + Vite, styled with Tailwind CSS. Talks to the Spring Boot
API in the repo root.

**The user interface is in Turkish** (the project's author is Turkish; the code, comments and docs are English). Turkish
labels in this file are translated in the table below.

| Turkish | English |
|---|---|
| Akış | Feed |
| Keşfet | Discover |
| Gönderi | Post |
| Profil | Profile |
| Takipçiler / Takip edilenler | Followers / Following |
| Ara | Search |
| Bildirimler | Notifications |
| Yönetim | Admin (moderation) |
| İnceleme kuyruğu | Review queue |
| Reddedilenler | Rejected |
| Yeni, Yeni gönderi | New, New post |
| Daha fazla göster | Show more |
| Önceki yorumları göster | Show earlier comments |
| Takip et / İsteği geri çek / Takipten çık | Follow / Withdraw request / Unfollow |
| Gizli hesap | Private account |
| Onayla / Reddet | Approve / Reject |
| Yayınla / Yeniden yayınla | Publish / Publish again |
| Tümünü okundu say | Mark all as read |
| Sunucuya ulaşılamıyor / Tekrar dene | Cannot reach the server / Try again |
| Oturumunun süresi doldu… | Your session has expired… |
| İçeriğe geç | Skip to content |
| Sayfa bulunamadı | Page not found |
| Gönderi bulunamadı. | Post not found. |
| Bu hesabın listelerini görmek için onu takip etmelisin. | You must follow this account to see its lists. |

```
npm ci
npm run dev        # http://localhost:5173 (the API allows this origin via CORS)
npm run lint       # oxlint, warnings fail
npm run build      # type-check + production build
npm test           # Vitest + Testing Library
npm run gen:api    # regenerate src/api/schema.d.ts from the running API (through the gateway)
```

## API types

`src/api/schema.d.ts` is generated from the API's OpenAPI document and
committed, so builds and CI don't need a running backend. Regenerate it
(with the stack up behind the gateway on :8080) whenever an endpoint or DTO changes.

The API is described by five documents, one per service that serves `/api` paths: core-service's (`/v3/api-docs`),
notification-service's (`/v3/api-docs/notifications`, ADR-0013), moderation-service's (`/v3/api-docs/moderation`,
ADR-0012), media-service's (`/v3/api-docs/media`, ADR-0014) and identity-service's (`/v3/api-docs/identity`, ADR-0017), all
served by the gateway. `scripts/gen-api.sh` (what `gen:api` runs) fetches them, joins them with
`@redocly/cli join` into a scratch file under `.tmp/` (ignored by git), and runs openapi-typescript on it. `API_DOCS_URL`
is the base URL of the gateway (default `http://localhost:8080`).

The join stops with an error on a component that differs between documents instead of silently picking one. Two names are
shared and identical on purpose: the `bearerAuth` scheme, and `PostResponse` (moderation-service publishes its review item
under core-service's name, so the admin pages read the same type). The auth types come from identity-service's document (the
core-service has no `/api/auth/*` paths since ADR-0017 step 5). The operation ids `approve_1` and `reject_1` of the admin
endpoints are set by hand in moderation-service, because core-service's follow-request endpoints are `approve` and `reject`.

The generators run through `npx` at pinned versions instead of being a
dependency: it requires TypeScript 5, while this project is on TypeScript 6,
and `npx` gives it its own copy.

## Configuration

`VITE_API_BASE_URL` (see `.env.example`) is the API address, `http://localhost:8080`
by default. The API must list this app's origin in `INSTAKLON_CORS_ALLOWED_ORIGINS`.

## How sign-in works

- The access token (15 min) lives only in memory (`src/auth/session.ts`): not in
  `localStorage`, gone on reload.
- The refresh token is an httpOnly cookie set by the API, so script can't read it.
  On load the app trades it for a new access token to restore the session.
- A 401 on any request triggers one refresh and one replay of that request
  (`src/api/client.ts`). Refresh tokens rotate, so two refreshes using the same
  cookie would log the user out. Within a tab, concurrent refreshes share one
  request; across tabs (one cookie jar, separate memory) a Web Lock makes them
  take turns, so the second goes out carrying the cookie the first just rotated.
  Without this, a browser restoring several tabs at once logs one of them out.
- A failed refresh leaves the cookie alone on the server side: a stale request
  from one tab must not wipe the valid cookie another tab just received.
- Only a 401 from the refresh means "the session is over". A network failure, a 5xx (the server restarting, a proxy
  in front of it failing), a 429 or an answer that is not the API's say nothing about the session, so none of them
  signs anyone out. If that happens while the app is *starting* (so we cannot tell whether there is a session), the
  app shows "Sunucuya ulaşılamıyor" with "Tekrar dene" instead of the sign-in page, and a retry carries on to the page
  that was asked for.
- Logging out needs the server (only it can clear the cookie); if the request
  fails the user stays signed in and is told so.

## Language

The UI is Turkish. Every request carries `Accept-Language: tr`, so the API's
validation messages are Turkish whatever the browser's language. The header
matters in deployment: without it the API falls back to the server JVM's default
locale, which is not necessarily Turkish. The API's own English `error` texts
are never shown; `src/api/errors.ts` maps each status to a Turkish message.

## Navigation and accessibility

- Every page sets the browser tab title (`Bildirimler · InstaKlon`; a post is titled by its author, a profile by its
  name), so history, tabs and screen readers say where you are.
- When the session runs out while the app is open (the server refuses the access token and the refresh token), the
  user lands on the sign-in page with "Oturumunun süresi doldu…" and, after signing in, goes back to exactly the page
  (and query) that was open. A first visit or signing out yourself shows no such message.
- On every page change the view returns to the top and focus moves to the content (not on the first load); a skip link
  ("İçeriğe geç") is the first thing Tab reaches. The current tab carries `aria-current="page"`.
- The header is two rows at every width (title + name + sign-out, then the tabs, which scroll sideways when they do
  not fit), so nothing falls off a phone screen.
- An unknown address shows "Sayfa bulunamadı" (no silent redirect, also for visitors who are not signed in). A page
  that crashes while rendering shows a message with a reload button instead of a white screen, and the next
  navigation gives the app a fresh try.

## Pages

- **Akış** (`/`): the latest posts of the people you follow. **Keşfet** (`/kesfet`): the most liked posts.
  Both start with 20 posts; "Daha fazla göster" loads more. The feed walks back in time (the next page is "older than
  the last post shown", by id, so posts arriving meanwhile cause no repeats or gaps); Discover is ranked, so more means
  a longer list from the top (up to the API's maximum of 100). A failed attempt keeps the list and offers a retry.
  Refreshing (expired image links, a stale like) asks for as many posts as are shown, so the extra pages are kept.
- Liking updates the card at once and is settled with the server's answer; if the request fails the like is
  taken back and the user is told. If the server says the state differs from what was shown (409/404) the
  list is refetched.
- Image links are signed and expire after an hour. When an image fails to load the list is refetched once
  for fresh links (not more than once every 30 seconds, so a page full of expired images doesn't refetch
  per image).
- **Gönderi** (`/gonderi/:id`): one post with its comments (author name, oldest first) and a comment box. The newest
  20 comments open first; "Önceki yorumları göster" adds the 20 before them above the list (by comment id, so a comment
  arriving meanwhile shifts nothing); a comment you write goes to the bottom. On your own post that is not published
  yet there is no comment box (the server would refuse), only a note. The
  card's comment count links here. A post that is hidden from you (private account, not yet published) looks
  exactly like one that does not exist: "Gönderi bulunamadı."
- **Profil** (`/profil/:id`): name, post/follower/following counts and a grid of thumbnails (30 at a time with "Daha fazla göster", each
  links to the post). The button follows (`Takip et`), withdraws a pending request (`İsteği geri çek`) or unfollows
  (`Takipten çık`); after any of them the page is refetched, since counts and access change. A private account
  you do not follow shows only its header and a lock message, with no post count. On your own profile the button
  is replaced by a `Gizli hesap` switch. Author names on cards and comments and your name in the header link here.
- **Takipçiler / Takip edilenler** (`/profil/:id/takipciler`, `/takip-edilenler`): reached from the counts on a
  profile; newest follow first, 30 at a time ("Daha fazla göster", by follow id, so a follow arriving meanwhile shifts
  nothing). Each row opens that profile. The search box asks the **server** (after a 300 ms pause, over the whole list,
  not only what is on screen; case-insensitive; `%` and `_` are plain text) and is shown once the list has someone in
  it; an older answer never replaces a newer search. A private account's lists open for its owner and approved
  followers; everyone else sees "Bu hesabın listelerini görmek için onu takip etmelisin." A private profile still shows
  its post count to everyone, but the photos only to approved followers.
- **Ara** (`/ara`): finds users by name (up to 20) after a 300 ms pause in typing; an older answer never replaces
  a newer search. Private accounts are marked.
- **Bildirimler** (`/bildirimler`): follow requests waiting for you (Onayla / Reddet) above the notification list
  (new follower, "accepted your follow request", like, comment, rejected post; the 50 newest, then "Daha fazla göster"). Opening one marks it read and goes to the post or
  profile; "Tümünü okundu say" marks all. The header tab shows a badge: unread notifications plus pending requests,
  refreshed on every page change, when the tab regains focus, every minute, and after something on the page changed
  the numbers.
- **Yönetim** (`/yonetim`, admins only; the tab is hidden for everyone else and the page shows a refusal): the
  review queue of FLAGGED posts, oldest first, with the picture, author and caption. "Yayınla" approves at once;
  "Reddet" asks first (the post is taken down and its author notified). If another admin decided first (409/404) the
  card simply goes away. **Reddedilenler** (`/yonetim/reddedilenler`) lists rejected posts (the model's and admins'),
  newest first, 30 at a time; "Yeniden yayınla" (after a confirmation) publishes one and notifies its author. The API
  enforces the role; hiding the tab is only a courtesy.
- **Yeni** (`/yeni`): pick a photo (an image, at most 10 MB, checked before upload) and a caption, with a
  preview. Moderation runs asynchronously, so a new post starts as PENDING and the page asks again every 2
  seconds (up to 30 times) until it is PUBLISHED, FLAGGED (waits for a moderator, visible only to you) or
  REJECTED; after that it says the review is slow and points to the post page. The result card shows a thumbnail of the
  photo that was just posted (the local file, no extra request).

