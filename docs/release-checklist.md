# Release checklist

## Scope

- [ ] Release type chosen: teacher demo / public preview / production.
- [ ] Included features and explicitly deferred backlog items listed.
- [ ] Release owner, support owner, rollback owner named.
- [ ] Version/commit recorded; changelog/release notes prepared.
- [ ] No secrets in git, logs, screenshots, commit messages, or chat.

## Application and CI

- [ ] Current `master` synced; working tree clean; no unrelated generated changes.
- [ ] `git diff --check`.
- [ ] `./lila.sh scalafmtCheckAll`.
- [ ] `./lila.sh test` (targeted modules + full suite if feasible).
- [ ] `pnpm install`.
- [ ] `pnpm test`.
- [ ] `pnpm run lint`.
- [ ] `pnpm run check-format`.
- [ ] `pnpm run workspace-check`.
- [ ] `./ui/build`.
- [ ] GitHub CI `CI`, `Build server`, `Lint code`, `Build assets` green.
- [ ] Required checks enabled on `master`; release commit SHA matches CI SHA.
- [ ] Scala Steward, if enabled, can create PRs with a repo PAT or repo-level Actions PR permission.

## Production infrastructure

- [ ] Domain + TLS; `LILA_DOMAIN`, `LILA_URL`, `LILA_DOMAIN`, route URLs match public URL.
- [ ] Reverse proxy/Caddy and `lila-ws`; websocket connectivity; secure/httpOnly cookies.
- [ ] Secrets injected outside repo; session secret, API keys, provider secrets, email secrets rotated.
- [ ] MongoDB replica set: `PRIMARY` + `SECONDARY`; `rs.status()`; no `No primary node`.
- [ ] MongoDB restart test for `mongodb` + `mongodb_secondary`; site recovers without manual commands.
- [ ] Redis persistence/config; Fishnet + Stockfish; no orphan development bots.
- [ ] Resource limits appropriate for host RAM/CPU; app + Mongo + Redis + `lila-ws` coexist.
- [ ] Backups for MongoDB + persistent data; restore tested; retention set.
- [ ] Monitoring + alerts: HTTP 5xx, container restarts, disk, memory, CPU, Mongo replica, Fishnet, logs.
- [ ] Legal/compliance: AGPL, NOTICE, attribution, privacy policy, terms acceptance, data retention/export/delete.
- [ ] Email delivery verified; disposable-email policy reviewed.
- [ ] No Lichess branding; Taktikon name/logo/icons; remaining `lichess-org` references are infrastructure/attribution only.

## Final gate

- [ ] `docs/qa/smoke.md` completed on production-like build.
- [ ] Screenshots/video for user-visible changes; light + dark; desktop + mobile.
- [ ] Full restart test: stop/start containers; run smoke; inspect errors.
- [ ] Public URL + local URL smoke; CloudPub/temporary tunnel removed if not intended.
- [ ] Rollback procedure tested or documented; release tag created.
