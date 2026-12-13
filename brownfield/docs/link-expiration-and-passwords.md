# Link expiration, password protection, and click counts

Links may optionally have an expiration time, a password, or both. These settings are supplied at creation and cannot be changed afterward in v1. Existing links remain usable without either setting.

## Create a link

`POST /api/v1/urls` accepts the existing fields and optional `expiresAt` and `password` JSON fields. Omitted or `null` values disable the corresponding feature. An empty password is invalid.

`expiresAt` must be an ISO-8601 UTC instant ending in the literal `Z`, for example `2026-12-31T23:59:59Z`. Numeric offsets, including `+00:00`, malformed values, and timestamps at or before the captured creation time are rejected with `400 Bad Request`. The link expires when the current instant is greater than or equal to `expiresAt`.

Passwords are bounded to 1024 UTF-8 bytes, are not trimmed or truncated, and are stored only as salted Argon2id hashes. The creation response never includes the password or its hash. Use HTTPS and redact password-bearing request fields from logs, tracing, and error reporting.

## Open a link

Send a protected link's password in the `X-Link-Password` request header. Do not put it in a query string, path, or fragment. Authorization applies only to that request; the service creates no cookie or session state, so later requests must supply the header again.

- An active unprotected link keeps the existing redirect behavior.
- An active protected link returns `401 Unauthorized` when the header is missing or invalid.
- An expired link returns `410 Gone`, even if a correct password is supplied. Expiration is checked before password verification.
- Unknown short codes retain the existing not-found response.

Denial responses must not include the destination or a `Location` header. Redirect and denial responses use `Cache-Control: no-store`. Passwords must not be logged, and verification attempts should be rate-limited.

## Click counts

A click is counted once when an authorized redirect's atomic database increment commits. Expired links and requests with missing or incorrect passwords do not increment the count. Retries and repeat visits count as separate requests. A committed click remains counted if the client disconnects before receiving the redirect.

The database update must increment the stored value atomically (`total_clicks = total_clicks + 1`) rather than writing an application-computed count. Recheck expiration at the click update so a link that expires while password verification or a database write is in progress is not redirected or counted. Do not send a redirect if the increment fails.

## Database upgrade

The additive SQLite migration adds nullable expiration and password-hash columns without rebuilding existing rows. Expiration is represented by epoch seconds plus nanoseconds to preserve `Instant` precision; both are `NULL` for a non-expiring link. `password_hash` is `NULL` for an unprotected link. Existing click totals are preserved. Apply the migration before deploying code that reads or writes these fields, and ensure old redirect-serving instances are drained before creating protected or expiring links.
