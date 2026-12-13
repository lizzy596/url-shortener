# Abuse response runbook

## Purpose and prerequisites

Use this procedure when a link is reported or suspected to direct users to harmful, deceptive, or otherwise prohibited content. The application provides local destination validation and operator-controlled moderation; it does not provide automated threat intelligence or determine whether a syntactically valid destination is safe.

Before an incident, the service owner must document the approved operator access method, the local moderation CLI invocation, the database location, escalation contacts, and the applicable evidence-retention policy. This repository-independent runbook intentionally does not invent a CLI command or database path. Do not expose the moderation CLI or SQLite file through a public network service.

## Triage and containment

1. Record the report in the approved incident system. Capture the short-link reference, time received, reporter reference if appropriate, and a concise reason. Avoid copying credentials, tokens, or unnecessary personal data into logs or tickets.
2. Verify the report against available evidence using the organization's incident-handling process. Do not visit a suspected harmful destination from an unmanaged or unprotected environment.
3. If immediate containment is warranted, have an authorized operator quarantine or disable the link using the local CLI. Supply a concise reason code or reason as required by the tool. Preserve the exact incident details in the approved incident system rather than placing arbitrary report text in application audit fields.
4. Confirm the operation committed successfully and inspect its audit event. A moderation change and audit event must be atomic. If the command fails or an audit-write failure is reported, do not assume the link was contained; escalate to the on-call service owner and use the approved service-containment procedure.
5. Verify the result through the public redirect route: the blocked link should produce the existing not-found response and no `Location` header. Confirm the response is not cached by controlled intermediaries. Do not disclose to a reporter whether a link exists beyond the approved response contract.

## Investigation and review

1. Identify the link and its current state through authorized local tooling. Review the relevant audit event and bounded operational logs. Do not export raw destinations or request payloads unless the incident owner approves and the evidence-handling policy permits it.
2. Determine whether related links or creation activity require investigation. Use aggregate throttling and redirect metrics for context; metrics are not a substitute for the durable audit journal.
3. If the incident involves suspected account compromise or automated creation, escalate to the identity or platform owner. Rate limiting is process-local, can reset on restart, and may affect clients sharing an address; do not treat it as a complete abuse-prevention boundary.
4. Keep the link in `QUARANTINED` while a decision is pending. Use `DISABLED` when the response is intended to be an explicit operational disablement. Follow local policy for choosing between these states; both must be blocked at redirect time.

## Restoration

Restore a link to `ACTIVE` only when an authorized reviewer approves restoration and the destination has been reviewed under the applicable policy. The moderation CLI must revalidate the stored destination before restoration. If it fails validation, do not bypass the check or edit the database manually; remediate through an approved, audited process and retest the resulting destination.

After restoration, verify the committed state and test a redirect. Record the decision and supporting reference in the approved incident system. Do not claim that local URL validation establishes the destination is free of phishing or malware.

## Service and data incidents

### Audit write failure or SQLite contention

Creation and moderation must roll back if their audit event cannot commit. Treat a reported audit-write failure as an operational incident: preserve error details with sensitive values redacted, check database availability and SQLite lock contention, and alert the service owner. Do not manually mark an operation successful if its transaction did not commit. Use the documented backup and recovery procedure if database integrity is in doubt.

### Suspected exposure of the database or audit records

Restrict access using the approved operating-system controls, preserve evidence according to incident policy, and notify the security and data owners. The database contains mappings, moderation state, and audit references; protect backups and restored copies to the same standard as the live database. Determine whether the exposure changes any approved notification or retention obligations.

### Rate-limit evasion or collateral throttling

Check whether forwarded client identity is being trusted only from approved proxies and whether those proxies replace inbound forwarding headers. Investigate shared-address effects before lowering limits. Do not deploy additional serving replicas while relying on process-local quotas unless the resulting behavior has been explicitly accepted or a tested shared limiter is in place.

## Closure and follow-up

Before closing the incident:

- Confirm the final link state and that the redirect behavior matches it.
- Preserve audit records and supporting evidence under the approved retention policy.
- Record the decision, timeline, owner, and any follow-up action in the incident system.
- Review whether additional links, credentials, accounts, or infrastructure require action.
- Assign owners and due dates for control gaps, monitoring changes, or deployment fixes.
- If behavior differed from this runbook, update the implementation or documentation and add a regression test before treating the incident as resolved.
