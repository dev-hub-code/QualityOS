# Environments

Each environment is a Spring profile, chosen with `SPRING_PROFILES_ACTIVE`, and has a branch that it is deployed from.
Work goes into `dev` through pull requests, then moves up by merging one branch into the next.

| Environment | Profile | Branch | Built on | Email | Files | Subjects |
|---|---|---|---|---|---|---|
| Your machine | `local` (default) | any | | Mailpit, nothing leaves | Local disk | unchanged |
| Development | `dev` | `dev` | `local` | Mailpit, nothing leaves | Local disk | `[DEV] …` |
| System integration testing | `sit` | `sit` | `local` | Mailpit, nothing leaves | Local disk | `[SIT] …` |
| User acceptance testing | `uat` | `uat` | `prod` | Real, through SendGrid | S3 | `[UAT] …` |
| Production | `prod` | not yet | | Set when production work starts | S3 | unchanged |

`dev` and `sit` keep the local profile's conveniences: health details, OpenAPI, and throwaway sign-in keys when none
are set, so sessions end when the backend restarts. `uat` brings the `prod` profile with it, so it is set up as
production will be: no OpenAPI, JSON logs, and it does not start without real JWT keys (`JWT_PRIVATE_KEY`,
`JWT_PUBLIC_KEY`), `SECOND_FACTOR_KEY`, verified email addresses before sign-in, a SendGrid key, and an S3 bucket.

## Files

Attachments and report exports go to local disk (`STORAGE_LOCAL_ROOT`) on one machine, and to S3 in UAT, where several
instances must share them. Set `STORAGE_S3_BUCKET`, and optionally `STORAGE_S3_PREFIX` (a folder inside the bucket) and
`STORAGE_S3_REGION` (the task's own region by default). Credentials come from the ECS task role; no access keys are
set. The application streams every download itself after its permission checks and never hands out S3 links.

UAT's AWS infrastructure and how to deploy it are in [DEPLOYMENT.md](DEPLOYMENT.md).

Promoting a change: merge `dev` into `sit` once it passes on dev, and `sit` into `uat` once integration testing passes.

## Email

Mailpit catches every email in local, dev and SIT; read them on its web page (port `MAILPIT_PORT`, 8025 by default).
Subjects carry the environment's name everywhere but local and production, so a test email is never taken for a real
one.

UAT sends real email through SendGrid's v3 Mail Send API:

1. In SendGrid, verify the sending address (Sender Authentication), and create an API key with Mail Send permission.
2. Set `SENDGRID_API_KEY`, and `MAIL_FROM` to the verified address, such as `ProductionOS <no-reply@example.com>`.
3. To check the key without delivering anything, set `SENDGRID_SANDBOX=true`; SendGrid then accepts and validates
   each message but sends none.

Click and open tracking are turned off on every message, because SendGrid would otherwise send the one-time sign-in,
invitation and password reset links through its own address. A message SendGrid refuses or does not answer is kept
and sent again, as with SMTP. Setting `MAIL_PROVIDER=smtp` in UAT goes back to SMTP if ever needed.

## Other settings

Rarely changed. Docker Compose does not pass these to the backend, so setting them in `.env` alone changes nothing: set
them where the backend runs, or add them to its `environment`.

| Variable | Default | Effect |
|---|---|---|
| `SERVER_PORT` | 8080 | The port the backend listens on |
| `DB_POOL_SIZE` | 10 | Database connections per backend instance. Instances times this must stay under the database's limit |
| `JOBS_ENABLED` | true | false runs no scheduled jobs, so no notification emails, reminders or payment checks |
| `MAIL_RETRY_DELAY` | 5s | Wait before retrying an account email, multiplied by the attempt |
| `REGISTRATION_VERIFICATION_TOKEN_EXPIRY_MINUTES` | 30 | How long an email confirmation link works |
| `REGISTRATION_UNVERIFIED_RETENTION` | P30D | How long an unconfirmed sign-up is kept before it is emptied, freeing its address |
| `QUALITYOS_ENVIRONMENT` | empty | Prefixes email subjects. The `dev`, `sit` and `uat` profiles set their own |
| `RAZORPAY_BASE_URL` | empty (Razorpay itself) | For a stand-in in tests |
| `SENDGRID_BASE_URL` | https://api.sendgrid.com | For a stand-in in tests |
| `STORAGE_S3_ENDPOINT` | empty (AWS) | Only for an S3-compatible server in tests |
