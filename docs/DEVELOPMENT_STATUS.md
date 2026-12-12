# RAVIKO development status — 12 December 2026

## Verified
- Android debug APK assembled successfully by GitHub Actions (run 48998786087).
- APK artifact uploaded as `raviko-debug-apk`.
- Android app currently supports a local feed prototype, text posts saved on-device, local gallery image/video selection, camera video capture handoff, like toggle and Android text share sheet.
- Backend starter added: Spring Boot 3 / Java 17, health endpoint, registration/login endpoints, BCrypt password hashing, hashed bearer-session tokens, public text feed and authenticated text-post creation.
- Android INTERNET permission added.
- Backend Maven CI workflow added and is running.

## Not yet complete
- Backend CI result must be checked.
- No production backend deployment or managed persistent database exists yet.
- Android app is not yet connected to the backend; no server URL is configured.
- No production media storage, realtime messaging, push notifications, moderation, reporting, privacy controls, or app-store release signing.
- APK is a debug/test build and has not been installed or device-tested.

## Deployment safety
Do not commit database passwords, API keys, signing keys, or tokens. Configure deployment secrets in the hosting provider. H2 is only the default in-memory development database; production must use a managed persistent database and reviewed migrations.
