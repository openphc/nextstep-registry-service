# nextstep-registry-service

`registry-service` of Next Step, the care-navigation app for the OpenPHC pilot (HRP and NCD, Ballabhgarh). Java 25 and Spring Boot.

**Status:** member search and open API (OPHC-187, part of OPHC-58): `POST /api/members/search` (name or phone in the JSON body, never in the URL) and `GET /api/members/{id}`. Every call needs the access token from user-service, checked against its JWKS (`USER_SERVICE_JWKS_URI`). The database user must be a member of `nextstep_app`.

## What it does

* Next Step's members (patients): register a walk-in, import from RCH and NCD, create from the MPI when CCE reports one.
* Search and open: facility users find any member in their district; ASHAs see only the members mapped to them. Every search and open is audited.
* Applies the access rule from the scope the caller passes (places and facilities covered, ASHA mapping).
* The only Next Step caller of the MPI and the facility registry; keeps a local facility copy.

## What it owns (proposed, to confirm)

* `member` schema (members, identifiers, programmes, consent, `member_user`)
* `masterdata`: `location_type`, `location`, `facility_type`, `facility`, `location_facility`
* `audit.member_access`

One writer per table: only the owner writes; other services may read the shared reference tables. Schemas group tables by subject. The database lives in `nextstep-database`.

## Talks to

* mpi-service
* facility-registry-service

## Queues (RabbitMQ)

None. RabbitMQ delivers at least once, so every consumer is idempotent on the alertId or the CCE message ID.

## API

* `/api/members/*` search, open, register (the app reaches it through the gateway with the same JWT)

## Notes

A separate registry service, so it can later serve CARE as well as Next Step. The v0.5 SQL functions (`search_members`, `open_member`, `register_member`) live in `nextstep-database`.

## Jira

OPHC-54, 57, 58, 72, 161, 173. Board: OPHC (mdtlabs.atlassian.net).

## Configuration

Read from environment variables, set by Kubernetes (see `nextstep-deploy`): `SPRING_PROFILES_ACTIVE`, `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` (secret), `RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD` (secret). The database user's `search_path` is set on the user, so code uses plain table names. Health endpoints: `/actuator/health/liveness` and `/actuator/health/readiness` on port 8080.

## Build and run

```bash
mvn -B verify                      # tests
docker build -t nextstep-registry-service .      # image
```

## CI and deploy

`.github/workflows/ci.yml` runs the tests, and on `main` calls the reusable workflow in `nextstep-deploy` to build `ghcr.io/openphc/nextstep-registry-service` and point dev at it; Argo CD deploys it. Both jobs are skipped until the repo has a `pom.xml`. Needs the repository secret `DEPLOY_REPO_TOKEN`. To deploy the service, add its overlay in `nextstep-deploy` (see `templates/README.md` there).

## Rules

* The repo is public: never commit a secret, a token, a patient name or phone number, or real data. Use synthetic data in tests.
* Only IDs cross the CCE boundary (MPI ID, referral ID, step ID), never personal or medical data.
* Released SQL files are never edited; a database change goes through `nextstep-database`.

## Licence

Apache License 2.0: see `LICENSE`.
