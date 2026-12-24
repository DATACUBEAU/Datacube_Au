# Account erasure review — 2026-12-03

The production catalog was inspected read-only; no production rows were modified. PR #159's disposable Supabase migration and two-account storage test passed on 9d193c6. Legacy feedback and rate-limit objects are explicitly represented in the CI fixture; this does not reconcile historical production migration provenance.

The account cleanup handler now revokes refresh sessions after schema and billing preflight but before destructive storage or row operations. Revocation failure must preserve local fixture data. Access tokens issued previously can remain valid until expiry, and simultaneous sign-in or signed upload URLs are not fenced by sign-out. Full erasure requires a durable account-deletion state, server-side session checks, storage write fencing and retry/reconciliation design. Do not represent this operation as atomic.

Production FK inventory: auth-linked messages, entitlements, preferences, usage counters, quotas, handoffs and memory summaries have cascade rules. Legacy feedback and activity rows use SET NULL and need explicit cleanup. au_sessions uses a non-cascading user FK. Billing renewal attempts and billing cancellation feedback also cascade; cancellation feedback's subscription reference is SET NULL. Canonical transaction records are not explicitly deleted, but retention of all accounting/audit evidence is not established. Non-FK owner-bearing legacy objects and exact storage ownership require policy review; do not blindly delete or retain them based solely on naming. Review data minimization and required financial retention separately before asserting complete erasure.

No production migrations, real-account deletion tests, signing changes or public APK releases are authorized by this review.


December 5 draft follow-up: storage enumeration rejects null/malformed pages, duplicate paths and unclassified entries; successful remove responses are followed by a second bounded enumeration of both known owner prefixes before auth removal. Regression simulates a residual file despite successful removal and requires the auth row to remain. This detects observed incomplete cleanup, not a durable write fence. Late uploads, signed URLs, unexpired JWTs, unknown bucket layouts, database races and financial retention remain unresolved; no production deployment or deletion.
