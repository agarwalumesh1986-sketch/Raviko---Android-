# RAVIKO API (development starter)

Java 17 + Spring Boot 3.3.5. Run with `mvn spring-boot:run` from this directory.

By default it uses an in-memory H2 database for development. For deployment, configure `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` and `PORT` with a persistent MySQL-compatible database.

## Container build

A Dockerfile is included. From the repository root:

```bash
docker build -f backend/Dockerfile -t raviko-api .
```

Run the image by supplying the database connection as environment variables. Example (replace values with your managed database details; do not commit real passwords):

```bash
docker run --rm -p 8080:8080 \
  -e PORT=8080 \
  -e DATABASE_URL='jdbc:mysql://YOUR_DB_HOST:3306/raviko?useSSL=true&serverTimezone=UTC' \
  -e DATABASE_USER='YOUR_DB_USER' \
  -e DATABASE_PASSWORD='YOUR_DB_PASSWORD' \
  raviko-api
```

For media uploads, mount a persistent volume and set `RAVIKO_MEDIA_DIR` to its mount path. Example local container run (replace the database values with your managed database details):

```bash
docker volume create raviko-media
docker run --rm -p 8080:8080 \
  -v raviko-media:/data/media \
  -e PORT=8080 \
  -e RAVIKO_MEDIA_DIR=/data/media \
  -e DATABASE_URL='jdbc:mysql://YOUR_DB_HOST:3306/raviko?useSSL=true&serverTimezone=UTC' \
  -e DATABASE_USER='YOUR_DB_USER' \
  -e DATABASE_PASSWORD='YOUR_DB_PASSWORD' \
  raviko-api
```

The media volume must be backed up and retained when containers are replaced. A local Docker volume is suitable for a single-host deployment only; it is not shared across multiple application instances. For scalable hosting, move uploads to private object storage and keep authorization checks on downloads.

The container image is only a packaging step. It does not create a hosting account, provision a persistent database, configure a public HTTPS domain, or deploy the service. Do not use the default in-memory H2 database for a public launch.

## Implemented API routes

- `GET /api/health`
- `GET /api/admin/reports?status=pending` and `PATCH /api/admin/reports/{reportId}` (admin-only report review; configure `RAVIKO_ADMIN_EMAIL` to the exact registered admin account email; when blank, admin routes remain disabled)
- `POST /api/media` (multipart upload; authenticated; 25 MB limit)
- `GET /api/media/{mediaId}` (authenticated download; visibility and block rules apply)
- `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/logout`
- `GET /api/posts?page=0&size=20`, `POST /api/posts`, `POST /api/posts/{postId}/like`
- `GET/POST /api/posts/{postId}/comments`
- `POST /api/posts` accepts text and/or an uploaded `mediaId`; upload media first with `POST /api/media`
- `GET /api/users/search?q=...`
- `POST/DELETE /api/users/{id}/follow`
- `POST /api/users/{id}/friend-request`, `GET /api/users/friend-requests`
- `POST /api/users/friend-requests/{requestId}/accept` and `/decline`
- `POST/DELETE /api/users/{id}/block`
- `GET/PATCH /api/profile`
- `POST /api/chats`, `GET /api/chats`, `GET/POST /api/chats/{chatId}/messages`
- `GET /api/notifications`, `GET /api/notifications/unread-count`
- `POST /api/notifications/{id}/read`, `POST /api/notifications/read-all`
- `POST /api/creator/enable` (turn on Creator Mode for the signed-in account)
- `GET /api/creator/dashboard` (creator profile metrics, ledger totals and unique daily post views)
- `POST /api/posts/{postId}/view` (counts at most one view per signed-in viewer per post per day; own-post views are excluded)
- `POST /api/posts/{postId}/watch/start`, `/heartbeat`, `/stop` (server-timed watch sessions; each heartbeat accepts only a plausible server-measured interval, and a session qualifies after 30 seconds)
- Creator dashboard includes server-timed watch-time and deduplicated qualified daily-view development metrics; a viewer can qualify at most once per post per day. Active watch sessions are limited and stale sessions expire. These metrics are not connected to payouts or ad revenue
- `GET /api/creator/eligibility` (current program status and general requirements)

Set `RAVIKO_ADMIN_EMAIL` in the deployment environment to the exact email address of the registered admin account. Admin report-review endpoints return 403 unless the authenticated account matches this configured email; leaving it blank disables admin access. Never expose admin controls based only on a client-side flag.\n\nProtected routes require `Authorization: Bearer <token>`. Passwords are BCrypt-hashed; raw session tokens are returned once and only SHA-256 hashes are stored.

## Not production-ready yet

This is a development backend starter, not a deployed public service. H2 is volatile and not suitable for production persistence. Before public launch it still needs production database provisioning, HTTPS hosting, rate limiting, email verification, password reset, session lifecycle hardening, media object storage, moderation/reporting, privacy controls, backups, security review and end-to-end Android integration. Chat currently uses request/response APIs; realtime delivery and push notifications are not implemented.

## Deploy to Render (single instance)

The repository root contains `render.yaml`. In the Render dashboard choose **New → Blueprint**, connect this repository, and select the `fix/feed-video-fill` branch. Review the detected `raviko-api` service and its Starter plan plus 1 GB persistent disk before applying it; these resources may incur charges. Do not modify or replace any unrelated service.

This initial Blueprint uses a file-backed H2 database and stores uploaded media under `/var/data/media` on the same persistent disk. It is intended for a single-instance pilot only. Keep the persistent disk attached; deleting it deletes the database and uploaded media. Back up the disk data before upgrades or migrations. Do not scale this service to multiple instances.

After deployment, verify `https://YOUR-SERVICE.onrender.com/api/health` returns JSON with `status: ok` and `service: raviko-api`. Then configure that exact HTTPS base URL in the Android app under Profile → Server Settings. Test registration, login, text post, image/video upload, and media playback before inviting users.

Before a public production launch, replace file-backed H2 with managed MySQL, move media to durable object storage, configure backups, add email verification/password recovery, rate limiting, monitoring and a security/privacy review. Never place database credentials or private tokens in Git.
