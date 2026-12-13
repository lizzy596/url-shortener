# Abuse-prevention and operations

This document describes the approved abuse-prevention controls for the URL shortener. It is intentionally limited to URL validation, per-IP rate limiting for link creation, and administrator-driven link disablement. These controls do not constitute destination reputation screening or a complete enterprise security program.

## API behavior

### Create a link: `POST /api/links`

The existing request format and successful response remain unchanged. Before parsing the request body, the service applies an in-memory token-bucket limit keyed by client IP. Each admitted request consumes a token, including a request that is later rejected as invalid.

- A valid request continues through the existing creation flow.
- An invalid destination returns `400` using the API's existing error format and must not create a link.
- A request that exceeds the configured limit returns `429` using the existing error format and includes a `Retry-After` header. The value is a whole number of seconds, rounded up and at least `1`.
- If the bounded in-memory bucket map cannot admit a new IP because it has no reclaimable entry, that request is also rate-limited. A partially depleted bucket must not be evicted to make room.

Configure a positive bucket capacity and refill rate. The approved design does not prescribe numeric values; choose and verify them against expected traffic and legitimate client behavior before deployment. The limit applies per process, is shared by clients using the same IP, and resets when the process restarts. It is not a distributed rate limit.

By default, the client IP is taken from the connection peer. Forwarding headers must not be trusted from arbitrary clients. Use proxy-derived addresses only when the immediate peer is explicitly trusted and the proxy chain is resolved according to the deployment's trust configuration.

### Destination URL validation

Creation accepts only absolute HTTP or HTTPS URLs. The scheme comparison is case-insensitive. The URL must have a valid, nonempty host. Reject URLs containing user information, literal whitespace, control characters, backslashes, malformed escapes, or a port outside `1–65535`.

Validation does not repair input. Accepted URLs are stored as submitted. The service does not fetch the destination, perform DNS lookups, or assess destination reputation. Consequently, syntactic acceptance does not establish that a destination is safe or reachable. Existing stored destinations are not revalidated by this control.

### Redirects

The existing redirect route and enabled-link behavior remain unchanged. A disabled link returns the same `404` response as a missing link and must not return a `Location` header. The disabled state is checked when resolving each redirect against the current SQLite state.

A disable operation cannot revoke a redirect that was already in flight, nor can it clear a redirect cached by a client or intermediary. Do not promise that previously issued or cached redirects become unusable immediately.

### Disable a link

`POST /api/admin/links/{code}/disable` has no request body and requires the `X-Admin-API-Key` header.

- Missing or invalid credentials return `401`.
- Credentials are checked before looking up the link, so unauthenticated callers do not learn whether a code exists.
- With valid credentials, an unknown code returns `404`.
- With valid credentials, an existing link returns `204` with no body. Repeating the operation for an already-disabled link also returns `204`.
- The service reports success only after the SQLite write commits.

The configured key must be nonempty. If no key is configured, deny admin requests while leaving existing routes operational. Compare supplied credentials in constant time. This key grants the ability to disable links; there is no corresponding enable operation in this scope.

## Storage and compatibility

The existing SQLite links table gains a `disabled` column with an integer value restricted to `0` or `1`, `NOT NULL`, and a default of `0`. Existing rows remain enabled after migration. No additional tables or link API fields are introduced.

Apply the change using the repository's existing migration mechanism. Before deployment, back up the database and verify the migration against a copy of production data. Confirm that the existing creation and redirect routes, request and response formats, and short codes remain compatible.

## Deployment and operations

- Serve administrative requests over HTTPS. Store the admin key in deployment-managed secret configuration, not source control, images, or logs. Redact `X-Admin-API-Key` in application and proxy logging. Rotate the key through the deployment's secret-management process.
- Do not expose the admin endpoint to untrusted networks unless that exposure is required; authentication remains mandatory regardless.
- Set and document the rate-limit capacity, refill rate, and any trusted-proxy configuration for each deployment. Treat those settings as security-sensitive and review their effect on shared or frequently changing client IPs.
- Monitor `400`, `429`, admin `401`/`404`, redirect `404`, and redirect success rates using the observability facilities already available in the service. Avoid logging full credentials or unnecessary personal data.
- A process restart clears in-memory rate-limit buckets. Multiple application processes have independent buckets; this design does not provide a cluster-wide quota.
- A disabled link remains disabled until changed through an explicitly approved administrative capability or a controlled data operation. There is no public re-enable endpoint in this scope.

## Verification checklist

Before release, verify the implementation and deployment against these checks:

1. Valid HTTP and HTTPS destinations retain the existing creation success contract; malformed, unsupported, or otherwise disallowed destinations return `400` without inserting a link.
2. Creation requests consume tokens before body parsing. Token refill, concurrent admission, `Retry-After` rounding, and behavior when the bucket map is full are tested.
3. Untrusted forwarding headers cannot alter the client IP used for limiting. Trusted-proxy behavior is tested only when explicitly configured.
4. Existing links migrate as enabled. Enabled redirects are unchanged; disabled and missing links both return the existing `404` behavior without a `Location` header.
5. Missing and incorrect admin keys return `401` before link lookup. Correctly authenticated requests return `204` for existing links, including repeated disables, and `404` for unknown links.
6. A redirect request made after a committed disable observes the disabled state. Document that in-flight and client-cached redirects are outside this guarantee.
7. Test deployment with the admin key absent: admin requests are denied and unrelated existing routes continue to work.

Traffic objectives, numeric rate-limit settings, data-retention policy, and broader availability or recovery objectives are not specified by this change and must be established separately if required.