# ProductionOS

Multi-tenant manufacturing quality management and product traceability platform.
A modular monolith: Spring Boot API, Next.js web app, PostgreSQL.

**Status:** Phases 1 to 10, the Control Center (12) and manufacturing (13) are built and tested locally. Production work
(Phase 11) is in progress: the UAT infrastructure is written but nothing has been deployed, and GitHub Actions has not
run yet (see [CI](docs/CI.md)). The Docker Compose stack here is for local use only. See [the implementation plan](docs/IMPLEMENTATION_PLAN.md) for phases
and known gaps.

## What it does

| Area | Included |
|---|---|
| Identity and tenancy | Organisations, roles, permissions, facility limits, invitations, email verification, password reset |
| Master data and purchasing | Facilities, suppliers, materials, products, units and per-item conversions, holiday calendars, purchase orders, material receipts, attachments |
| Inspection | Versioned templates, sampling, incoming, in-process and final inspection, approval, disposition, control charts (SPC), certificates of analysis |
| NCR and CAPA | Containment, root cause, corrective actions, verification, closure |
| Traceability | Production batches, serial numbers, dispatch, returns, transfers between plants, expiry dates, corrections, data checks, forward and backward traces, recalls |
| Manufacturing | BOMs, recipes, routings, plans, work orders, shop floor, quality gates, rework, completion, expected yield, downtime, scheduling, costing, OEE |
| Calibration and audits | Instruments, calibration records, audit checklists, findings that raise NCRs |
| Analytics | Dashboard, supplier scorecards, Pareto, PDF and Excel reports |
| Subscription | Plans, limits, trials, invoices, and the Control Center at `/platform`, with operator roles, audit log, support console, settings and announcements. Payments are taken online through Razorpay once its keys are set, or recorded by hand, with credit notes, refunds and proration. GST on invoices has not been reviewed by an accountant |

## Prerequisites

Docker with Compose. For running outside containers: Java 25, Node 26.

## Run everything in Docker

```bash
docker compose up --build -d --wait
```

| Service | URL |
|---|---|
| Web app | http://localhost:3000 (create an organisation at `/register`) |
| System status | http://localhost:3000/status |
| API | http://localhost:8080/api/v1 |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| OpenAPI JSON | http://localhost:8080/v3/api-docs |
| Health | http://localhost:8080/actuator/health |
| Mailpit (local email inbox) | http://localhost:8025 |

Ports bind to 127.0.0.1 and can be changed in `.env` (see `.env.example`). Credentials default to
local-only values. JWT keys are generated at each backend start, so a restart signs everyone out. Role passwords are set when the Postgres volume is first created, so after changing
them run `docker compose down -v`, which **deletes the local database**.

Stop it with `docker compose down` (keeps data) or `docker compose down -v` (deletes the database).
Sign-up sends a verification email: open it in Mailpit at http://localhost:8025 to activate the account.

## Run the apps on the host

Use three terminals, all starting from the repository root. The backend and frontend commands keep running in the
foreground, so they cannot be chained in one terminal.

```bash
# Terminal 1: database and mail catcher only. Stop the Dockerised apps first if they are running,
# or ports 8080 and 3000 are already taken.
docker compose stop backend frontend
docker compose up -d --wait postgres mailpit

# Terminal 2: API on http://localhost:8080 (local profile; DB defaults in application-local.yml)
cd backend
./mvnw spring-boot:run

# Terminal 3: web app on http://localhost:3000 (BACKEND_URL defaults to http://localhost:8080)
cd frontend
npm install
npm run dev
```

Wait for `Started QualityOSApplication` in terminal 2 before using the web app. Until then the frontend logs
`ECONNREFUSED 127.0.0.1:8080`.

## Troubleshooting

| Symptom | Fix |
|---|---|
| `cd: frontend: No such file or directory` | You are still in `backend`. Run `cd ../frontend`, or start from the repository root |
| `port is already allocated` / `Address already in use` | Another process holds 5432, 8080 or 3000. Run `docker compose stop backend frontend`, stop a local PostgreSQL, or change the ports in `.env` |
| Backend fails with `password authentication failed` | The Postgres volume was created with different passwords. Run `docker compose down -v` (deletes local data) and start again |
| Registered but cannot sign in | Verify the email first: the link is in Mailpit at http://localhost:8025 |
| `./mvnw: Permission denied` | `chmod +x backend/mvnw` |
| Signed out after restarting the backend | Expected locally: JWT keys are regenerated at each start |

## Tests

```bash
cd backend && ./mvnw verify      # unit tests, plus integration tests on Testcontainers (needs Docker)

cd frontend
npm run typecheck && npm run lint && npm test
npx playwright install chromium  # first time only
npm run test:e2e                 # needs the running stack
```

These commands are the current evidence. CI has not run them on GitHub yet.

## Documentation

- [Architecture and technology decisions](docs/ARCHITECTURE.md)
- [Implementation plan](docs/IMPLEMENTATION_PLAN.md)
- [Database schema](docs/DATABASE_SCHEMA.md)
- [Tenant isolation strategy](docs/TENANT_ISOLATION.md)
- [API contracts](docs/API_CONTRACTS.md)
- [Analytics definitions](docs/ANALYTICS.md)
- [Continuous integration](docs/CI.md)
- [Security review](docs/SECURITY_REVIEW.md)
- [Platform administration](docs/PLATFORM_ADMIN.md)
- [Manufacturing](docs/MANUFACTURING.md)
- [Environments](docs/ENVIRONMENTS.md)
- [Deployment, backups and drills](docs/DEPLOYMENT.md)
- [Audit progress](docs/AUDIT_PROGRESS.md)
- Human testing: [first report](human-tested.md), rounds [1](human-tested-round-1.md), [2](human-tested-round-2.md),
  [3](human-tested-round-3.md), [4](human-tested-round-4.md), [5](human-tested-round-5.md),
  [6](human-tested-round-6.md), [7](human-tested-round-7.md), [8](human-tested-round-8.md),
  [9](human-tested-round-9.md), [10](human-tested-round-10.md), [11](human-tested-round-11.md),
  [12](human-tested-round-12.md). Rounds 1 and 2 are the newest: they began a new series after round 12

## License

Released under the [MIT License](LICENSE).
