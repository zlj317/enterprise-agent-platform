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
docs/
  Dual-Edition-Design.md
  Dual-Edition-Implementation.md
  screenshots/

frontend/
  src/i18n/
    index.ts
    zh-CN.ts
    en-US.ts
  src/stores/
    preferences.ts
  src/components/
    PreferenceControls.vue

microservices/
  pom.xml
  README.md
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
  scripts/

docker-compose.microservices.yml
.env.microservices.example
scripts/
  start-monolith.ps1
  start-microservices.ps1
  stop-microservices.ps1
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
- Element Plus dark CSS variables are loaded globally.
- Semantic tokens replace hardcoded colors.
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

Only the shared frontend is changed for localization and themes. Backend error translation is handled at the frontend HTTP boundary so the monolith API contract remains stable.

## 5. Microservice Reactor

### 5.1 Build model

`microservices/pom.xml` is the parent reactor. Each service produces its own executable Spring Boot JAR.

To avoid divergence, unchanged domain classes may be compiled from the existing backend source tree through Maven source includes. Classes that cross a bounded-context boundary are excluded and replaced by microservice adapters or dedicated implementations. The monolith source files are not moved or rewritten.

### 5.2 Shared kernel

`platform-kernel` contains:

- Common API response and exception contracts.
- Pagination, ID, trace, and current-user utilities.
- Tenant-aware JDBC repository helpers.
- Idempotency support.
- Microservice `PermissionService`.
- Internal HMAC signing and verification.
- Gateway identity filter.
- Feign request interceptor for service-to-service calls.
- Generic domain resource controller.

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

Nacos, MySQL, Redis, MinIO, RocketMQ, Prometheus, and SkyWalking are included in the topology. Default credentials are for local evaluation only.

## 9. Middleware Installation Outline

Detailed tutorials will be included in the final README. The implementation uses these baseline procedures:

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
4. Enable Nacos discovery in microservice service configuration.

### 9.4 RocketMQ 5.5.1

1. Download the binary distribution.
2. Start NameServer and Broker.
3. Configure `ROCKETMQ_NAME_SERVER`.
4. Enable event publishing in production/container mode.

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
mvn -f backend/pom.xml test
python scripts/smoke_test.py
```

### 10.3 Microservice

```powershell
mvn -f microservices/pom.xml clean package
.\scripts\start-microservices.ps1
python scripts/smoke_test.py --base-url http://127.0.0.1:9000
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

- README image paths.
- Mermaid diagram fences.
- Required middleware links.
- Required deployment and startup headings.
- Screenshot manifest completeness.

## 11. Screenshot Manifest

The full gallery will include the following finished-product screens:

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
24-microservice-architecture.png
25-language-theme-controls.png
```

Representative images are embedded directly in README. The complete list is placed inside a “View more” `<details>` section.

## 12. Completion Checklist

- [ ] Design documents reviewed.
- [ ] Shared i18n/theme infrastructure added.
- [ ] All monolith screens localized and themed.
- [ ] Microservice reactor and kernel build.
- [ ] All ten microservice deployables build.
- [ ] Monolith smoke tests pass.
- [ ] Microservice smoke tests pass.
- [ ] Middleware installation guides verified.
- [ ] Screenshots captured.
- [ ] README diagrams and galleries added.
- [ ] Documentation link verification passes.
