# Link lifecycle

Link expiration and password protection are optional creation-time settings. Existing links remain non-expiring and unprotected. v1 does not provide an endpoint to modify or remove these settings after creation.

## Creation

`POST /api/v1/urls` accepts the existing request fields plus optional `expiresAt` and `password` fields. `expiresAt` must be an ISO-8601 UTC instant with a literal `Z` suffix. Numeric offsets (including `+00:00`), malformed values, and instants at or before creation time return `400 Bad Request`. A link is expired when the current time is equal to or later than its expiration instant.

A password must be non-empty and no more than 1024 UTF-8 bytes. It is neither trimmed nor silently truncated. The service stores a salted Argon2id verifier, never plaintext, and does not include the password or verifier in responses. Creation requests should use HTTPS and their bodies must be redacted from logs and tracing.

## Redirect and authorization

For a protected link, provide the password using the `X-Link-Password` header on each request. Do not send passwords in URLs or query strings. Verification is per request: no cookies or multi-request sessions are created.

Request checks are ordered as follows: resolve the short code; check expiration; verify the password if configured; then perform the redirect. Unknown codes retain the existing not-found behavior. Expired links return `410 Gone` before password verification. Active protected links with a missing or incorrect password return `401 Unauthorized`. Neither denial may include the destination or a `Location` header. Active unprotected links retain existing redirect behavior. Responses use `Cache-Control: no-store` to prevent cached redirects from outliving authorization or expiration decisions.

## Persistence and counting

The SQLite schema stores expiration as nullable epoch seconds and nanoseconds, preserving the full `Instant` precision, and stores a nullable encoded Argon2id password hash. Existing rows remain unchanged and retain their click totals after the additive migration.

Count a click once for each authorized redirect whose database increment commits. Denied requests do not count; stats reads do not count. Use an atomic database-side increment so concurrent requests, including requests handled by separate instances sharing the database, cannot lose updates. Recheck expiration as part of the final update decision, and do not redirect if the update does not affect exactly one row. A committed click remains counted if the client disconnects afterward.

Apply the schema migration before deploying code that uses these fields. Drain older redirect-serving instances before allowing creation of expiring or password-protected links. Require HTTPS for password traffic, redact passwords and hashes from logs and tracing, and rate-limit verification attempts.
