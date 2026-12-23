# Multi-user: status

The multi-user feature is **built and complete** (phases 0-7, all approved). It is **off in production**:
`APP_MULTI_USER_ENABLED` is not set, so the app is the single-user app. Nothing here is open work until the owner
starts the pre-launch test.

## What exists

- Signup with a single-use invite code; one database per user (`running_u_<id>`); the owner's `running` DB is never
  migrated or reused.
- Per-tenant datasource, JPA and scheduler routing (`TenantRegistry`, `TenantContextFilter`, `TenantJobRunner`).
- Source modes `STRAVA`, `GARMIN`, `BOTH`; the capability matrix and `/unavailable` page; the Strava guard
  (`ModeGuardedStravaClient`).
- `/admin/users` (OWNER only): counts, last sync, disable/enable, invites, delete with typed name.
- Disable invalidates the session; delete calls Strava `oauth/deauthorize` first, then archives the tenant DB by
  rename. OWNER is always refused. The app never drops a database.
- Nightly backup of all databases: `bash deploy/backup.sh`, installed by `deploy/install-systemd.sh`.

Design, owner-safety rules and the "do not reintroduce" review corrections:
[`archive/multi-user-design.md`](archive/multi-user-design.md) (frozen reference; flag off).
Which page needs which source: [`multi-user-capabilities.md`](multi-user-capabilities.md).

## Owner decisions

- 2026-11-19: keep the flag-off path and `InMemoryUserDetailsManager`. Removing them is not done; they are the
  safety net while the flag is off.
- No Flyway (D8); `ddl-auto` stays off whenever multi-user is on.

## Pre-launch checklist (before inviting anyone)

1. Restore a copy of the database, start the app with the flag on, sign up a second person, click "Koppel Strava",
   finish, and watch `/backfill`. The real Strava round trip is the main untested path.
2. After one failed signup/login from a phone on mobile data, check `select action, username, ip from auth_audit
   order by id desc limit 5` in `running_control`: `ip` must be the phone's public address, not `127.0.0.1`/`172.x`.
3. Run `bash deploy/backup.sh`, then a flag-on run on the restored copy, then set `APP_MULTI_USER_ENABLED=true` in
   `deploy/.env` and recreate the stack.
4. Install the systemd units (`bash deploy/install-systemd.sh`) on the serving machine, otherwise there is no
   nightly all-databases backup.
5. Test the real Strava `oauth/deauthorize` call behind the delete action; it is mocked in `AdminUsersIT`.

The per-phase build log and earlier owner answers are in [`archive/MULTI_USER_PROGRESS.md`](archive/MULTI_USER_PROGRESS.md).
