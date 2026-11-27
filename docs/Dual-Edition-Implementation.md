# Dual-Edition Implementation Guide

## 1. Implementation Sequence

The work is implemented in the following order to avoid rework:

1. Freeze the architecture and API contracts in `Dual-Edition-Design.md`.
2. Add shared frontend i18n and theme infrastructure.
3. Localize and theme every monolith screen.
4. Add the microservice Maven reactor and shared kernel.
5. Implement IAM and the API gateway.
6. Implement domain services and internal contracts.
7. Add local scripts, environment examples, Dockerfiles, and Compose topology.
8. Run builds, tests, and API smoke checks for both editions.
9. Capture screenshots from the finished UI.
10. Restructure `README.md` and verify every link and diagram.

Screenshots are intentionally captured after step 8. The README is intentionally modified after step 9.

## 2. Repository Additions

```text
platform-common/                 # 两版共享契约、领域服务、Repository 与基础设施
  pom.xml
  src/main/java/com/railway/agent/

docs/
  Dual-Edition-Design.md
  Dual-Edition-Implementation.md
  2026-11-26-实现进度与暂停待办.md
  images/                         # 34 张成品界面截图

frontend/
  Dockerfile
  Dockerfile.microservices
  nginx.conf
  nginx.microservices.conf
  scripts/
    verify-frontend.mjs
  src/i18n/
    index.ts
    runtime.ts
    zh-CN.ts
    en-US.ts
  src/stores/
    auth.ts
    preferences.ts
  src/components/
    PreferenceControls.vue

microservices/
  pom.xml
  platform-kernel/
  openapi-gateway/
  iam-service/
  agent-core/
  mcp-bus/
  rag-service/
  model-gateway/
  audit-security/
  resource-quota/
  job-scheduler/
  db/
  docker/

docker-compose.yml
docker-compose.microservices.yml
.env.microservices.example
scripts/
  start-monolith.ps1
  start-microservices.ps1
  stop-local.ps1
  stop-microservices.ps1
  smoke_test.py
  capture-screenshots.mjs
  verify-docs.py
```

Generated build outputs and local runtime data are ignored by Git.

## 3. Shared Frontend Implementation

### 3.1 Dependencies

Add:

```text
vue-i18n
```

Keep the existing Vue, Element Plus, Pinia, ECharts, MarkdownIt, and Vite versions unless a compatibility issue is found.

### 3.2 Locale behavior

- `agent_locale` stores `zh-CN` or `en-US`.
- Default is `en-US`.
- Element Plus locale follows the selected locale.
- API requests send `Accept-Language`.
- English source strings are i18n keys.
- Missing Chinese keys fall back to the English key and are reported by a coverage check.

### 3.3 Theme behavior

- `agent_theme` stores `light` or `dark`.
- Default is `light`.
- The document root receives `data-theme`.
- Element Plus CSS variables are mapped globally to the project semantic design tokens.
- Semantic tokens replace hardcoded colors in both themes.
- Inline chart and progress colors use token variables or computed token values.

### 3.4 Localization checklist

Apply translations to:

- Login and SSO copy.
- Shell navigation, breadcrumbs, profile, notifications, and service status.
- Dashboard metrics, charts, alerts, ranking, and quick actions.
- Agent application statistics, editor, versions, publish, and rollback.
- Chat stages, citations, feedback, export, and session controls.
- Knowledge datasets, documents, chunks, retrieval, upload, and workflow states.
- Prompt templates, versions, fragments, experiments, and compile results.
- MCP servers, tools, bindings, invocation logs, and invocation console.
- Model catalog, routing, health, and connection tests.
- Memory summary, recall, CRUD, and retention.
- Evaluation runs, metrics, comparisons, labels, and CSV export.
- Runtime traces, sessions, messages, tool calls, usage, and tasks.
- Governance audit, approvals, quota, billing, risk, lifecycle, DR, webhooks, compliance, and changes.
- Generic resource manager columns, inferred field names, forms, pagination, validation, and messages.
- Status tags and other shared components.

Machine identifiers and user/business content are not translated.

## 4. Monolith Preservation

The following remain unchanged:

- `backend/src/main/java/com/railway/agent/EnterpriseAgentApplication.java`.
- Existing controller paths and response envelopes.
- Existing security and permission semantics.
- Existing demo, MySQL, and DM8 profiles.
- Existing single-JAR packaging.
- Existing `docker-compose.yml` topology.

The public controller paths, response envelopes, security semantics, profiles, and single-JAR packaging remain compatible. Backend internals were refactored into Controller → Service → Repository/DAO layers, with reusable contracts and services moved to `platform-common`. Backend error translation is handled at the frontend HTTP boundary so the monolith API contract remains stable.

## 5. Microservice Reactor

### 5.1 Build model

`microservices/pom.xml` is the parent reactor. Each service produces its own executable Spring Boot JAR. Both editions depend on the independently built `platform-common` module for shared contracts, domain services, repositories, and infrastructure.

The microservice reactor no longer includes or compiles the monolith source tree. Microservice-only security, signed internal communication, outbox access, and resource exposure live in `platform-kernel`; bounded-context adapters and service-owned repositories remain inside each service. A clean environment must install `platform-common` before building `microservices/pom.xml` directly.

### 5.2 Shared kernel

`platform-common` contains the shared API response/exception contracts, pagination, ID/trace/current-user utilities, tenant-aware JDBC helpers, idempotency support, `PermissionService`, shared domain services, and repositories.

`platform-kernel` contains only microservice-specific infrastructure:

- Internal HMAC signing and verification.
- Internal identity headers and downstream identity filter.
- Feign request interceptor and signed internal client.
- Microservice security configuration.
- Outbox access and remote audit adapter.
- Generic resource controller enabled only by services that own registered resources.

### 5.3 Service implementation

| Service | Implementation approach |
|---|---|
| `openapi-gateway` | Spring Cloud Gateway routes, token resolution through IAM, signed identity propagation, CORS, SSE support, optional Redis rate limiting. |
| `iam-service` | Persistent session table, password/SSO/OAuth login, internal token resolution, identity resources, approval decisions. |
| `agent-core` | Existing Agent runtime adapted to remote RAG/model/tool/quota/risk/audit clients; local memory, prompts, evaluations, and Agent resources. |
| `mcp-bus` | Existing governed tool service plus public/internal tool APIs and tool-owned resources. |
| `rag-service` | Existing knowledge and workflow services plus Python sidecar proxy and knowledge-owned resources. |
| `model-gateway` | Existing model generation/routing/cost logic plus public/internal model APIs and model-owned resources. |
| `audit-security` | Hash-chain audit, risk evaluation, governance operations, and audit/security-owned resources. |
| `resource-quota` | Quota reservation, settlement, usage aggregation, and billing. |
| `job-scheduler` | Outbox dispatch, retry, idempotent consumption support, cleanup, and aggregation jobs. |
| `frontend` | The same Vue application, built with the gateway API target. |

### 5.4 Internal security

Gateway-to-service and service-to-service requests use:

```text
X-Internal-Timestamp
X-Internal-Nonce
X-Internal-Signature
X-User-Id
X-Tenant-Id
X-Username
X-Display-Name
X-Role-Codes
X-Permissions
X-User-Expires
```

The HMAC input is deterministic and includes method, path, timestamp, nonce, and identity fields. The shared secret is mandatory outside local demo mode.

## 6. Database Additions

Add additive microservice migrations:

- `sys_auth_session`
- `agt_event_outbox`
- `agt_event_consumed`

Do not duplicate existing domain tables. Existing MySQL migrations remain the canonical schema source and are copied into the microservice distribution only as deployment assets.

### 6.1 Local H2 demo

- Use a file-backed H2 database with `AUTO_SERVER=TRUE`.
- IAM initializes the schema and demo data first.
- Other services connect after IAM health is ready.
- H2 is for local smoke verification only.
- Production and containerized microservice mode use MySQL 8.4.

## 7. Event Flow

```mermaid
sequenceDiagram
    participant C as agent-core
    participant O as Outbox table
    participant J as job-scheduler
    participant Q as resource-quota
    participant A as audit-security
    C->>O: Insert AGENT_RUN_COMPLETED event
    J->>O: Claim unpublished event
    J->>Q: Deliver settlement event
    J->>A: Deliver audit event
    Q->>Q: Idempotent quota settlement
    A->>A: Idempotent audit projection
    J->>O: Mark event published
```

- `eventId` is unique.
- Consumers use `eventId` for idempotency.
- Failed delivery remains retryable.
- Local mode may dispatch through internal HTTP; container/production mode uses RocketMQ.

## 8. Local Startup

### 8.1 Prerequisites

| Tool | Recommended version | Official download |
|---|---|---|
| JDK | 17 LTS | https://adoptium.net/temurin/releases/?version=17 |
| Maven | 3.9.9+ | https://maven.apache.org/download.cgi |
| Node.js | 22 LTS | https://nodejs.org/en/download |
| pnpm | 10+ | https://pnpm.io/installation |
| Python | 3.13 | https://www.python.org/downloads/ |
| MySQL | 8.4 LTS | https://dev.mysql.com/downloads/mysql/8.4.html |
| Redis | 8.x | https://redis.io/downloads/ |
| Nacos | 3.3.0 | https://nacos.io/en/download/ |
| RocketMQ | 5.5.1 | https://rocketmq.apache.org/download/ |
| MinIO | Current stable release | https://min.io/download |
| SkyWalking | 11.1.0 | https://skywalking.apache.org/downloads/ |
| Prometheus | Current stable 3.x | https://prometheus.io/download/ |
| Docker | Current stable | https://docs.docker.com/get-started/get-docker/ |
| DM8 | 8.1.x | https://eco.dameng.com/download/ |

### 8.2 Monolith

```powershell
.\scripts\start-monolith.ps1
```

Expected endpoints:

```text
Frontend: http://127.0.0.1:5173
Backend:  http://127.0.0.1:8080
RAG:      http://127.0.0.1:8000
```

### 8.3 Microservice local mode

```powershell
Copy-Item .env.microservices.example .env.microservices
.\scripts\start-microservices.ps1
```

Expected endpoints:

```text
Frontend:      http://127.0.0.1:5173
Parallel UI:   http://127.0.0.1:5174  # only when the monolith frontend is already running
Gateway:       http://127.0.0.1:9000
IAM:           http://127.0.0.1:9011
Agent core:    http://127.0.0.1:9012
MCP bus:       http://127.0.0.1:9013
RAG:           http://127.0.0.1:9014
Model gateway: http://127.0.0.1:9015
Audit:         http://127.0.0.1:9016
Quota:         http://127.0.0.1:9017
Scheduler:     http://127.0.0.1:9018
RAG sidecar:   http://127.0.0.1:8010
```

### 8.4 Microservice container mode

```powershell
Copy-Item .env.microservices.example .env
docker compose -f docker-compose.microservices.yml up -d --build
```

MySQL 8.4 is part of the default topology. Redis, MinIO, Nacos, RocketMQ, Prometheus, and SkyWalking are optional services started with the `middleware` Compose profile. Default credentials are for local evaluation only.

## 9. Middleware Installation Outline

The final README contains the complete version, download, installation, and project-configuration guide. The implementation uses these baseline procedures:

### 9.1 MySQL 8.4

1. Install MySQL 8.4 Community Server.
2. Set a root password during installation.
3. Create the `agent_platform` database with `utf8mb4`.
4. Run `backend/src/main/resources/db/migration/mysql/V1__init.sql`.
5. Run `backend/src/main/resources/db/migration/mysql/V2__demo_data.sql` for demo data.
6. Run `microservices/db/V3__microservice_support.sql`.

### 9.2 Redis 8.x

1. Install Redis 8.x or deploy the official image.
2. Bind to localhost for development.
3. Enable persistence if data must survive restarts.
4. Configure the microservice `REDIS_URL` value.

### 9.3 Nacos 3.3.0

1. Download the Nacos server distribution.
2. Start standalone mode with an embedded Derby database for evaluation.
3. Configure authentication before non-local use.
4. Keep static service addresses for the current baseline; production adoption requires explicit Nacos configuration and runtime verification.

### 9.4 RocketMQ 5.5.1

1. Download the binary distribution.
2. Start NameServer and Broker.
3. Configure `ROCKETMQ_NAME_SERVER` when adopting RocketMQ.
4. Keep the database outbox as the current baseline; production adoption requires explicit publisher/consumer configuration and runtime verification.

### 9.5 MinIO

1. Download the current stable server binary or use the official image.
2. Set root credentials.
3. Create a private bucket for parsed documents and archives.
4. Configure endpoint, access key, secret key, and bucket.

### 9.6 SkyWalking and Prometheus

1. Deploy SkyWalking OAP 11.1.0 and UI.
2. Attach the Java agent through `JAVA_TOOL_OPTIONS`.
3. Deploy Prometheus and configure Actuator scrape targets.
4. Keep observability ports private unless explicitly required.

## 10. Verification Plan

### 10.1 Frontend

```powershell
pnpm --dir frontend install
pnpm --dir frontend build
```

Additional checks:

- No hardcoded UI Chinese remains in English mode.
- No hardcoded UI English remains in Chinese mode, excluding approved identifiers.
- Every primary route is exercised in both locales and both themes.
- Preferences persist after reload.

### 10.2 Monolith

```powershell
mvn test
mvn -f backend/pom.xml -DskipTests package
$env:BASE_URL = "http://127.0.0.1:8080"
python scripts/smoke_test.py
```

### 10.3 Microservice

```powershell
mvn -f platform-common/pom.xml install
mvn -f microservices/pom.xml -DskipTests package
.\scripts\start-microservices.ps1 -SkipBuild
$env:BASE_URL = "http://127.0.0.1:9000"
python scripts/smoke_test.py
```

Required smoke flows:

- Tenant discovery and login.
- Dashboard retrieval.
- Agent application listing.
- Chat run through all remote capabilities.
- Knowledge retrieval.
- Tool invocation.
- Model generation and usage settlement.
- Audit event creation.
- Quota update.
- Language/theme preference persistence in the browser.

### 10.4 Documentation

```powershell
python scripts/verify-docs.py
```

The verifier checks:

- Local links and image paths in README and every `docs/*.md` file.
- Balanced code fences and supported Mermaid diagram types.
- Required README sections, the single complete `<details>` gallery, and official middleware links.
- Exact consistency between the screenshot manifest, `docs/images/`, and README gallery references.
- Screenshot count and a minimum file-size sanity check.

## 11. Screenshot Manifest

The finished gallery contains 34 screens captured at a consistent 1440-pixel width after the final theme fix:

```text
01-login.png
02-dashboard.png
03-agent-applications.png
03a-agent-application-editor.png
04-training-copilot.png
05-training-copilot-conversation.png
06-knowledge-documents.png
07-knowledge-retrieval.png
08-prompt-studio.png
09-prompt-fragments.png
09a-prompt-experiments.png
10-mcp-servers.png
11-tool-invocation.png
12-model-gateway.png
13-model-routing.png
14-memory-center.png
15-memory-recall.png
16-evaluation-studio.png
17-runtime-monitor.png
18-runtime-trace.png
19-governance-overview.png
20-governance-audit.png
21-governance-risk.png
22-governance-resilience.png
22a-governance-webhooks.png
23-resource-directory.png
24-microservice-dashboard.png
24a-microservice-chat.png
25-language-theme-controls.png
26-dashboard-dark.png
27-chat-dark.png
28-login-zh.png
29-dashboard-zh.png
30-chat-zh.png
31-governance-zh.png
```

Representative images are embedded directly in README. The complete list is placed inside a “View more” `<details>` section.

## 12. Completion Checklist

- [x] Design documents reviewed.
- [x] Shared i18n/theme infrastructure added.
- [x] All monolith screens localized and themed.
- [x] Microservice reactor and kernel build.
- [x] All nine Java microservice deployables plus the RAG sidecar build/start in local mode.
- [x] Monolith smoke tests pass.
- [x] Microservice smoke tests pass.
- [x] Middleware installation guides documented; optional middleware runtime adoption remains out of scope.
- [x] Screenshots captured.
- [x] README diagrams and galleries added.
- [x] Documentation link verification passes.
- [ ] Docker image build and Compose startup verified in an environment with Docker Engine.
