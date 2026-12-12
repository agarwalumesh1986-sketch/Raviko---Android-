# RAVIKO API (development starter)

Java 17 + Spring Boot 3.3.5. Run with `mvn spring-boot:run` from this directory.

By default it uses an in-memory H2 database for development. For deployment, configure `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` and `PORT` with a persistent MySQL-compatible database.

## Implemented API routes

- `GET /api/health`
- `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/logout`
- `GET /api/posts?page=0&size=20`, `POST /api/posts`, `POST /api/posts/{postId}/like`
- `GET/POST /api/posts/{postId}/comments`
- `GET /api/users/search?q=...`
- `POST/DELETE /api/users/{id}/follow`
- `POST /api/users/{id}/friend-request`, `GET /api/users/friend-requests`
- `POST /api/users/friend-requests/{requestId}/accept` and `/decline`
- `POST/DELETE /api/users/{id}/block`
- `GET/PATCH /api/profile`
- `POST /api/chats`, `GET /api/chats`, `GET/POST /api/chats/{chatId}/messages`
- `GET /api/notifications`, `GET /api/notifications/unread-count`
- `POST /api/notifications/{id}/read`, `POST /api/notifications/read-all`

Protected routes require `Authorization: Bearer <token>`. Passwords are BCrypt-hashed; raw session tokens are returned once and only SHA-256 hashes are stored.

## Not production-ready yet

This is a development backend starter, not a deployed public service. H2 is volatile and not suitable for production persistence. Before public launch it still needs production database provisioning, HTTPS hosting, rate limiting, email verification, password reset, session lifecycle hardening, media object storage, moderation/reporting, privacy controls, backups, security review and end-to-end Android integration. Chat currently uses request/response APIs; realtime delivery and push notifications are not implemented.