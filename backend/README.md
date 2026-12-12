# RAVIKO API (development starter)
Java 17 + Spring Boot 3.3.5. Run with `mvn spring-boot:run` from this directory.
By default it uses an in-memory H2 database for local development. For deployment, configure DATABASE_URL, DATABASE_USER, DATABASE_PASSWORD and PORT using a managed MySQL-compatible database.
Endpoints:
- GET /api/health
- POST /api/auth/register {name,email,password}
- POST /api/auth/login {email,password}
- GET /api/posts?page=0&size=20 (public text feed)
- POST /api/posts with Authorization: Bearer <token> and {body}
Passwords are BCrypt-hashed; raw session tokens are returned once and only SHA-256 hashes are stored. This is an initial API, not a production-ready social network. Add rate limiting, email verification, password reset, abuse controls, media object storage, moderation, privacy controls, backups and security review before public launch. H2 is volatile and is not for production persistence.
