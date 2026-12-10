# DataCube AU — agent entry point

Before changing code, read [the release handoff](docs/DATACUBE_AU_BETA_RELEASE_HANDOFF_2026-12-10.md) in full. It is the current operational release handoff and records verified repository state, release intent, open work, known risks, and the required route to a normal release APK.

## Working rules

1. Fetch the latest `main`, inspect open PRs and the canonical execution ledger [#164](https://github.com/DATACUBEAU/Datacube_AU/issues/164) before acting. Do not assume old chat summaries or historical green checks describe current main.
2. Preserve existing package identity, authentication, offline/local-first architecture, user data, original signing identity, version-code monotonicity, and approved product contracts.
3. Do not rewrite completed work, duplicate CI pipelines, silently close PRs, or merge draft/stacked PRs without checking ancestry and current review status.
4. Android source changes are made and reviewed in GitHub; **CircleCI is the designated Android compile/test/unsigned-APK artifact pipeline**. Do not run redundant local Android builds unless explicitly requested or required to diagnose a reproducible failure that CircleCI cannot inspect.
5. Do not sign, publish, deploy, change production database state, activate payment, or change advertising delivery as an incidental side effect. These require explicit authorization and their documented gates.
6. Report exact commit SHAs, PRs, commands, actual test results, and blockers. Never describe a planned or historical check as a current pass.
7. Keep release scope focused. Do not hold a normal release for non-critical polish or backlog completion. Fix only genuine release blockers before launch; record non-critical bugs and improvements for routine post-release updates.

## Current handoff

- Main at handoff: `6ab3c7b8c6984996bd9b63ee5dfa7c76735e3424`.
- Consolidated candidate: draft PR #213, commit `5cf7f8f68f667f39d15a0e5b64ad83824d482fc4`.
- Startup warmup change: draft PR #220, commit `8521ef900dd6fdb176dae209a4922129aaa1fee6`, stacked on the candidate.
- CircleCI evidence-gate change: draft PR #221, commit `67f0d68fdf6bd2859840cb39597ca907bea0e466`, based on `circleci-project-setup`.
- Billing request-body hardening: draft PR #219, commit `16e43cc4aaba60c9e94e863e243d3a8768050a9f`.
- Canonical progress log: issue #164.

The detailed handoff is authoritative for what is and is not verified. Update it and ledger #164 when material release facts change.
