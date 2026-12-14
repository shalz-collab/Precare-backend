# PreCare Backend (Spring Boot)

A REST and WebSocket API for the PreCare maternal-health app. It works with any client: iOS, Android or web.
It replaces the original FastAPI backend and keeps its URL paths and JSON shapes, so the existing iOS app works without changes.

| | |
|---|---|
| Runtime | Java 21, Spring Boot 4.1 |
| Database | PostgreSQL in production; embedded H2 (PostgreSQL mode) for local development and tests. The same Flyway migrations run on both. |
| Auth | Stateless JWT access tokens (HS256) and rotating refresh tokens with reuse detection. Passwords are hashed with BCrypt. |
| API contract | OpenAPI 3 at `/openapi.json`, Swagger UI at `/docs` |
| JSON | `snake_case` keys, ISO-8601 UTC timestamps, errors as `{"detail", "status", "errors"?}` |

## Run it

Requires JDK 21.

```bash
./mvnw spring-boot:run          # http://localhost:8000, H2 database in ./data, uploads in ./uploads
./mvnw test                     # 30 tests: end-to-end API flow + triage parity with the Python engine
```

Production-like stack (PostgreSQL + API + tesseract OCR):

```bash
export PRECARE_JWT_SECRET=$(openssl rand -base64 48)
docker compose up --build
```

To run the jar against your own PostgreSQL database:

```bash
./mvnw -B package
SPRING_PROFILES_ACTIVE=postgres DB_URL=jdbc:postgresql://host:5432/precare \
DB_USERNAME=precare DB_PASSWORD=... PRECARE_JWT_SECRET=... \
java -jar target/precare-backend-1.0.0.jar
```

## Configuration

| Variable | Default | Purpose |
|---|---|---|
| `PORT` | `8000` | HTTP port |
| `SPRING_PROFILES_ACTIVE` | (none, so H2) | `postgres` for production |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` / `DB_POOL_SIZE` | local values | PostgreSQL connection |
| `PRECARE_JWT_SECRET` | dev value; **required** with `postgres` | At least 32 bytes |
| `PRECARE_ACCESS_TOKEN_TTL` / `PRECARE_REFRESH_TOKEN_TTL` | `60m` / `30d` | Token lifetimes |
| `PRECARE_SELF_REGISTRATION_ROLES` | `PATIENT,DOCTOR,EMERGENCY,HEALTHCARE_STAFF` | Roles a user may pick at sign-up. `ADMIN` is never self-assignable. |
| `GOOGLE_CLIENT_IDS` | empty | Enables Sign in with Google: `POST /auth/google` with `{"id_token": ...}` from Android Credential Manager or iOS Google Sign-In. Comma-separated OAuth client IDs accepted as the token audience |
| `SUPABASE_URL` / `SUPABASE_ANON_KEY` | empty | Older alternative: `POST /auth/google` with `{"access_token": ...}` exchanges a Supabase session for a PreCare session |
| `PRECARE_STORAGE_DIR` | `./uploads` | Where uploaded reports are stored |
| `PRECARE_TESSERACT_COMMAND` | `tesseract` | OCR binary for images and scanned PDFs |
| `GEMINI_API_KEY` / `GROQ_API_KEY` / `OPENROUTER_API_KEY` | empty | Free-tier AI providers for Ask Maya (see below). Set any you have. |
| `OLLAMA_ENABLED` / `OLLAMA_BASE_URL` / `OLLAMA_MODEL` | `false` / `http://localhost:11434/v1` / `llama3.2` | Local, free, private model |
| `ANTHROPIC_API_KEY` / `PRECARE_CLAUDE_MODEL` | empty / `claude-opus-5-5` | Optional paid last resort |
| `PRECARE_AI_ORDER` | `gemini,groq,openrouter,ollama,claude` | Order the providers are tried in |
| `GEMINI_MODEL` / `GROQ_MODEL` / `OPENROUTER_MODEL` | `gemini-flash-latest` / `openai/gpt-oss-120b` / `openrouter/free` | Model per provider |
| `PRECARE_AI_SHARE_HEALTH_CONTEXT` | `true` | Include the latest risk level and vitals in AI prompts |
| `PRECARE_AI_ENABLED` | `true` | `false` = built-in rules only |
| `PRECARE_TIMEZONE` | `Asia/Kolkata` | Interprets booking dates and times |
| `PRECARE_CORS_ORIGINS` | localhost dev ports | Browser origins (native apps don't need CORS) |

## Architecture

```
com.precare
├── auth          users, JWT sessions, refresh rotation, password reset, emergency contacts, Supabase sign-in
├── security      JWT filter, SecurityConfig, CurrentUser (per-user access checks)
├── reports       upload → text extraction (PDFBox / tesseract / docx) → triage → agent actions
├── triage        TriageEngine: rule-based risk scoring, ported line by line from ai_service.py
├── agent         audit log of PERCEPTION / REASONING / ACTING steps; risk analysis endpoints
├── appointments  hospitals (seeded in the DB), nearest-hospital lookup, booking
├── emergency     emergency alerts, contact notifications
├── health        vitals tracking (BP, glucose, weight, heart rate, ...)
├── maya          chat assistant: built-in rules first, then the AI provider chain; REST + WebSocket
├── ai            provider chain: OpenAI-compatible client (Gemini, Groq, OpenRouter, Ollama, ...) + Claude
├── twin          digital-twin snapshots
├── dashboard     per-user summary
├── devices       push-token registration (IOS / ANDROID / WEB)
└── notify        NotificationService (logging stub; plug in FCM/APNs/SMS with a @Primary bean)
```

When a report is uploaded, the backend acts on the risk level:
- **FINE**: no action; the user decides whether to book.
- **MODERATE**: books a *pending* appointment at the nearest hospital, which the user confirms.
- **DANGER**: raises an emergency and books a *confirmed* appointment one hour out.

Files that are not pregnancy reports are rejected and deleted.

## Ask Maya: free AI providers

Maya answers from built-in rules first (diet, symptoms, labour signs, ...). Any other question goes to a chain of AI providers, tried in `PRECARE_AI_ORDER`:

| Provider | Cost | Get a key | Notes |
|---|---|---|---|
| Google Gemini | free tier | aistudio.google.com/apikey | Good quality; free-tier prompts may be used by Google to improve its products |
| Groq | free tier | console.groq.com/keys | Very fast; free daily limits per model are small |
| OpenRouter | free models | openrouter.ai/keys | `openrouter/free` picks a free model at random; quality varies |
| Ollama | free, local | none (install Ollama, `ollama pull llama3.2`) | Data never leaves your server |
| Claude | paid | console.anthropic.com | Optional last resort |

- A provider without its key is left out of the chain, so set only the keys you have.
- A provider that returns 429 (rate limited) is skipped until its `Retry-After` passes. One that errors is skipped for 30 seconds; a bad key or unknown model for 15 minutes. The next provider answers instead, so several free tiers add up.
- If every provider fails, Maya replies with its general built-in answer. The app never sees an error.
- The response field `answered_by` says who answered: `rules`, `gemini`, `groq`, ...
- `GET /maya/ai/status` (ADMIN only) shows the chain, which providers are cooling down and their last error.
- Any other OpenAI-compatible API (Mistral, Cerebras, GitHub Models, LM Studio, vLLM, ...) can be added under `precare.ai.providers` in `application.yml` with `type: openai`, its `base-url`, key and model.
- Free model names change often. If a provider shows `HTTP 404` in `/maya/ai/status`, update its `*_MODEL` variable.

## Endpoints

All endpoints need `Authorization: Bearer <access_token>` unless marked *public*.

- **System:** `GET /health` *(public)*, `GET /actuator/health` *(public)*
- **Auth:**
  - Sign-up and sign-in: `POST /auth/signup`, `/auth/register`, `/auth/login`, `/auth/login/legacy`, `/auth/refresh`, `/auth/google` *(all public)*
  - Passwords: `POST /auth/forgot-password` e-mails a 6-digit code (30 min, newest only, dies after 5 wrong tries); `POST /auth/reset-password` takes `email`, `token` (the code) and `new_password` *(both public)*; `POST /auth/change-password`
  - Account: `GET`/`PATCH /auth/me`, `POST /auth/logout`
  - Emergency contacts: `POST`/`GET /auth/emergency-contacts`, `DELETE /auth/emergency-contacts/{id}`
- **Reports:** `POST /reports/upload` (multipart: `file`, optional `user_id`, `patient_name`, `lat`, `lon`), `GET /reports`, `GET /reports/{id}`, `GET /reports/{id}/file`, `POST /reports/{id}/confirm`, `POST /reports/{id}/extract`, `GET /reports/user/{userId}`, `GET /reports/all` *(clinical roles)*
- **Appointments:** `GET /appointments/nearby-hospitals?lat=&lon=` *(public)*, `GET /appointments`, `POST /appointments/book`, `POST /appointments/auto-book`, `POST /appointments/{id}/confirm`, `POST /appointments/{id}/cancel`
- **Emergency:** `POST /emergency/trigger`, `GET /emergency/active`, `GET /emergency`, `GET /emergency/open` *(clinical roles)*, `POST /emergency/{id}/resolve`
- **Agent:** `POST /ai/analyze-risk`, `POST /agent/plan`, `POST /agent/confirm`, `GET /agent/log/{reportId}`
- **Health tracking:** `POST /health-tracking/metrics`, `GET /health-tracking/summary`, `GET /health-tracking/history`
- **Maya:**
  - REST: `POST /maya/chat`, `GET /maya/chat/history`, `GET /maya/chat/history/grouped`, `GET /maya/ai/status` *(ADMIN)*
  - WebSocket: `ws://host/maya/ws?token=<access_token>`. Each text frame is the user's message; the reply comes back as `{"reply": ..., "latest_risk": ...}`.
- **Other:** `GET /dashboard`, `GET /dashboard/{userId}`, `POST /twin/create`, `GET /twin/latest/{userId}`, `POST`/`GET /devices`, `DELETE /devices/{pushToken}`

Patients can only see their own data. `DOCTOR`, `HEALTHCARE_STAFF` (alias `STAFF`), `EMERGENCY` and `ADMIN` users can see every patient.

## Mobile clients

- **iOS (existing app):** point the base URL at this server. Every endpoint the app calls is present, including `/auth/refresh`, `/auth/google` and `/auth/forgot-password`, which the Python backend lacked. Responses also include the field aliases the app reads (`token` as well as `access_token`, `doctor` as well as `doctor_name`, and so on).
- **Android / new clients:** generate a typed client from the contract:
  ```bash
  npx @openapitools/openapi-generator-cli generate -i http://localhost:8000/openapi.json -g kotlin -o android-client
  npx @openapitools/openapi-generator-cli generate -i http://localhost:8000/openapi.json -g swift5 -o ios-client
  ```
- Store the refresh token in the Keychain (iOS) or EncryptedSharedPreferences/DataStore (Android). Each `/auth/refresh` call returns a new one and invalidates the old one. Replaying an old refresh token signs the user out everywhere.

## Migrating from the Python backend

The schema is new: public IDs such as `usr_…` and `rep_…`, normalized tables, and UTC timestamps. Users can be imported directly. Old `salt$sha256` password hashes are accepted at login and upgraded to BCrypt the first time each user signs in. Reports, appointments and chat history can be copied with a one-off SQL script if needed. Do **not** carry over the committed `precare.db`, `.env` or patient upload files from the old repo.

## Security notes

- Rotate the Supabase anon key that is hard-coded in the iOS app and committed `.env`, and remove it from git history.
- Set a strong `PRECARE_JWT_SECRET` in production. With the `postgres` profile, the app won't start without it.
- `NotificationService` only logs by default. Wire in real SMS and push providers before relying on emergency alerts.
- Uploaded files are stored under opaque keys and are only served through the authenticated `/reports/{id}/file` endpoint.

## Deploying for free (Render + Neon)

The backend runs on Render's free web service (512 MB, 0.1 CPU, sleeps after 15 minutes idle).
The database is Neon's free Postgres, because Render's free Postgres is deleted after 30 days.
`render.yaml` holds the service settings, including JVM limits that fit 512 MB.

1. **Database:** create a project at [neon.com](https://neon.com). In *Connect*, turn **off**
   "Connection pooling" so Flyway gets a direct connection. From the string
   `postgresql://USER:PASSWORD@HOST/DB?sslmode=require`, take:
   - `DB_URL` = `jdbc:postgresql://HOST/DB?sslmode=require`
   - `DB_USERNAME` = `USER`, `DB_PASSWORD` = `PASSWORD`
2. **Backend:** at [render.com](https://render.com) choose **New → Blueprint**, connect this GitHub
   repository, and enter the three `DB_*` values when asked. AI keys are optional. The first build
   and start take several minutes. Check `https://<service>.onrender.com/health`.
3. **Keep it awake (optional):** a free monitor such as UptimeRobot calling `/health` every
   10 minutes avoids the one-minute cold start. One service running all month fits in the
   750 free instance-hours.

Limits of the free setup:
- Uploaded report files are stored on the instance's disk and are lost on restart or redeploy.
  The analysis results are kept in the database.
- E-mail: password-reset codes are sent with Brevo (free: 300 e-mails a day) once `BREVO_API_KEY`
  and `PRECARE_MAIL_FROM` are set; without them e-mails are only logged. Brevo is called over HTTPS
  because Render's free plan blocks SMTP. To set it up: create a free account at
  [brevo.com](https://www.brevo.com), add and verify your sender address under *Senders, domains &
  dedicated IPs → Senders*, create a key under *SMTP & API → API keys*, then set both variables in
  Render. With only a single verified address (no domain of your own), some inboxes may file the
  e-mails as spam; authenticating a domain in Brevo fixes that.
- Sign in with Google: free. In [Google Cloud Console](https://console.cloud.google.com/auth/clients)
  configure the OAuth consent screen, then create a **Web application** client (its ID goes in
  `GOOGLE_CLIENT_IDS` and in the Android build as `-Pprecare.googleWebClientId`) and an **Android**
  client with package `com.example.precarepregrancyai` and the SHA-1 of each signing key you use
  (`keytool -list -v -keystore ~/.android/debug.keystore -storepass android` for debug builds).
  Google signs ID tokens; the server checks them against Google's public keys, so no secret is needed.
  A Google account whose e-mail matches an existing PreCare account signs in to that account.
