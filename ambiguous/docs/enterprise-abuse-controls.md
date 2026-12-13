# Enterprise abuse controls and operational requirements

## Status and scope

This document describes the approved design and the requirements an implementation and deployment must satisfy. It is not evidence that a particular control is already implemented or enabled. Verify the deployed application, configuration, database migration, and tests before relying on any control described here.

The design preserves existing HTTP routes, methods, request schemas, and successful response contracts. It keeps redirects public and uses a local operator CLI for moderation; it does not introduce a public moderation endpoint, external identity provider, multi-tenant infrastructure, or third-party threat-screening service.

## Behavior contract

### Destination validation

Validate the exact destination string that will be stored and later used in the `Location` header. Validation must be local: do not resolve DNS names or make network requests as part of validation.

Accept only absolute HTTP or HTTPS URLs with a valid host. If a port is present, it must be numeric and in the range 1–65535. Reject user information, malformed encoding, raw whitespace, control characters, backslashes, and ambiguous authorities. Do not silently normalize an input into a different destination after validating it. Apply the same rules to destination updates, if the application has an update route, and before restoring a link to `ACTIVE`.

Syntactic validation is not a malware or phishing verdict. A URL passing validation must not be represented to operators or users as having been threat-screened.

### Link states and redirects

Links have one of these persisted states:

- `ACTIVE`: eligible for the existing successful redirect response, provided the stored destination passes the applicable redirect-time safety check.
- `DISABLED`: not eligible for redirection.
- `QUARANTINED`: not eligible for redirection while under review.

At redirect time, read the current link state from SQLite; do not make the decision from a potentially stale application cache. Preserve the existing redirect success contract for an eligible `ACTIVE` link. For a blocked or unknown link, use the existing not-found response and do not include a `Location` header. Set `Cache-Control: no-store` on redirect responses and configure any intermediaries under operator control not to cache them.

Disabling or quarantining a link must take effect for subsequent server-side redirects after the moderation transaction commits. Previously issued redirects or client-side caches cannot be reliably revoked; account for that limitation when responding to an incident.

### Rate limiting

Apply independently configurable token buckets to write and redirect traffic, with a higher allowance for redirects. Key requests by a verified principal when one is available; otherwise use the peer socket address or an address supplied by explicitly trusted proxy configuration. Ignore forwarded headers from untrusted peers. A trusted proxy must replace, not merely append to, client-supplied forwarding identity.

Bound limiter memory and expire idle entries. Return HTTP `429` and a useful `Retry-After` value when a request is throttled. Keep throttling error bodies compatible with the application's established error format where applicable. Rate-limit state is process-local and resets on restart; it is not a durable or cross-replica quota. The approved initial deployment contract is one serving process. Do not deploy multiple serving replicas expecting a shared limit without adopting and testing shared limiter state.

Tune write and redirect budgets separately. Shared client addresses can cause collateral throttling, while untrusted forwarding headers can enable evasion. Monitor these effects before changing limits.

### Moderation and authorization

Moderation is performed through a local operator CLI, not a public HTTP endpoint. The CLI must support disabling, quarantining, and restoring a link, require a reason, and revalidate the stored destination before restoring `ACTIVE` status. Restrict CLI invocation and SQLite file access to trusted operating-system identities. Do not treat possession of a public link as authorization to manage it.

Link creation and any existing management operations must follow the application's configured authentication and authorization model. This design does not choose an identity provider. Operators must document how authorized users and service accounts are established and how CLI access is granted, reviewed, and revoked in the deployment environment.

### Audit and operational logs

Commit a successful creation or moderation state change and its audit event in the same SQLite transaction. If the audit event cannot be written, roll back the state change. Keep transactions short and use a bounded SQLite busy timeout. Audit records must not be updated or deleted by ordinary application workflows.

The audit journal records event ID, UTC occurrence time, action, actor type and reference, link reference, request ID when available, prior and resulting status, outcome, and reason code. Record a verified principal or operator reference when available; otherwise use a pseudonymous client reference. Do not put raw destinations, credentials, or arbitrary request payloads in the audit journal.

Emit structured, bounded, redacted operational logs for rejected or failed actions. Provide aggregate metrics for throttling, redirect outcomes, and audit-write failures. Do not use full URLs, secrets, or other sensitive values as metric labels. Restrict access to logs and audit data, and set retention only after the applicable organizational policy is confirmed.

## SQLite migration and compatibility

Retain existing link mappings, short codes, and destination columns. Add a non-null `status` field with default `ACTIVE` and a constraint limiting values to `ACTIVE`, `DISABLED`, and `QUARANTINED`. Legacy rows should receive `ACTIVE` during migration, but must not redirect if their stored destination fails the required redirect-time validation.

Create the audit table with the fields described above. Preserve required audit records in backups. Before migration:

1. Back up the database and verify that the backup can be opened.
2. Inventory existing destinations for values that fail the new validator. Preserve mappings; identify a remediation path rather than silently deleting or rewriting links.
3. Confirm the deployed binary enforces status before exposing redirects after migration.
4. Record the migration and rollback procedure and assign an operator responsible for the change.

A pre-upgrade binary may ignore link status. Do not roll back to one while serving redirects. If the only available rollback binary does not enforce status, take redirects offline until a status-aware version is restored. Test restoration of mappings, status, and required audit records together.

## Production decisions required before release

The design deliberately does not invent numerical service objectives or retention periods. The service owner and operations team must record and approve:

- Expected peak and sustained request volumes, separately for link management and redirects.
- Availability, throughput, and tail-latency objectives for those operations.
- Recovery time and recovery point objectives, plus backup frequency and restore-test cadence.
- Audit and operational-log retention, access policy, and any applicable data residency or compliance requirements.
- Write and redirect rate-limit budgets, burst behavior, and trusted proxy configuration.
- The acceptable time for a committed moderation action to take effect across the deployment and any controlled intermediaries.

Do not describe these values as met until representative load, failure, migration, and restore tests demonstrate them.

## Release verification checklist

Before release, attach evidence for each applicable item:

- Existing routes, methods, request formats, successful response bodies, and status codes remain compatible.
- URL tests cover HTTP and HTTPS, missing or invalid hosts, user information, malformed encoding, whitespace, control characters, backslashes, ambiguous authorities, and ports outside 1–65535.
- Invalid create or update requests return the established `400` error format and do not create or change a link.
- Throttling tests cover write and redirect buckets, boundary and burst behavior, bounded state, idle expiry, `429`, and `Retry-After`.
- Spoofed forwarding headers do not change the client identity when the peer is untrusted.
- `DISABLED`, `QUARANTINED`, and unknown links return the existing not-found behavior without `Location`; an `ACTIVE` link retains the existing redirect success contract.
- A committed moderation change is visible to the next redirect lookup, and redirect responses carry `Cache-Control: no-store`.
- The CLI rejects missing reasons, enforces permitted transitions, and revalidates a destination before restoration.
- Audit events commit atomically with create and moderation operations; induced audit-write failures roll back the associated state change.
- Logs and metrics do not expose raw destinations, credentials, or unbounded user-controlled values.
- Migration preserves mappings, gives legacy rows the intended default, and safely handles invalid legacy destinations.
- Concurrent SQLite writes, backup and restore, and the documented rollback path have been tested.
- Availability, latency, throughput, recovery, retention, and cache-effect objectives have named owners and approved values.
