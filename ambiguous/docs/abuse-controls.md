# URL shortener abuse controls

This guide describes the approved design and the checks required before rollout. The repository and running service have not been verified against this guide. Confirm the existing redirect paths, response formats, migration procedure, deployment configuration names and defaults, and the proposed admin route and header before publishing a client contract or deploying the controls.

The scope is limited to destination validation on creation, per-IP creation throttling, and administrative link disablement. The service remains a single Java process backed by SQLite. Existing routes and successful response formats are preserved; the disabled flag is internal and is not added to public payloads.

## Link creation

`POST /api/links` applies the IP rate limit before processing the request. A throttled request receives `429 Too Many Requests` with a `Retry-After` header expressed in whole seconds. Clients should wait at least that long before retrying. The delay is not a reservation: concurrent requests can consume capacity before the retry arrives.

An admitted request whose destination fails validation receives `400 Bad Request` in the existing error format. Neither throttled nor invalid requests create a link. The destination must be an absolute `http` or `https` URI with a valid, nonempty host and a valid port if one is supplied. User information, malformed escapes, whitespace, control characters, and backslashes are rejected. Accepted destination strings are stored without rewriting. Validation does not fetch the destination, resolve DNS, assess reputation, or revalidate existing links.

## Rate-limit configuration

- Configure a positive burst capacity and refill rate, a maximum number of tracked IPs, and a bounded retry interval for requests from new IPs when tracking is full. Record the deployed settings in the release checklist.
- Use the normalized socket peer IP unless the deployment explicitly configures trusted proxies and uses the framework's trusted client-IP resolution. Do not trust forwarding headers from arbitrary peers. Confirm that the deployed topology does not unintentionally group all clients under the proxy's IP.
- Clients sharing a public IP also share a quota. When tracking is full, known IPs remain subject to their own buckets; new IPs may temporarily receive `429`. Idle buckets are removed only after they would have refilled completely.
- Buckets are held in memory and reset when the Java process restarts. Creation quotas do not apply to the existing redirect routes.

## Disable a link

The approved design proposes `POST /api/admin/links/{code}/disable` with `X-Admin-API-Key` and no request body. Confirm the route and header in the repository before use. Supply the static key through deployment secret configuration, use HTTPS for admin traffic, and redact the key header in application and proxy logs. Admin requests must fail closed when no key is configured.

| Status | Meaning |
| --- | --- |
| `204 No Content` | The link exists and is disabled. Repeating the operation succeeds even if the link is already disabled. Success is sent only after the database change commits. |
| `401 Unauthorized` | The key is missing or invalid. Authentication is checked before revealing whether a code exists. |
| `404 Not Found` | The authenticated request names an unknown code. |

Before disabling a link, confirm the short code against the abuse report or operator ticket. After receiving `204`, verify that a fresh request reaching the service on the existing redirect route returns the usual `404` with no `Location` header. Do not follow the destination to verify disablement. If the client times out without a response, retrying the same authenticated operation is safe. No re-enable endpoint is included in this release.

Enabled links retain their existing redirect status, headers, and destination. Redirect lookups begun after a successful disable must observe the committed flag. Disablement cannot revoke a redirect already cached by a browser or intermediary. Confirm redirect caching behavior before promising a takedown time; where an intermediary is under operator control, follow its existing cache-purge procedure if needed.

## Release checklist

1. Confirm the existing API routes and error formats, the admin route and header, and the deployed settings for rate limiting and trusted proxy handling. Verify that the configured admin key is not exposed through logs or configuration output.
2. Take a consistent SQLite backup using the deployment's supported procedure and verify that it can be restored. Rehearse the repository migration on a copy of legacy data. The new internal flag must default to enabled for existing and newly created links without changing their codes or destinations.
3. Verify unchanged successful creation and enabled redirects. Test representative invalid destinations on admitted creation requests: expect `400` in the existing format and no inserted row. Confirm accepted destination strings are not rewritten.
4. Test concurrent creation requests against one IP: token consumption must not exceed the configured burst plus tokens refilled during the test. Verify `429` with a whole-second `Retry-After`, recovery after refill, and the behavior of known and new IPs at tracking capacity. Confirm forwarding headers are ignored unless they come through the configured trusted proxy path.
5. Test missing and invalid credentials, fail-closed behavior without a configured key, authenticated unknown codes, repeated disable calls, and redirect lookups started after a successful disable. Restart the service and confirm disabled links still return `404` without `Location`.
6. Rehearse rollback before production deployment. Do not roll back to a build that ignores the disabled flag while it can serve public redirects; that would reactivate disabled links. A pre-release backup also lacks later writes and disablements. If no compatible rollback preserves enforcement, keep public redirects offline until the required state is restored and enforcement is verified.
