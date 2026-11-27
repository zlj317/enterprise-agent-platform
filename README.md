# 轨道交通企业级 Agent 平台（双版本）

面向职业教育与轨道交通仿真实训场景的多租户 Agent 平台。业务人员可以通过配置方式搭建实训助教、故障诊断和考培评测 Agent，并由平台统一提供 Prompt 工程、MCP 工具治理、RAG 知识检索、长期记忆、模型路由、评测、可观测和企业治理能力。

本仓库交付 **两个可独立部署的版本**，共用同一套 Vue 前端源码和公开 API 契约：

- **模块化单体版**：一个 Spring Boot 可执行 JAR，适合本地学习、快速联调和单机部署。
- **微服务版**：网关 + 9 个 Java 服务 + Python RAG 边车，适合按领域独立部署和演进。

两个版本均支持完整的中英文切换、浅色/深色主题以及浏览器偏好持久化。所有租户隔离、权限、配额、审计和状态流转最终由后端执行；前端菜单与按钮显隐不能替代服务端授权。

## 版本选择

| 对比项 | 模块化单体版 | 微服务版 |
|---|---|---|
| 后端入口 | `backend/EnterpriseAgentApplication` | `openapi-gateway` + 各领域服务 |
| 构建产物 | 1 个后端 JAR | 9 个独立服务 JAR |
| 浏览器 API 目标 | `8080` 或同源 Nginx | 网关 `9000` |
| 本地数据库 | 内存 H2（demo） | 文件型 H2（本地冒烟） |
| 容器数据库 | H2 demo | MySQL 8.4 |
| 服务发现 | 不需要 | 本地静态地址；生产可替换为 Nacos |
| 异步事件 | 本地异步任务与数据库状态 | 数据库 outbox + job-scheduler |
| Compose | `docker-compose.yml` | `docker-compose.microservices.yml` |
| 适用场景 | 学习、演示、单机交付 | 多团队、独立扩缩容、领域演进 |

## 功能全景

```mermaid
flowchart LR
    User[业务用户 / 管理员] --> Console[双语管理控制台]
    Console --> Workspace[工作台与 Agent 应用]
    Console --> AI[AI 工程]
    Console --> Ops[质量与运维]
    Console --> Gov[企业治理]
    Workspace --> Agent[Agent 编排 / 会话 / SSE]
    AI --> Prompt[Prompt 工作室]
    AI --> RAG[知识库与检索]
    AI --> MCP[MCP 与工具]
    AI --> Model[模型网关与路由]
    AI --> Memory[长期记忆]
    Ops --> Eval[评测与回归]
    Ops --> Trace[运行轨迹与监控]
    Gov --> Audit[审计哈希链]
    Gov --> Risk[风控与审批]
    Gov --> Quota[配额与账单]
    Gov --> DR[生命周期 / 灾备 / Webhook]
```

| 能力域 | 当前实现 |
|---|---|
| 身份与权限 | 多租户登录、不透明 Bearer Token、BCrypt、登录失败锁定、演示 SSO、OAuth2 客户端凭据、功能权限与租户数据边界 |
| Agent 应用 | 应用草稿、发布、不可变版本快照、回滚、会话、消息、反馈、同步执行与 SSE 阶段事件流 |
| Agent 运行时 | 有界工具循环、Token 预算、超时控制、风控检查、配额检查、工具授权、执行轨迹、幂等写入 |
| Prompt 工程 | 模板、片段、版本、变量编译、缺失变量提示、发布与 A/B 实验 |
| 工具与 MCP | MCP 服务与工具目录、工具授权、审批、Schema 参数校验、受控调用、调用日志与幂等控制 |
| RAG 知识库 | PDF、Word 和文本上传、异步解析、分块、词法检索、可选 Python 重排序、引用恢复、签名预览、归档 |
| 工作流 | 文档批量处理、暂停、恢复、取消、进度持久化、失败项记录 |
| 长期记忆 | 用户画像、事实、偏好和摘要记忆，词法召回、重要度、过期与清除 |
| 模型网关 | 模型供应商目录、容量与定价、主备路由元数据、连接测试、健康状态与用量记录 |
| 评测中心 | 评测集、异步评测运行、规则评分、基线对比、人工复核、CSV 导出 |
| 企业治理 | 配额、用量、账单、审批、审计哈希链、风控、生命周期、灾备演练、Webhook、合规与变更记录 |
| 运维与后台 | 工作台指标、运行与工具轨迹、Actuator、OpenAPI、通用资源管理后台 |

## 架构

### 模块化单体版

```mermaid
flowchart TB
    Browser[浏览器 Vue 3 控制台] --> Proxy[Nginx 或 Vite 开发代理]
    Proxy --> App[Spring Boot 模块化单体]
    App --> Auth[认证 / 租户 / 权限]
    App --> Agent[Agent 编排 / Prompt / 工具 / 模型 / 记忆]
    App --> Knowledge[RAG / 评测 / 治理 / 审计]
    App --> JDBC[JDBC Repository / DAO]
    JDBC --> DB[(H2 / MySQL / DM8)]
    App --> Sidecar[FastAPI RAG 边车]
    Sidecar --> Rank[无状态词法重排序]
```

Java 始终负责租户身份、授权、配额、审计、状态流转和编排。Python 边车不保存租户数据、数据库连接或会话状态，任意副本都可以处理请求。

### 微服务版

```mermaid
flowchart TB
    Browser[浏览器 Vue 3 控制台] --> GW[openapi-gateway :9000]
    GW --> IAM[iam-service :9011]
    GW --> Core[agent-core :9012]
    GW --> MCP[mcp-bus :9013]
    GW --> RAG[rag-service :9014]
    GW --> Model[model-gateway :9015]
    GW --> Audit[audit-security :9016]
    GW --> Quota[resource-quota :9017]
    Core --> MCP
    Core --> RAG
    Core --> Model
    Core --> Audit
    Core --> Quota
    RAG --> Sidecar[Python RAG 边车 :8010]
    Job[job-scheduler :9018] --> Outbox[(数据库 Outbox)]
    Job --> Quota
    Job --> Audit
    Job --> Core
    Job --> RAG
    IAM --> DB[(共享数据库)]
    Core --> DB
    MCP --> DB
    RAG --> DB
    Model --> DB
    Audit --> DB
    Quota --> DB
    Job --> DB
```

- 网关完成 Token 解析、路由和签名身份注入，不编排业务流程。
- `agent-core` 是唯一的请求期业务编排者，通过 HMAC 签名的内部 API 调用 RAG、模型、工具、审计和配额服务。
- 运行后的配额结算与审计投影通过 outbox 异步投递，消费端以 `eventId` 幂等去重。
- 每个服务只注册本领域资源；共享数据库按表归属划分边界，避免引入分布式事务框架。

## 界面预览

| 登录与工作台 | 对话与知识检索 |
|---|---|
| ![英文登录页](docs/images/01-login.png) | ![平台概览](docs/images/02-dashboard.png) |
| ![带引用的培训助手对话](docs/images/05-training-copilot-conversation.png) | ![知识库检索结果](docs/images/07-knowledge-retrieval.png) |

| 治理与主题 | 中文与微服务版 |
|---|---|
| ![审计链校验](docs/images/20-governance-audit.png) | ![深色主题仪表盘](docs/images/26-dashboard-dark.png) |
| ![中文仪表盘](docs/images/29-dashboard-zh.png) | ![微服务版仪表盘](docs/images/24-microservice-dashboard.png) |

<details>
<summary>查看完整截图画廊（34 张）</summary>

### 登录、工作台与 Agent 应用

![登录页](docs/images/01-login.png)
![平台概览](docs/images/02-dashboard.png)
![Agent 应用列表](docs/images/03-agent-applications.png)
![Agent 应用编辑抽屉](docs/images/03a-agent-application-editor.png)

### 培训助手

![培训助手欢迎页](docs/images/04-training-copilot.png)
![培训助手对话与引用](docs/images/05-training-copilot-conversation.png)

### 知识库与提示词

![知识库文档](docs/images/06-knowledge-documents.png)
![知识检索](docs/images/07-knowledge-retrieval.png)
![提示词工作室](docs/images/08-prompt-studio.png)
![提示词片段](docs/images/09-prompt-fragments.png)
![提示词实验](docs/images/09a-prompt-experiments.png)

### MCP、模型与记忆

![MCP 服务目录](docs/images/10-mcp-servers.png)
![工具调用控制台](docs/images/11-tool-invocation.png)
![模型网关连接测试](docs/images/12-model-gateway.png)
![模型路由](docs/images/13-model-routing.png)
![记忆中心](docs/images/14-memory-center.png)
![记忆召回测试](docs/images/15-memory-recall.png)

### 评测、监控与治理

![评测工作室](docs/images/16-evaluation-studio.png)
![运行监控](docs/images/17-runtime-monitor.png)
![运行轨迹](docs/images/18-runtime-trace.png)
![治理总览](docs/images/19-governance-overview.png)
![审计链](docs/images/20-governance-audit.png)
![风控评估](docs/images/21-governance-risk.png)
![生命周期与灾备](docs/images/22-governance-resilience.png)
![Webhook](docs/images/22a-governance-webhooks.png)

### 资源目录与微服务版

![资源目录](docs/images/23-resource-directory.png)
![微服务版仪表盘](docs/images/24-microservice-dashboard.png)
![微服务版培训助手](docs/images/24a-microservice-chat.png)

### 语言、主题与中文界面

![语言与主题控件](docs/images/25-language-theme-controls.png)
![深色仪表盘](docs/images/26-dashboard-dark.png)
![深色培训助手](docs/images/27-chat-dark.png)
![中文登录页](docs/images/28-login-zh.png)
![中文仪表盘](docs/images/29-dashboard-zh.png)
![中文培训助手](docs/images/30-chat-zh.png)
![中文治理中心](docs/images/31-governance-zh.png)

</details>

截图由 [scripts/capture-screenshots.mjs](scripts/capture-screenshots.mjs) 通过 Edge/Chrome 无头模式批量生成，统一宽度 1440，普通页面截取整页，抽屉和弹窗保留周边上下文。

## 目录结构

```text
.
├── platform-common/                 # 两版共享契约、服务、Repository 与基础设施
│   └── src/main/java/com/railway/agent/
│       ├── api/                     # 共享 HTTP Controller
│       ├── common/                  # 响应、异常、分页、幂等、JDBC、资源 CRUD
│       ├── config/                  # 有界线程池与 Jackson 配置
│       ├── dto/                     # 请求 DTO
│       ├── repository/              # Agent 数据访问
│       ├── security/                # 身份、权限、审计、密码编码
│       └── service/                 # Agent、RAG、Prompt、记忆、模型等领域服务
├── backend/                         # 模块化单体版
│   ├── src/main/java/com/railway/agent/
│   │   ├── api/                     # 单体领域 Controller 与资源注册表
│   │   ├── repository/              # 单体领域 DAO
│   │   ├── security/                # 单体认证过滤器与安全配置
│   │   └── service/                 # 运行时、治理、配额等领域服务
│   ├── src/main/resources/
│   │   ├── application.yml          # demo / mysql / dm Profile 与运行配置
│   │   └── db/                      # 标准 H2 结构和 MySQL / DM8 迁移脚本
│   └── src/test/java/               # 单元与接口测试
├── microservices/                   # 微服务版 Maven reactor
│   ├── platform-kernel/             # 微服务共享安全、内部 HMAC、Feign 与资源 Controller
│   ├── openapi-gateway/             # API 网关 :9000
│   ├── iam-service/                 # 身份与审批 :9011
│   ├── agent-core/                  # Agent、Prompt、记忆、评测 :9012
│   ├── mcp-bus/                     # MCP 与工具 :9013
│   ├── rag-service/                 # 知识库与工作流 :9014
│   ├── model-gateway/               # 模型与路由 :9015
│   ├── audit-security/              # 审计、风控与治理 :9016
│   ├── resource-quota/              # 配额与账单 :9017
│   ├── job-scheduler/               # Outbox 与定时任务 :9018
│   ├── db/                          # 微服务增量迁移
│   └── docker/                      # 通用 Java 镜像与中间件配置
├── frontend/                        # Vue 3 + Vite 管理控制台
│   ├── src/i18n/                    # 中英文目录与运行时翻译
│   ├── src/stores/                  # 认证与偏好状态
│   ├── src/components/              # 通用管理组件
│   └── src/views/                   # 13 个业务工作区
├── rag-service/                     # 无状态 FastAPI RAG 边车
├── scripts/                         # 启动、停止、冒烟、截图与文档校验
├── docs/                            # 设计、实现、数据库与截图
├── docker-compose.yml               # 单体版 Compose
└── docker-compose.microservices.yml # 微服务版 Compose
```

## 快速启动

### 方式一：Docker Compose 启动单体版

前置要求：Docker Engine 与 Docker Compose Plugin。

```bash
docker compose up --build -d
docker compose ps
```

| 服务 | 地址 |
|---|---|
| 管理控制台 | http://localhost:5173 |
| 后端 API | http://localhost:8080 |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| OpenAPI 规范 | http://localhost:8080/v3/api-docs |
| 后端健康检查 | http://localhost:8080/actuator/health |
| 前端健康检查 | http://localhost:5173/healthz |

```bash
docker compose logs -f backend
docker compose logs -f rag
docker compose logs -f frontend
docker compose down
```

`docker compose down` 会保留上传文件命名卷；内存 H2 数据库在容器重建后不会保留。

### 方式二：PowerShell 一键启动单体版

前置要求：JDK 17、Maven 3.9.9+、Node.js 22/24、pnpm 10+、Python 3.12。

```powershell
.\scripts\start-monolith.ps1
# 已构建且只想重启进程时：
.\scripts\start-monolith.ps1 -SkipBuild
```

脚本会依次构建共享模块和后端、准备 Python 虚拟环境、启动 RAG 边车与后端、等待健康检查，再启动前端。

```text
Frontend: http://127.0.0.1:5173
Backend:  http://127.0.0.1:8080
RAG:      http://127.0.0.1:8000
Logs:     .runtime/monolith
```

停止：

```powershell
.\scripts\stop-local.ps1 -Edition monolith
```

### 方式三：手动本地开发

#### 1. 构建共享模块与后端

```powershell
mvn -f platform-common/pom.xml install
mvn -f backend/pom.xml package
java -jar backend/target/enterprise-agent-platform-1.0.0.jar
```

默认启用 `demo` Profile，自动创建内存 H2 数据库并加载演示数据。

#### 2. 启动 Python RAG 边车

```powershell
python -m venv .venv-rag
.\.venv-rag\Scripts\python.exe -m pip install -r rag-service/requirements.txt
.\.venv-rag\Scripts\python.exe -m uvicorn app:app --reload --host 127.0.0.1 --port 8000 --app-dir rag-service
```

后端默认使用本地词法排序。需要边车重排序时，在启动后端前设置：

```powershell
$env:RAG_SIDECAR_ENABLED = "true"
$env:RAG_SIDECAR_URL = "http://127.0.0.1:8000"
```

边车不可用时会自动回退到本地排序，不会阻断知识检索主流程。

#### 3. 启动前端

```powershell
corepack enable
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend dev
```

访问 http://127.0.0.1:5173。Vite 将 `/api` 和 `/files` 代理到 `BACKEND_URL`，默认 `http://127.0.0.1:8080`。

### 方式四：PowerShell 一键启动微服务版

```powershell
.\scripts\start-microservices.ps1
# 跳过构建：
.\scripts\start-microservices.ps1 -SkipBuild
# 后端联调时复用现有前端：
.\scripts\start-microservices.ps1 -SkipFrontend
```

脚本先安装 `platform-common`，再构建微服务 reactor；随后依次启动 RAG 边车、IAM、Agent、MCP、模型、审计、配额、RAG、调度器和网关。本地模式使用 `.runtime/microservices/h2` 文件型 H2 与静态服务地址。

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
Logs:          .runtime/microservices
```

停止：

```powershell
.\scripts\stop-local.ps1 -Edition microservices
# 兼容命令：
.\scripts\stop-microservices.ps1
```

#### 单体与微服务前端并行运行

默认两个启动脚本都使用 5173。需要同时保留两套前端时，先启动单体，再以 `-SkipFrontend` 启动微服务后端，然后手动启动第二个 Vite 实例：

```powershell
$env:BACKEND_URL = "http://127.0.0.1:9000"
pnpm --dir frontend dev --port 5174
```

### 方式五：Docker Compose 启动微服务版

```powershell
Copy-Item .env.microservices.example .env
# 修改 .env 中的数据库密码、内部签名密钥与预览签名密钥
docker compose -f docker-compose.microservices.yml up -d --build
docker compose -f docker-compose.microservices.yml ps
```

该拓扑默认启动 MySQL 8.4、9 个 Java 服务、前端和 RAG 边车。数据库首次启动时会按顺序执行：

1. `backend/src/main/resources/db/migration/mysql/V1__init.sql`
2. `backend/src/main/resources/db/migration/mysql/V2__demo_data.sql`
3. `microservices/db/V3__microservice_support.sql`

可选中间件通过 `middleware` Profile 启动：

```bash
docker compose -f docker-compose.microservices.yml --profile middleware up -d redis minio nacos rocketmq-nameserver rocketmq-broker prometheus skywalking-oap skywalking-ui
```

停止并保留数据卷：

```bash
docker compose -f docker-compose.microservices.yml --profile middleware down
```

> Compose 中的默认密码和签名密钥仅用于本地评估。部署到共享环境前必须全部替换；非演示模式会拒绝空签名密钥、已知默认密钥和过短密钥。

## 演示账号

以下账号仅用于本地演示，**不得初始化到生产环境**。

| 租户 ID | 用户名 | 密码 | 角色 |
|---|---|---|---|
| 1001 | `admin` | `Admin@123` | 超级管理员 |
| 1001 | `teacher` | `Teacher@123` | 组织管理员、Agent 开发者 |
| 1001 | `student` | `Student@123` | 业务用户 |
| 1001 | `auditor` | `Audit@123` | 只读审计员 |
| 1001 | `ops` | `Ops@123` | 运维管理员 |
| 1001 | `finance` | `Finance@123` | 财务运营 |
| 1002 | `supplier` | `Supplier@123` | 供应商用户 |

登录页提供固定演示 SSO 代码。该功能不是生产 OIDC 联邦认证，仅用于验证不同角色的界面和权限边界。

## 中间件版本、下载与安装

### 版本与必需性

| 中间件 | 推荐版本 | 必需性 | 官方下载 | 项目对应配置 |
|---|---|---|---|---|
| JDK | 17（Temurin） | 必需 | https://adoptium.net/temurin/releases/?version=17 | `java -version` |
| Maven | 3.9.9+ | 必需 | https://maven.apache.org/download.cgi | `mvn -version` |
| Node.js | 22 LTS 或 24 | 必需 | https://nodejs.org/en/download | `node -v` |
| pnpm | 10+ | 必需 | https://pnpm.io/installation | `corepack enable` |
| Python | 3.12 | RAG 边车需要 | https://www.python.org/downloads/ | `rag-service/requirements.txt` |
| Docker | 当前稳定版 | 容器模式需要 | https://docs.docker.com/get-started/get-docker/ | 两个 Compose 文件 |
| MySQL | 8.4 LTS | 微服务容器/生产需要 | https://dev.mysql.com/downloads/mysql/8.4.html | `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` |
| 达梦 DM8 | 8.1.x | 单体可选 | https://eco.dameng.com/download/ | `DM_URL`、`DM_USERNAME`、`DM_PASSWORD` |
| Redis | 8.x | 可选，当前基线未接入 | https://redis.io/downloads/ | Compose `middleware` Profile |
| Nacos | 3.3.0 | 可选，当前使用静态地址 | https://nacos.io/en/download/ | Compose `middleware` Profile |
| RocketMQ | 5.5.1 | 可选，当前使用数据库 outbox | https://rocketmq.apache.org/download/ | Compose `middleware` Profile |
| MinIO | 当前稳定版 | 可选，当前使用本地文件 | https://min.io/download | Compose `middleware` Profile |
| SkyWalking OAP/UI | 11.1.0 | 可选 | https://skywalking.apache.org/downloads/ | `JAVA_TOOL_OPTIONS` |
| Prometheus | 3.x | 可选 | https://prometheus.io/download/ | `microservices/docker/prometheus.yml` |

### MySQL 8.4

1. Windows 使用 MySQL Installer 选择 Server 8.4；Linux 使用官方 APT/YUM 仓库安装 Community Server。
2. 设置 root 密码，创建数据库与业务账号：

```sql
CREATE DATABASE agent_platform CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'agent'@'%' IDENTIFIED BY 'replace-with-a-strong-password';
GRANT ALL PRIVILEGES ON agent_platform.* TO 'agent'@'%';
FLUSH PRIVILEGES;
```

3. 执行 `V1__init.sql`、`V2__demo_data.sql`；微服务版再执行 `microservices/db/V3__microservice_support.sql`。
4. 单体连接：

```powershell
$env:SPRING_PROFILES_ACTIVE = "mysql"
$env:DB_URL = "jdbc:mysql://localhost:3306/agent_platform?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
$env:DB_USERNAME = "agent"
$env:DB_PASSWORD = "replace-with-a-strong-password"
java -jar backend/target/enterprise-agent-platform-1.0.0.jar
```

默认 `DB_INIT_MODE=never`，应用启动不会自动执行迁移。修改标准 H2 结构后可运行 `python scripts/prepare_migrations.py` 重新生成 MySQL/DM8 脚本，但必须人工审核后执行。

### 达梦 DM8

1. Windows 使用官方安装程序；Linux 使用官方 RPM/DEB 或二进制包，并检查 `dm_svc.conf` 中的监听端口。
2. 创建 `AGENT_PLATFORM` 数据库与业务用户，执行 `backend/src/main/resources/db/migration/dm/V1__init.sql` 和 `V2__demo_data.sql`。
3. 使用 DM Profile 与驱动：

```powershell
$env:SPRING_PROFILES_ACTIVE = "dm"
$env:DM_URL = "jdbc:dm://localhost:5236/AGENT_PLATFORM"
$env:DM_USERNAME = "your_dm_user"
$env:DM_PASSWORD = "your_dm_password"
mvn -f backend/pom.xml -Pdm-driver spring-boot:run
```

DM8 脚本属于兼容性基线，发布前必须针对实际版本完成建表、索引、字符集、时间类型和事务回归。

### Redis 8.x（可选）

Windows 推荐通过 WSL2 安装 Linux 版，或直接使用 Compose 中的官方镜像；Linux 可使用官方包仓库。

```bash
# Linux：仅监听本机，开启 AOF 持久化
redis-server --bind 127.0.0.1 --appendonly yes
```

当前平台未接入 Redis，配额、限流和幂等仍使用数据库或进程内状态。Compose 的 Redis 仅提供后续演进基础设施。

### Nacos 3.3.0（可选）

Windows 解压后执行 `bin/startup.cmd -m standalone`；Linux 执行 `sh bin/startup.sh -m standalone`。控制台默认位于 `8848`，客户端 gRPC 端口为 `9848`。启用认证并设置 `NACOS_AUTH_TOKEN` 后再用于共享环境。

```bash
docker compose -f docker-compose.microservices.yml --profile middleware up -d nacos
```

当前应用使用静态服务地址，启动 Nacos 不会自动改变服务发现方式；生产切换需要另行配置并验证。

### RocketMQ 5.5.1（可选）

Windows 解压后分别启动 NameServer 与 Broker；Linux 使用官方脚本：

```bash
sh mqnamesrv
sh mqbroker -n 127.0.0.1:10911
```

Compose 已提供 NameServer、Broker 与 `microservices/docker/rocketmq-broker.conf`。当前事件投递基线是数据库 outbox，RocketMQ 仅作为后续演进组件。

### MinIO（可选）

Windows/Linux 可下载服务端二进制，设置 `MINIO_ROOT_USER` 与 `MINIO_ROOT_PASSWORD` 后启动。Compose 将 API 映射到 `9002`、控制台映射到 `9003`：

```bash
docker compose -f docker-compose.microservices.yml --profile middleware up -d minio
```

当前上传文件保存在 `APP_UPLOAD_DIR` / `UPLOAD_DIR`，尚未接入 MinIO。

### SkyWalking 11.1.0（可选）

```bash
docker compose -f docker-compose.microservices.yml --profile middleware up -d skywalking-oap skywalking-ui
```

UI 位于 `8088`。为 Java 服务挂载 SkyWalking Java Agent，并通过 `JAVA_TOOL_OPTIONS=-javaagent:/agent/skywalking-agent.jar` 指向 OAP；Agent 包与探针配置需按部署环境准备。

### Prometheus 3.x（可选）

```bash
docker compose -f docker-compose.microservices.yml --profile middleware up -d prometheus
```

控制台位于 `9090`，抓取目标配置在 `microservices/docker/prometheus.yml`。所有 Java 服务通过 Actuator 暴露 `health`、`metrics` 与 `prometheus` 端点；仅健康接口公开，详细信息仍需授权。

## 数据库配置

### H2 演示环境

- 单体启动时自动执行 `backend/src/main/resources/db/demo/schema.sql` 和 `data.sql`。
- 单体数据保存在内存中，应用重启后重置。
- 微服务本地模式使用 `.runtime/microservices/h2` 文件型 H2，便于重复冒烟。
- 上传文件默认保存在 `./data/uploads`；Compose 使用命名卷持久化上传文件。

### MySQL 8.4

标准结构源文件是 `backend/src/main/resources/db/demo/schema.sql`，迁移脚本生成后位于 `backend/src/main/resources/db/migration/mysql/`。生产环境应先人工审核并在目标数据库执行脚本。

## 常用配置

| 环境变量 | 说明 | 默认值 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | 单体数据库 Profile：`demo`、`mysql`、`dm` | `demo` |
| `SERVER_PORT` | 后端端口 | `8080` |
| `APP_DEMO_MODE` | 是否启用演示行为 | 由 Profile 决定 |
| `APP_UPLOAD_DIR` / `UPLOAD_DIR` | 上传文件目录 | `./data/uploads` |
| `PREVIEW_SIGNING_SECRET` | 文档签名预览密钥 | demo 提供固定值；生产必须注入 |
| `INTERNAL_SIGNING_SECRET` | 微服务内部 HMAC 签名密钥 | 本地脚本/Compose 提供演示值；生产必须替换 |
| `RAG_SIDECAR_ENABLED` | 是否启用 Python 重排序 | `false`（启动脚本设为 `true`） |
| `RAG_SIDECAR_URL` | Python 边车地址 | `http://localhost:8000` |
| `CORS_ALLOWED_ORIGINS` | 允许的跨域来源 | 本地 5173/5174 |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | MySQL 连接配置 | 无生产默认值 |
| `DM_URL` / `DM_USERNAME` / `DM_PASSWORD` | DM8 连接配置 | 无生产默认值 |
| `IAM_SERVICE_URL` | IAM 服务地址 | 本地 `9011` / Compose `iam-service:9011` |
| `AGENT_CORE_URL` | Agent 服务地址 | 本地 `9012` / Compose `agent-core:9012` |
| `MCP_BUS_URL` | MCP 服务地址 | 本地 `9013` / Compose `mcp-bus:9013` |
| `RAG_SERVICE_URL` | RAG Java 服务地址 | 本地 `9014` / Compose `rag-service:9014` |
| `MODEL_GATEWAY_URL` | 模型服务地址 | 本地 `9015` / Compose `model-gateway:9015` |
| `AUDIT_SECURITY_URL` | 审计服务地址 | 本地 `9016` / Compose `audit-security:9016` |
| `RESOURCE_QUOTA_URL` | 配额服务地址 | 本地 `9017` / Compose `resource-quota:9017` |
| `JOB_SCHEDULER_URL` | 调度服务地址 | 本地 `9018` / Compose `job-scheduler:9018` |
| `BACKEND_URL` | Vite 开发代理目标 | `http://127.0.0.1:8080` |
| `VITE_API_BASE_URL` | 独立前端部署时的 API 网关地址 | 空，使用同源 |

运行超时、工具重试、Token 预算、知识检索上限、评测阈值和 outbox 退避等参数均已外置到 YAML，并附中文注释，详见 `backend/src/main/resources/application.yml` 与 `microservices/platform-kernel/src/main/resources/microservices-common.yml`。

## 构建与验证

### 后端全量测试与打包

```powershell
mvn test
mvn -f platform-common/pom.xml install
mvn -f backend/pom.xml -DskipTests package
mvn -f microservices/pom.xml -DskipTests package
```

根 `pom.xml` 按 `platform-common` → `backend` / `microservices` 的顺序聚合模块。单独构建微服务前必须先安装共享模块，否则新环境会因解析不到 `com.railway:platform-common:1.0.0` 而失败。

Windows 下运行中的 JAR 会被文件锁占用，重新打包前执行：

```powershell
.\scripts\stop-local.ps1 -Edition monolith
.\scripts\stop-local.ps1 -Edition microservices
```

### Python 边车测试

```powershell
.\.venv-rag\Scripts\python.exe -m unittest discover -s rag-service/tests -v
```

### 前端构建

```powershell
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend build
```

`pnpm build` 会先执行 i18n 键覆盖与硬编码检查，再运行 `vue-tsc` 类型检查并生成 `dist/`。

### 双版本端到端冒烟

先启动已加载演示数据的对应版本，再执行：

```powershell
# 单体版
$env:BASE_URL = "http://127.0.0.1:8080"
python scripts/smoke_test.py

# 微服务版
$env:BASE_URL = "http://127.0.0.1:9000"
python scripts/smoke_test.py
```

冒烟脚本覆盖登录、OAuth 权限范围、Prompt 编译、评测、配额、文档工作流暂停/恢复/取消、Agent 运行幂等、引用与消息持久化、审计链验证。脚本会创建唯一命名的测试文档并刻意保留上传记录，便于失败后检查现场；请勿对生产租户执行演示冒烟脚本。

### 文档校验

```powershell
python scripts/verify-docs.py
```

校验 README/docs 相对链接、图片存在性、34 张截图画廊完整性、Mermaid 围栏与必需章节。

## 代码导读

建议按以下顺序阅读：

1. [后端启动类](backend/src/main/java/com/railway/agent/EnterpriseAgentApplication.java) 与 [SecurityConfig](backend/src/main/java/com/railway/agent/security/SecurityConfig.java)。
2. [AuthFilter](backend/src/main/java/com/railway/agent/security/AuthFilter.java) 与共享 [PermissionService](platform-common/src/main/java/com/railway/agent/security/PermissionService.java)。
3. 共享 [AgentController](platform-common/src/main/java/com/railway/agent/api/AgentController.java) → [AgentCommandService](platform-common/src/main/java/com/railway/agent/service/AgentCommandService.java) → [AgentRuntimeService](backend/src/main/java/com/railway/agent/service/AgentRuntimeService.java) / [AgentRepository](platform-common/src/main/java/com/railway/agent/repository/AgentRepository.java)。
4. [KnowledgeService](platform-common/src/main/java/com/railway/agent/service/KnowledgeService.java) 与 [RagSidecarClient](platform-common/src/main/java/com/railway/agent/service/RagSidecarClient.java)。
5. [JdbcRepository](platform-common/src/main/java/com/railway/agent/common/JdbcRepository.java)、[ResourceService](platform-common/src/main/java/com/railway/agent/common/resource/ResourceService.java) 与 [ResourceController](backend/src/main/java/com/railway/agent/api/ResourceController.java)。
6. [GatewayRoutes](microservices/openapi-gateway/src/main/java/com/railway/agent/micro/gateway/GatewayRoutes.java)、[GatewayAuthFilter](microservices/openapi-gateway/src/main/java/com/railway/agent/micro/gateway/GatewayAuthFilter.java) 与 [InternalHmac](microservices/platform-kernel/src/main/java/com/railway/agent/micro/InternalHmac.java)。
7. [OutboxDispatcher](microservices/job-scheduler/src/main/java/com/railway/agent/micro/scheduler/OutboxDispatcher.java)。
8. [前端统一请求层](frontend/src/api/http.ts)、[ChatView](frontend/src/views/ChatView.vue) 与 [i18n 运行时](frontend/src/i18n/runtime.ts)。

后端遵循 **Controller → Service → Repository/DAO → 数据库** 分层，DTO/VO 负责公开契约；Controller 不持有 `JdbcTemplate`，也不内嵌 SQL。共享契约和跨版本代码位于 `platform-common`，微服务专属安全与内部通信位于 `platform-kernel`。

## 安全说明

- 租户隔离、资源归属、权限、保留字段和密钥脱敏由后端最终裁决。
- 用户密码使用 BCrypt；兼容历史演示数据中的 `{noop}` 与原始 BCrypt 格式，生产初始化必须替换为安全哈希。
- 微服务内部请求携带 HMAC 签名，签名覆盖方法、路径、时间戳、nonce 与身份字段；下游服务拒绝过期、重放或无效签名。
- API 密钥只保存环境变量引用，不在浏览器或业务响应中暴露真实值。
- 写接口支持服务端幂等键，Agent 重复请求会重放原运行而不是重复计费。
- 文档预览使用签名 URL，上传文件不直接暴露为公共静态目录。
- 审计日志使用 SHA-256 哈希链，可通过治理接口校验完整性。
- Markdown 渲染禁用原始 HTML，模型输出通过文本插值展示。
- SSE 使用 `fetch` 和 `AbortController`，避免浏览器 `EventSource` 无法携带 Authorization 请求头的问题。

## 已知边界与生产演进

| 边界 | 当前行为 | 生产演进方向 |
|---|---|---|
| SSE | 推送检索、工具、模型和回答等生命周期阶段 | Token 增量、Redis Streams、`Last-Event-ID` 回放 |
| RAG | 本地词法检索与可选边车重排序 | Embedding、混合检索、向量数据库、OCR |
| 记忆 | 用户维度词法召回 | 向量召回、Redis 热缓存、分层摘要 |
| 配额与限流 | 数据库或进程内状态 | Redis 原子计数、Lua、分布式令牌桶 |
| 缓存 | 基础进程内缓存 | Cache Aside、主动失效、延迟双删和 TTL |
| 工作流 | 数据库任务、异步执行器与 outbox | RocketMQ、幂等消息、补偿与跨服务最终一致性 |
| 文件存储 | 本地目录与命名卷 | MinIO、生命周期、版本与跨区域复制 |
| 服务发现 | 本地静态地址 | Nacos 注册发现与健康治理 |
| 容灾 | 模拟演练与结果记录 | 真实主备切换、RTO/RPO 验证与定期演练 |
| 评测 | 词法与规则评分 | 独立 LLM 裁判、人工抽检、分布式评测执行器 |
| 可观测 | traceId、日志、审计链和 Actuator | OpenTelemetry、SkyWalking、Prometheus、Grafana |
| 部署 | 单后端容器与独立微服务容器 | Kubernetes、服务网格与多副本治理 |
| DM8 | 单体兼容性基线 | 针对实际版本完成驱动、SQL 与事务验证 |

## 文档

- [双版本目标架构设计](docs/Dual-Edition-Design.md)
- [实现顺序与验证计划](docs/Dual-Edition-Implementation.md)
- [平台架构与数据库设计](docs/Agent平台架构与数据库设计文档.md)
- [当前实现进度与待办](docs/2026-11-26-实现进度与暂停待办.md)

## 许可证

本项目当前未声明开源许可证。用于企业内部学习、演示和二次开发前，请由项目维护者补充适用的许可证与使用范围。
