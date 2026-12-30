<div align="center">

# 马帮 · 跨境采供协同工作台

**从一张商品照片，到一单采购履约闭环**

面向跨境电商的采供协同演示系统：真实 1688 货源、本地 AI 以图找货、五角色协作，
把「选品 → 确认货源 → 补货 → 采购 → 履约 → 入库 → 上架 → 对账关闭」完整串起来。

[![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.3-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![React](https://img.shields.io/badge/React-18-61DAFB?logo=react&logoColor=black)](https://react.dev/)
[![TypeScript](https://img.shields.io/badge/TypeScript-5-3178C6?logo=typescript&logoColor=white)](https://www.typescriptlang.org/)
[![Vite](https://img.shields.io/badge/Vite-5-646CFF?logo=vite&logoColor=white)](https://vitejs.dev/)
[![Playwright](https://img.shields.io/badge/Playwright-E2E-2EAD33?logo=playwright&logoColor=white)](https://playwright.dev/)
[![Offline](https://img.shields.io/badge/离线运行-无需_API_密钥-2f6f44)](#快速开始)

[快速开始](#快速开始) · [功能地图](#功能地图) · [五个角色](#五个角色) · [技术架构](#技术架构) · [测试](#测试与质量) · [延伸阅读](#延伸阅读)

</div>

![老板总览](docs/assets/readme/overview.png)

> 截图取自本地演示的初始状态：主杯子店铺已断货 2 天、可卖库存 0 个，老板视角只读查看。

## 这是什么

马帮是一套**可离线运行的本地演示系统**，不是产品原型图：前端由后端单端口同源托管，
后端带版本化迁移与真实业务约束，浏览器测试驱动的是打包后的同一个 jar。

- **真实数据打底**：120 条真实 1688 货源快照形成 117 个内部 SKU，保留原始链接、采集时间与采集证据；缺失值不猜。
- **本地 AI 参与选品**：Chinese-CLIP ViT-B/16 在 CPU 上做以图找货，返回可追溯的 Top-5 候选，只建议、不自动采用。
- **一条完整主线**：从店铺断货与补货建议 100 个出发，创建采购单、模拟下单、两批发货、分仓实收、验收上架，
  到处理破损与未发差异、财务确认退款 ¥96.60、采购单自动关闭。
- **五个角色、同一组事实**：老板、采购、仓库、财务、店铺各有明确权限；总览、采购单时间线与全局时间线读取同一张只追加审计事件表。
- **数据来源在界面上说清楚**：真实 1688 快照、内部目录主数据、内部模拟数据、模拟平台动作、AI 建议分别有明确标签。

## 界面预览

| 真实货源目录 | 供应商比较 |
|:---:|:---:|
| ![真实货源目录](docs/assets/readme/catalog.png) | ![供应商比较](docs/assets/readme/sourcing.png) |
| **AI 以图找货** | **补货建议** |
| ![AI 以图找货](docs/assets/readme/ai-search.png) | ![补货建议](docs/assets/readme/replenishment.png) |
| **仓库作业** | **店铺库存** |
| ![仓库作业](docs/assets/readme/warehouse.png) | ![店铺库存](docs/assets/readme/store.png) |

## 功能地图

### 选品与货源

- **真实货源目录**：120 条真实 1688 货源，展示列表展示价、起订量、供应商与平台年限；缺失起订量显示「平台列表未展示」并保留原文。
- **来源证据**：每条货源可追溯到快照版本、原始采集页与 SHA-256；只读「来源与导入」页展示快照刷新记录与变更摘要。
- **本地 AI 以图找货**：上传图片后返回 Top-5 内部 SKU 与 Top-5 真实货源候选，附相似度、pHash 与阈值证据；低于阈值时明确显示「未可靠匹配」。
- **供应商比较**：同一内部 SKU 下比较多个真实货源，交期与历史合格率明确标注为内部模拟指标；按可配置权重给出确定性推荐排序。
- **人工确认与建档**：采购可确认货源、绑定多个货源，或从真实货源创建新的内部 SKU；系统不自动确认、不自动选源。

### 补货与采购

- **店铺断货与模拟销量**：展示最近 7 个完整日的模拟销量、已断货天数、可卖库存与仓库分布。
- **补货建议**：给出完整公式与展开计算（主场景 100 个），输入项全部来自服务端；采购可覆盖数量但必须填写原因，覆盖记录进入审计。
- **创建采购单**：冻结价格、供应商与来源快照，固定深圳仓 / 义乌仓分配；同一采购单只对应一个供应商。
- **独立数量链**：下单量、平台已付量、供应商声明发货量、在途、仓库实收、验收合格、上架可卖、残次、已取消未发、已结算各自独立计算、互不覆盖。
- **模拟下单与订单拉取**：模拟下单生成待拉取的平台订单；订单拉取后视为已支付并只生成一笔预付款（主场景 ¥1,380.00），重复拉取幂等。

### 履约、仓库与结算

- **模拟供应商分批发货**：按采购行创建带模拟物流单号的发货批次，受仓配分配量与未发余量约束。
- **仓库实收与验收**：仓库按深圳仓 / 义乌仓上下文查看待收批次，分批实收、录入验收；超量被拒绝且无副作用。
- **残次与上架**：验收合格进入对应仓库「待上架」库存桶，残次进入「残次品」库存桶并写不可变库存流水；上架后可卖库存增加，店铺恢复事件只记录一次。
- **差异与退款**：未发与破损差异按「退款、不补发」处理，形成供应商待退；财务确认退款到账后，满足全部关闭条件时采购单自动关闭，关闭后所有写入返回 409。
- **总览、时间线与审计**：老板总览从真实业务事实派生缺货、在途、待处理差异、待退款与七阶段采购单摘要，并可下钻；采购单详情与全局时间线展示同一组审计事件。

<details>
<summary><b>按 T1–T15 查看交付范围</b></summary>

| 交付项 | 内容 |
| --- | --- |
| T1 真实货源目录 | 120 条真实 1688 货源 → 117 个内部 SKU，来源证据与缺失值标识 |
| T2 本地 AI 以图找货 | Chinese-CLIP ViT-B/16 量化 ONNX，Top-5 候选与相似证据 |
| T3 供应商比较与建档 | 人工确认、多货源绑定、从真实货源创建内部 SKU |
| T4 店铺断货与补货建议 | 模拟销量历史、断货状态、补货公式与采购覆盖审计 |
| T5 采购单与独立数量链 | 冻结价格与来源、两仓分配、十项独立数量口径 |
| T6 模拟下单、拉取与预付款 | 每单一个平台订单、一笔预付款，重复拉取幂等 |
| T7 模拟供应商分批发货 | 按行按仓的声明发货、在途与未发余量 |
| T8 仓库实收 | 仓库上下文、分批实收、超收拒绝 |
| T9 验收与残次 | 合格待上架 / 残次品库存桶、自动破损差异、已验收成本 |
| T10 上架可卖 | 仓库上架、可卖库存与店铺恢复事件 |
| T11 差异处理 | 未发与破损差异、退款不补发、供应商待退 |
| T12 退款到账与关闭 | 财务确认到账、自动关闭与终态只读 |
| T13 总览与统一时间线 | 老板总览、阶段下钻、跨角色一致的时间线与审计 |
| T14 快照刷新 | 只读导入记录、货源停用不删除、历史采购单冻结值不变 |
| T15 演示包装与整线验收 | 一键准备 / 启动 / 重置、离线运行、完整主线与双分辨率验证 |

</details>

## 五个角色

演示采用固定操作人，无需登录，界面右上角可随时切换视角。权限由服务端推导，前端只做展示。

| 角色 | 演示身份 | 能做什么 |
| --- | --- | --- |
| 老板 | 王老板 | 只读：总览、目录、采购单、财务、仓库、店铺与审计 |
| 采购 | 林采购 | 补货覆盖、以图找货、确认货源、绑定与建档、创建采购单、模拟下单与拉取、创建发货批次、创建与处理差异 |
| 仓库 | 吴仓管 | 本仓实收、验收、上架；其余只读 |
| 财务 | 周财务 | 确认退款到账；其余只读 |
| 店铺 | 苏店长 | 只读：店铺库存、目录、采购单与审计 |

## 主线流程

```mermaid
flowchart LR
    A[真实货源目录<br/>120 条 1688 快照] --> B[本地 AI 以图找货<br/>Chinese-CLIP]
    B --> C[供应商比较<br/>人工确认货源]
    C --> D[店铺断货<br/>补货建议 100 个]
    D --> E[创建采购单<br/>独立数量链]
    E --> F[模拟下单 / 订单拉取<br/>预付款 ¥1,380.00]
    F --> G[模拟供应商分批发货<br/>深圳仓 48 / 义乌仓 47]
    G --> H[仓库实收 20+28 / 47]
    H --> I[验收 46+2 / 47<br/>残次 2 自动生成差异]
    I --> J[两仓上架 46 / 47<br/>店铺可卖 93]
    I --> K[采购处理破损 2<br/>与未发 5]
    K --> L[财务确认退款 ¥96.60<br/>采购单自动关闭]
    J --> L
```

## 快速开始

**环境要求**：Java 21、Maven 3.9+、Node.js 20+（本项目在 Node 24 上验证）、npm；浏览器测试另需本机安装 Chrome。
演示与测试**不需要任何外部 API 密钥**。

```bash
npm run demo
```

首次执行会依次完成：校验环境 → 安装前端依赖 → 前端类型检查与构建 → Maven 打包后端
→ 准备并校验本地 AI 模型（首次需要下载）→ 校验资产 → 启动服务。
完成后打开 **<http://localhost:8080>**。

已经准备过的话，用更快的离线启动：

```bash
npm run start:prepared   # 只校验已准备好的 jar、图片与模型并直接启动；不构建、不下载
```

其他常用命令：

| 命令 | 作用 |
| --- | --- |
| `npm run demo` | 干净环境一键准备并启动（首次需要联网） |
| `npm run start:prepared` | 离线启动（演示日推荐） |
| `npm run demo:offline` | 完全离线重建前端 / 后端后启动 |
| `npm run demo:reset` | 重置演示数据，回到初始状态（先停止后端） |
| `npm run dev:backend` | 开发模式后端（`spring-boot:run`） |
| `npm run dev:frontend` | 开发模式前端（<http://localhost:5173>，代理到 8080） |
| `npm run verify:assets` | 校验快照、图片清单、依赖清单与模型 |
| `npm run verify:demo` | 启动 → 写入 → 重置生命周期验收 |
| `npm run import:snapshot` | 导入新的 1688 快照（受控运维入口） |
| `npm run eval:ai` | 真实模型以图找货质量评测 |

### 环境变量

| 变量 | 作用 | 默认 |
| --- | --- | --- |
| `SERVER_PORT` | 服务端口 | `8080` |
| `MABANG_DB_FILE` | 演示库文件路径（H2） | `data/mabang-demo.mv.db` |
| `MABANG_AI_MODEL_DIR` | 已校验的模型缓存目录 | `./models/chinese-clip-vit-base-patch16` |
| `MABANG_AI_PROVIDER` | AI 提供方 | `chinese-clip` |
| `MABANG_AI_WARM_INDEX_ON_STARTUP` | 启动时预热图片索引 | 见交付明细 |
| `MABANG_OPS_TOKEN` | 快照导入的本地运维令牌 | `local-demo-ops-token`（仅本地演示） |

例如本机模型放在其他目录时：

```powershell
$env:MABANG_AI_MODEL_DIR = 'D:\mabang-model-cache\chinese-clip-vit-base-patch16'
npm run start:prepared
```

## 技术架构

| 层 | 技术 |
| --- | --- |
| 后端 | Java 21 · Spring Boot 3.3 · JDBC · Flyway 版本化迁移 · H2 |
| 本地 AI | Chinese-CLIP ViT-B/16 量化 ONNX · ONNX Runtime Java 1.20.0 CPU · TwelveMonkeys ImageIO（WebP / JPEG） |
| 前端 | React 18 · TypeScript 5 · Vite 5 · Ant Design 5 · React Router 6 |
| 测试 | JUnit 5 + `TestRestTemplate`（真实 Spring 上下文、内存 H2）· Playwright + Chrome |
| 运行形态 | 单个 Java 进程同源提供 API、前端页面与本地商品图 |

- **浏览器不直连 1688**：目录读取本地快照；模型权重不随仓库分发，缓存目录经过大小与 SHA-256 校验。
- **数据可追溯**：真实 1688 快照、内部目录主数据、内部模拟数据、模拟平台动作、AI 建议分别使用固定 `dataSource` 标签。
- **审计只追加**：采购单详情、老板总览与全局时间线读取同一审计事件表，五个角色看到同一组事实。

## 测试与质量

```bash
# 后端 HTTP API：真实 Spring 上下文 + Flyway 迁移 + 内存 H2
npm run test:backend

# 浏览器主线：基础套件 + T5–T15，共 13 套 Playwright 配置（需先 npm run build）
npm run test:e2e

# 5,000 个合成 SKU 的分页 / 检索容量测试（独立内存库，不影响演示数据）
npm run test:capacity

# 离线资产与启动 / 重置生命周期验收
npm run verify:assets
npm run verify:demo
```

- 当前完整 `npm run test:e2e` 共 **63 个用例全部通过**，覆盖 T1–T15 业务主线、五角色权限边界，
  以及 1366×768 / 1920×1080 主要页面无横向溢出。
- 浏览器测试使用独立内存库与独立端口，逐套从初始状态出发，不使用 API 绕过用户操作。
- AI 质量评测报告见 [T2-ai-image-search-quality.md](docs/evaluation/T2-ai-image-search-quality.md)：
  5/5 正向查询命中、4/4 困难负例不误判主 SKU、1/1 分布外探针未可靠匹配。

## 数据与边界

- **真实快照**：120 条货源来自 2026-12-29 的两个 1688 公开 SEO 频道页采集，原始采集页与 SHA-256 保存在 `data/raw/1688/`。
- **图片**：119 张真实商品图已随仓库提交并校验；唯一缺失的货源 `1043822428588` 因源 CDN 404 明确标注「图片未缓存」，不使用替代图。
- **模拟部分**：店铺销量、库存、交期与历史合格率为内部模拟数据；模拟下单、订单拉取、发货与退款到账均为模拟平台动作，不代表真实交易、付款、物流或银行流水。
- **缺失值**：10 条货源缺少可解析起订量、52 条缺少平台年限，界面显示「平台列表未展示」，不推定数字、不用价格补齐。
- **首版无登录**：`X-Demo-Operator` 请求头是演示身份标识，不是安全认证边界；快照导入是独立的本地运维入口。

## 项目结构

```
mabang/
├─ backend/          Spring Boot 后端、数据库迁移与同源托管资源
├─ frontend/         React 工作台、页面与 Playwright 浏览器测试
├─ data/             1688 快照、原始采集证据、图片清单、AI 评测样本
├─ docs/             交付明细、ADR、模型来源与评测报告、README 截图
├─ scripts/          准备 / 启动 / 重置、资产校验、快照导入与 AI 评测脚本
├─ package.json      统一命令入口
└─ README.md
```

## 延伸阅读

- [交付明细与验收记录（T1–T15）](docs/delivery-notes.md)
- [术语表](GLOSSARY.md)
- [架构决策记录（ADR）](docs/adr/)
- [AI 模型来源、许可与缓存重建](docs/ai/model-provenance.md)
- [T2 以图找货质量评测报告](docs/evaluation/T2-ai-image-search-quality.md)

---

<sub>本地演示项目 · 数据与截图仅用于功能演示，不构成真实报价、成交或履约承诺。</sub>
