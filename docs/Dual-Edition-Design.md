# Dual-Edition Platform Design

## 1. Purpose

This document defines the target design for delivering two independently deployable editions of the Railway Enterprise Agent Platform:

1. **Modular monolith edition** — the existing `backend/` Spring Boot application remains a single deployable unit.
2. **Microservice edition** — a new `microservices/` Maven reactor exposes the same product capabilities through bounded-context services behind an API gateway.

Both editions use the same Vue frontend source and support:

- Complete Chinese and English UI switching.
- Light and dark theme switching.
- Persistent per-browser language and theme preferences.
- Identical route, API, permission, and tenant-isolation contracts.

The final `README.md` will be updated only after implementation and verification. Screenshots will be captured from the finished UI so that the documentation does not show obsolete layouts.

## 2. Scope and Decisions

### 2.1 In scope

- Localize every user-facing monolith and microservice screen, including navigation, tables, forms, dialogs, notifications, statuses, validation text, and common API errors.
- Add language and theme controls to the login page and authenticated application shell.
- Add a separately deployable microservice edition with the ten-service topology defined in `Agent平台架构与数据库设计文档.md`.
- Preserve the monolith deployment model and API behavior.
- Add local and containerized startup paths for both editions.
- Add architecture and feature diagrams, deployment instructions, middleware download links, installation guidance, and screenshot galleries to `README.md`.
- Add automated checks for builds, API compatibility, localization coverage, theme tokens, and screenshot links.

### 2.2 Explicit non-goals

- Replacing the current demo model/tool implementations with production model providers.
- Implementing a full vector database, OCR pipeline, or MCP protocol server in this iteration.
- Introducing Seata, Saga, or another distributed transaction framework.
- Requiring Docker for local development.
- Translating user-authored prompts, uploaded documents, model-generated answers, or other business content.

### 2.3 Key decisions

| Decision | Rationale |
|---|---|
| Keep `backend/` as the monolith edition | Preserves the current single-JAR deployment and avoids coupling monolith releases to microservice infrastructure. |
| Place microservice code under `microservices/` | Allows independent builds, images, ports, configuration, and release cadence. |
| Share the Vue frontend source | Prevents feature drift and gives both editions identical i18n/theme behavior. |
| Use English source strings as i18n keys | Existing UI copy becomes the stable English catalog while a Chinese catalog provides translations without duplicating every English string. |
| Use semantic CSS variables for themes | Existing hardcoded colors can be migrated incrementally without changing component structure. |
| Use a shared database with explicit table ownership | Matches the approved architecture and avoids distributed transactions. |
| Use gateway-issued signed identity headers | Downstream services do not call IAM synchronously for every request and cannot trust client-forged identity headers. |
| Use synchronous internal APIs for request-time dependencies | Agent orchestration remains understandable and debuggable. |
| Use an outbox and asynchronous events for post-run effects | Quota settlement, audit projection, and memory-related side effects are eventually consistent. |
| Capture screenshots after UI completion | The final README gallery reflects the released bilingual/themed product. |

## 3. Product Architecture

```mermaid
flowchart TB
    subgraph Editions[Two independently deployable editions]
        subgraph Mono[Modular monolith]
            MF[Vue frontend]
            MB[Spring Boot monolith]
            MR[Python RAG sidecar]
            MF --> MB
            MB --> MR
        end
        subgraph Micro[Microservice edition]
            WF[Vue frontend]
            GW[openapi-gateway]
            IAM[iam-service]
            CORE[agent-core]
            MCP[mcp-bus]
            RAG[rag-service]
            MODEL[model-gateway]
            AUDIT[audit-security]
            QUOTA[resource-quota]
            JOB[job-scheduler]
            PY[Python RAG sidecar]
            WF --> GW
            GW --> IAM
            GW --> CORE
            GW --> MCP
            GW --> RAG
            GW --> MODEL
            GW --> AUDIT
            GW --> QUOTA
            CORE --> MCP
            CORE --> RAG
            CORE --> MODEL
            CORE --> AUDIT
            CORE --> QUOTA
            RAG --> PY
            JOB --> CORE
            JOB --> RAG
            JOB --> QUOTA
            JOB --> AUDIT
        end
    end
```

### 3.1 Edition selection

The edition is a deployment concern, not a runtime toggle inside one backend process.

| Concern | Monolith | Microservice |
|---|---|---|
| Backend entry | `EnterpriseAgentApplication` | One Spring Boot process per service |
| Frontend API target | `http://127.0.0.1:8080` or same origin | Gateway URL, normally `http://127.0.0.1:9000` |
| Database | H2 demo or MySQL/DM8 | Shared MySQL 8.4 by default; H2 file demo for local verification |
| Service discovery | Not required | Nacos in container/production mode; static URLs in local mode |
| RAG sidecar | Optional | Deployed behind `rag-service` |
| Build output | One executable backend JAR | Independently executable service JARs |
| Compose file | `docker-compose.yml` | `docker-compose.microservices.yml` |

## 4. Frontend Design

### 4.1 Internationalization

- Add `vue-i18n`.
- Supported locales:
  - `zh-CN`
  - `en-US`
- Default locale: English, matching the current product baseline.
- Store the selected locale in `localStorage` under `agent_locale`.
- Send `Accept-Language` on API requests.
- Configure Element Plus with the matching built-in locale.
- Use the existing English UI string as the message key, for example `t('Agent applications')`.
- The Chinese catalog maps those keys to complete Chinese translations.
- Dynamic values use named interpolation, for example `t('{count} memories cleared', { count })`.
- Status codes remain unchanged in storage and API payloads; only their visible labels are translated.
- Permission codes, route paths, model codes, tool codes, and other machine identifiers remain untranslated.
- Common backend error messages are translated at the HTTP boundary. Unknown errors retain their original text rather than displaying a misleading translation.

### 4.2 Theme system

- Supported themes:
  - `light`
  - `dark`
- Store the selected theme in `localStorage` under `agent_theme`.
- Apply the theme with `data-theme` on the document root.
- Import Element Plus dark CSS variables.
- Define semantic tokens for:
  - Page and sidebar backgrounds.
  - Card and elevated surfaces.
  - Primary, success, warning, and danger colors.
  - Text, muted text, borders, and dividers.
  - Chat bubbles, table headers, code/output panels, banners, and overlays.
- Replace hardcoded colors in Vue templates and `style.css` with tokens.
- Preserve the existing visual language in light mode; dark mode uses the same spacing, hierarchy, and component structure.

### 4.3 Preference controls

- Login page: compact language and theme controls above the sign-in card.
- Authenticated shell: language and theme controls in the top bar.
- Changes apply immediately without a page reload.
- Preferences survive refresh and sign-out.
- The controls are available in both editions because the frontend source is shared.

## 5. Microservice Boundaries

| Service | Port | Public API ownership | Primary tables |
|---|---:|---|---|
| `openapi-gateway` | 9000 | Routing, authentication propagation, CORS, rate limiting, SSE forwarding | None |
| `iam-service` | 9011 | `/api/v1/auth/**`, approval decisions, identity resources | `sys_tenant`, `sys_org`, `sys_dept`, `sys_user`, `sys_user_group`, `sys_role`, `sys_perm`, `sys_data_scope`, `sys_approval*`, `sys_auth_session` |
| `agent-core` | 9012 | `/api/v1/agent/**`, `/api/v1/prompts/**`, `/api/v1/memory/**`, `/api/v1/evaluations/**`, `/api/v1/dashboard`, Agent resources | `agt_app*`, `agt_session`, `agt_run`, `agt_step`, `agt_message`, `agt_memory`, `agt_prompt_*`, `agt_eval_*` |
| `mcp-bus` | 9013 | `/api/v1/tools/**`, MCP and tool resources | `agt_mcp_server`, `agt_tool`, `agt_app_tool`, `agt_tool_invoke_log`, `sys_tool_grant` |
| `rag-service` | 9014 | `/api/v1/kb/**`, `/api/v1/workflows/**`, `/api/v1/files/**`, knowledge resources | `kb_dataset`, `kb_document`, `kb_chunk`, `kb_archive_log`, `agt_workflow_task` |
| `model-gateway` | 9015 | `/api/v1/models/**`, model resources, internal generation and costing | `agt_model_config`, `agt_model_route`, `agt_token_usage`, `agt_prompt_abtest` |
| `audit-security` | 9016 | Audit, risk, lifecycle, resilience, webhook, compliance, and change APIs | `agt_audit_log`, `agt_risk_rule`, `agt_risk_hit`, `sys_export_log`, `sys_change_record`, `sys_webhook`, `sys_lifecycle_policy`, `sys_dr_plan`, `sys_compliance_item` |
| `resource-quota` | 9017 | `/api/v1/governance/usage`, quota and billing APIs | `sys_tenant_quota`, `sys_bill` |
| `job-scheduler` | 9018 | Internal scheduled jobs and outbox dispatch | `agt_event_outbox`, `agt_event_consumed` |
| `frontend` | 5173 / 80 | Static Vue application | None |

The Python RAG process remains a stateless sidecar on port 8010 in the microservice edition. It is not registered as a business microservice.

### 5.1 Resource routing

The public `/api/v1/resources/{resource}` contract is preserved. The gateway maps each registered resource key to its owning service. Domain services expose only their own resource registry and reject unknown resource keys before constructing SQL.

### 5.2 Request-time call graph

```text
Browser
  -> openapi-gateway
       -> iam-service (token validation)
       -> selected domain service
            -> agent-core
                 -> rag-service
                 -> model-gateway
                 -> mcp-bus
                 -> audit-security
                 -> resource-quota
```

The gateway does not orchestrate business workflows. `agent-core` remains the only business orchestrator.

## 6. Security Design

### 6.1 Browser-to-gateway

- Bearer tokens remain opaque and stored in browser `localStorage`.
- Login, tenant discovery, SSO, OAuth token exchange, health checks, and API documentation are public.
- All other requests require a valid Bearer token.
- The gateway resolves the token through IAM and caches the result briefly.
- Tenant headers are derived from the authenticated identity, never trusted from the client.

### 6.2 Gateway/service and service/service

- Internal requests carry the authenticated user context plus an HMAC signature.
- The signature covers the HTTP method, path, timestamp, nonce, tenant, user, roles, and permissions.
- Downstream services reject missing, expired, replayed, or invalid signatures.
- A shared secret is injected through environment variables or a secret manager.
- Local development uses a non-production secret from `.env.example`.
- Production Compose and deployment guides require replacing all default credentials.

### 6.3 Authorization

- `PermissionService` remains the mandatory authorization boundary.
- Super-admin, auditor read-only behavior, permission codes, and tenant checks are preserved.
- Frontend menu visibility is only a usability feature.
- Every internal endpoint also verifies the signed identity and required permission.

## 7. Data and Consistency

### 7.1 Database strategy

- Production default: MySQL 8.4 LTS.
- Local microservice demo: file-backed H2 in MySQL compatibility mode with `AUTO_SERVER=TRUE`.
- DM8 remains a supported monolith profile and a future microservice profile after driver validation.
- Each service owns its tables. Cross-domain reads and writes use internal APIs or events.
- Schema migrations are additive and live under `microservices/db`.

### 7.2 Consistency

| Scenario | Strategy |
|---|---|
| Permission approval and role grants | Local IAM transaction |
| Quota check and reservation | Local resource-quota transaction |
| Quota settlement after a run | Outbox event consumed idempotently by resource-quota |
| Audit projection | Outbox event consumed idempotently by audit-security |
| Tool invocation log | Written by mcp-bus; asynchronous audit projection is optional |
| Document deletion cleanup | State change plus job-scheduler compensation |
| Cache and database | Cache-aside; Redis is optional in local mode |

The outbox uses `eventId` as the idempotency key. Consumers record processed IDs in `agt_event_consumed`.

## 8. Deployment Design

### 8.1 Monolith

- Existing `docker-compose.yml` remains valid.
- Backend runs on 8080.
- Frontend runs on 5173 locally or container port 5173.
- RAG sidecar runs on 8000.
- H2 is used only for zero-configuration demos.

### 8.2 Microservice

- `docker-compose.microservices.yml` starts middleware and all services.
- Local scripts start services in dependency order without Docker.
- Static service URLs are used when Nacos is disabled.
- Nacos discovery is enabled in container/production mode.
- Actuator health and Prometheus metrics are exposed for every Java service.
- SkyWalking Java agent configuration is optional and documented.

## 9. Screenshot and README Design

### 9.1 Screenshot capture

- Capture after both editions pass build and smoke verification.
- Use a 1440×1000 viewport.
- Normal pages: full-page screenshots.
- Dialogs and drawers: viewport screenshots with surrounding context.
- Save all images under `docs/screenshots/`.
- Include representative monolith screens and representative microservice/gateway evidence.
- Avoid destructive actions during capture.

### 9.2 README layout

1. Title and short product introduction.
2. Architecture diagram.
3. Feature diagram.
4. Representative screenshot gallery.
5. `<details>` section containing every screenshot.
6. Dual-edition comparison and directory structure.
7. Deployment instructions for both editions.
8. Local development startup instructions.
9. Middleware version recommendations, official download links, and installation tutorials.
10. Verification commands and troubleshooting.

## 10. Acceptance Criteria

### Frontend

- Every visible static UI string has a Chinese translation.
- English mode contains no untranslated Chinese UI copy.
- Chinese mode contains no untranslated English UI copy except approved brand names, codes, and user/business content.
- Language and theme controls work before and after login.
- Preferences persist across reloads.
- Light and dark themes pass visual checks on all primary routes.

### Monolith

- Existing backend tests pass.
- Existing API paths and response contracts remain compatible.
- Frontend build passes.
- Login, dashboard, chat, knowledge, prompt, tools, models, memory, evaluation, monitoring, governance, and resources pages render successfully.

### Microservice

- All ten deployables build independently.
- Services start independently in the documented order.
- Gateway routes preserve the public API contract.
- Tenant and permission isolation tests pass.
- Agent chat completes through remote RAG, model, tool, audit, and quota services.
- Post-run outbox events are consumed idempotently.
- Microservice frontend supports the same locale and theme controls as the monolith.

### Documentation

- Architecture and feature diagrams appear at the top of `README.md`.
- Representative images are visible directly.
- All captured images are available behind “View more.”
- Every image link resolves.
- Both editions have deployment and local startup instructions.
- Every required middleware has an official download link, recommended version, and installation steps.
