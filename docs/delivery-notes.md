# mabang — 马帮跨境采供协同工作台

> 本文是 T1–T15 的详细交付说明与验收记录。想先了解项目全貌与启动方式，请回到 [README](../README.md)。

面向跨境电商的采购、收货、入库与结算演示系统。当前交付 **T1：可运行的真实货源目录**、**T2：本地 AI 以图找货**、**T3：供应商比较、选择与内部 SKU 建档**、**T4：店铺断货与补货建议**、**T5：创建采购单与独立数量链**、**T6：模拟下单、订单拉取与预付款**、**T7：模拟供应商分批发货**、**T8：仓库实收与收货边界**、**T9：验收、残次与已验收成本**、**T10：上架可卖与店铺恢复**、**T11：差异退款不补发**、**T12：退款到账与采购单关闭**、**T13：老板总览、下钻与统一时间线**、**T14：真实快照刷新与历史价格保留** 与 **T15：离线演示包装与整线验收**：
可切换老板、采购、仓库、财务、店铺五个演示身份，浏览由 120 条真实 1688 货源形成的 117 个内部 SKU，
查看真实来源链接、采集时间、列表价格口径、起订量与原始采集证据；店铺只读页展示主杯子的真实商品图、
最近 7 个完整日模拟销量、已断货 2 天与可卖库存 0；采购可查看补货建议 100 的完整公式与输入，并覆盖数量
（必填原因、进入审计、不自动生成采购单）；采购还可上传商品照片，由本机 Chinese-CLIP 模型返回 Top-5 内部 SKU 与
Top-5 真实 1688 货源候选及可追溯证据；在“供应商比较”页可比较同一内部 SKU 下的真实 1688 货源（单价、起订量、平台年限、
来源链接与来源数据），查看明确标注的内部模拟交期/历史合格率、缺失值“未提供”、定制证据与可配置权重的确定性推荐排序，
由采购人工确认货源、为同一内部 SKU 绑定多个真实货源，或从真实货源创建新的内部 SKU（完整保留来源字段，不修改原货源）；
采购还可以用已人工确认的真实货源与 T4 补货建议（或覆盖数量及原因）创建采购单：主场景 SKU-0001、货源 `962583634459`、
100 个、单价 ¥13.80、总金额 ¥1,380.00、深圳仓 50 / 义乌仓 50，阶段“待模拟下单”，并同时展示独立数量链
（下单量、平台已付量、供应商声明发货量、在途、仓库实收、验收合格、上架可卖、残次、已取消未发、已结算）。
演示者还可以通过独立的受控运维/演示入口导入另一份符合结构的真实 1688 快照：按平台商品标识幂等新增/更新货源，
把新快照中不存在的货源停用为不可用于新采购但不删除；已有采购单冻结的标题、供应商、来源、数量与单价不因刷新变化；
导入失败整体回滚并返回具体错误；只读「来源与导入」页展示快照版本、导入时间、货源总数与变更摘要。
采购还可在采购单详情执行“模拟下单”：生成一条待拉取的 1688 模拟平台订单（不生成预付款）；再执行“订单拉取”：
系统在同一事务内把模拟平台订单视为已支付并只生成一笔预付款（主场景 ¥1,380.00，平台已付数量 100，阶段“待发货”）。
重复模拟下单被 409 拒绝，重复订单拉取幂等且不产生第二笔预付款；财务角色可在详情与“财务对账”页只读查看预付款及金额，
但不能执行模拟下单或订单拉取。界面、接口与审计均明确标注“模拟”，不代表真实交易或真实付款。
已支付采购单可由采购按采购行创建模拟供应商发货批次并指定一个已分配仓库（主场景深圳仓 48 / 义乌仓 47，累计声明发货 95、在途 95、未发 5），
每批带模拟物流单号与“模拟”标识；各仓累计声明发货量不得超过仓配分配量，也不得超过采购行未发余量；发货只产生声明发货与在途，
不增加库存、已验收成本或预付款，不自动生成未发差异。仓库操作人可在“仓库作业”页显式切换深圳仓 / 义乌仓上下文，每个上下文只看到发往本仓的待收货批次；
主场景深圳仓实收 48、义乌仓实收 47 后，供应商声明发货 95、在途 0、仓库实收 95、未验收 95，验收合格 / 可卖 / 残次 / 已验收成本仍为 0，预付款仍 ¥1,380.00，店铺仍断货；
允许在批次剩余量内分批实收，超批次或超采购行可收余量被拒绝且不产生库存、成本、预付款或退款。仓库还可在实收未验收数量内分批录入验收：
主场景深圳仓验收 48 个为 46 个合格 + 2 个残次（自动生成待处理到货破损差异 2 个）、义乌仓验收 47 个全部合格；
验收合格进入对应仓库“验收合格待上架”库存桶、残次进入“残次品”库存桶并写不可变库存流水；未验收数量不进入任何验收库存或可卖库存。
最终仓库实收 95、验收合格 93、待上架 93、残次 2、上架可卖仍 0；已验收成本只按 93 × ¥13.80 = ¥1,283.40 确认，预付款仍 ¥1,380.00，
主场景两仓上架 46/47 后店铺可卖 93；未发 5 与破损 2 处理为「退款、不补发」形成供应商待退 7 × ¥13.80 = ¥96.60；
财务确认 ¥96.60 退款到账后，全部关闭条件（可收余量 0、未发取消、实收全部验收、合格全部上架、无待处理差异、待退全部到账）满足，
  采购单自动关闭，关闭后所有写入返回 409 并保持终态；店铺仍只读、在售、可卖 93。
  T13 进一步提供**老板总览**（`/overview`）与**统一时间线**（`/timeline`）：总览从真实业务事实派生缺货/店铺状态、在途、
  待处理差异、供应商待退/待退款、七阶段采购单摘要与时间线摘要，并随主线进展实时变化；每个摘要都可下钻到 SKU、采购单、
  差异、批次、店铺或时间线。采购单详情内与全局时间线读取同一张只追加审计事件表，覆盖以图找货及候选来源、货源确认、
  采购单创建、模拟下单、订单拉取与预付款、两批发货/实收/验收/上架、店铺恢复、差异创建/处理、供应商待退、退款到账与
  采购单关闭；每个事件展示操作人、角色、时间、对象、关键数量、金额依据与来源，五个角色只读看到同一组事实。
  T15 提供可重复的一键准备/启动（`npm run demo`）、离线启动（`npm run demo:offline` / `npm run start:prepared`）、重置后立即重复演示（`npm run demo:reset`）
  与启动/重置自动验收（`npm run verify:demo`）；真实图片、模型与依赖均有清单/哈希校验，缺失时明确报错；
  新增一条从初始断货走到采购单关闭的完整 Playwright 主线、5,000 个合成容量 SKU 的分页/检索验证，以及 1366×768 / 1920×1080 主要页面无横向溢出验证。
  本 ticket 不制作演示视频（旁白/字幕/剪辑留待后续）。

术语以 [GLOSSARY.md](../GLOSSARY.md) 为准，数据与 AI 边界见 [docs/adr](adr/)。

## 技术栈

- 后端：Java 21、Spring Boot 3.3、Maven 3.9、JDBC、Flyway 版本化 SQL 迁移、H2（演示用文件库 / 测试用内存库）
- 本地 AI：Chinese-CLIP ViT-B/16 量化 ONNX + ONNX Runtime Java `1.20.0` CPU（权重不入库；TwelveMonkeys ImageIO 支持 WebP/JPEG 解码）
- 前端：React 18、TypeScript、Vite 5、Ant Design 5、React Router
- 测试：JUnit 5 + `TestRestTemplate`（真实 Spring 上下文、同一套迁移、内存 H2）；Playwright（构建后前端由后端同源托管）
- 最终由 Java 后端单端口、同源提供 API、前端页面与本地商品图

## 快速开始（干净环境，一条命令）

要求：Java 21、Maven 3.9+、Node.js 20+ 与 npm（本机为 Node 24）。浏览器测试默认使用本机已安装的 Chrome。
演示与测试不要求任何外部 API 密钥。从干净 clone 联网执行：

```bash
npm run demo
```

该命令按顺序完成：校验 Node/Java/Maven 版本 → 按 `frontend/package-lock.json` 安装前端依赖（已有依赖与锁文件一致则跳过）→
前端类型检查与构建 → Maven 打包后端（把构建后的前端、真实快照、原始采集证据与 119 张本地商品图打进同一个 jar）→
准备/校验本地 AI 模型（已有缓存幂等复用，缺失时首次从固定 Hugging Face revision 下载并逐个校验大小与 SHA-256）→
校验真实快照、图片清单、依赖清单与模型文件 → 启动 `java -jar backend/target/mabang-backend.jar`
（Flyway 自动迁移并导入演示种子）。打开 <http://localhost:8080>。

### 离线运行与重置

首次准备完成后（依赖、jar、模型缓存与商品图均已校验）可以断网、不设置任何外部 API 密钥运行：

```bash
npm run start:prepared   # 仅校验 jar、图片清单与模型并直接启动；不下载、不重新构建（演示日推荐）
npm run demo:offline     # 完全离线重建前端/后端并校验后启动（Maven 使用 -o，要求本地仓库已缓存依赖）
```

- `npm run demo` 幂等：已有依赖/模型直接复用；缺失、大小不符或 SHA-256 不符时明确失败并给出修复命令。
  模型默认缓存为 `./models/chinese-clip-vit-base-patch16`；可用 `MABANG_AI_MODEL_DIR` 指向已校验缓存目录，
  `demo`/`demo:offline` 会校验该目录，不会在本机其他未说明路径偷偷找缓存。
- 真实商品图 119 张已随仓库提交，`data/images/1688-manifest.json` 逐个记录字节数与 SHA-256；唯一缺失的
  `1043822428588` 是源 CDN 404，接口/页面明确标注“图片未缓存 / 未使用替代图”。`npm run verify:assets`
  可单独核对快照、原始采集页、图片清单、依赖清单与模型；`npm run prepare:images` 仅在需要联网重下图片时使用。
- 模型缺失或校验失败时，目录与页面仍可用，但 `/api/ai/*` 明确返回 `AI_MODEL_UNAVAILABLE` /
  `AI_MODEL_INTEGRITY_FAILED`，不会返回假候选或静默退回确定性替身。模型来源、许可证、固定文件哈希与缓存重建见
  [docs/ai/model-provenance.md](ai/model-provenance.md)。
- 重置演示数据（恢复同一初始种子并可立即重复演示）：**先停止后端**，执行 `npm run demo:reset`。
  它会删除默认演示库（或 `MABANG_DB_FILE` 指向的库），由 Flyway 重新迁移/导入种子后启动，不联网、不重新构建、
  不重新下载模型。等价分步：`npm run reset:demo` 只删除演示库，再执行 `npm run start:prepared` 或 `npm run demo:offline`。
  `reset:demo` 同样遵循 `MABANG_DB_FILE`；文件被占用时会明确提示先停止后端。
- 启动/重置自动验收：`npm run verify:demo` 使用已打包 jar 与临时文件型 H2（不触碰 `data/` 演示库）验证
  “启动 → 页面可访问 → 初始断货 2 天 / 可卖 0 → 写入一次覆盖 → 重置 → 再次启动回到同一初始状态”。

手动分步（仅排查用；`npm run demo` 已等价完成）：

```bash
npm --prefix frontend ci
npm --prefix frontend run build
mvn -B -f backend/pom.xml -DskipTests package
npm run prepare:ai-model
java -jar backend/target/mabang-backend.jar
```

开发模式（两个终端；前端 Vite 将 /api 与 /images 代理到 8080）：

```bash
npm run dev:backend     # mvn -f backend/pom.xml spring-boot:run，工作目录为仓库根
npm run dev:frontend    # http://localhost:5173
```

### 数据库、迁移与重置

- 演示库为本地文件型 H2：`data/mabang-demo.mv.db`（相对启动时工作目录；用 jar 从仓库根启动即落在仓库 `data/` 下）。
  可用环境变量 `MABANG_DB_FILE` 覆盖路径，`SERVER_PORT` 覆盖端口（默认 8080）。
- 启动时 Flyway 自动执行 `backend/src/main/resources/db/migration/`：
  - `V1__schema.sql`：目录、供应商、快照/来源证据、操作人、审计基础表
  - `V2__demo_operators.sql`：五个固定演示操作人
  - `V3__seed_catalog.sql`：由真实快照生成的 120 条货源、117 个内部 SKU、117 个供应商与绑定关系
  - `V101__ai_image_search.sql`（T2）：本地 AI 嵌入索引缓存表（`ai_index_state`、`ai_offer_embeddings`）；不写业务表
  - `V121__t4_store_replenishment_schema.sql`：仓库、库存余额/不可变流水、模拟店铺、模拟销量、补货策略/覆盖与店铺库存恢复事件表
  - `V122__t4_store_replenishment_seed.sql`：两仓、主 SKU 模拟销量与初始可卖 0、内部模拟交期 7 天/覆盖 13 天，以及其余 116 个 SKU 的确定性背景库存
  - `V141__t3_sourcing_schema_and_seed.sql`（T3）：`offer_internal_metrics` 内部模拟交期/历史合格率（全部 120 条真实货源，明确标识 `INTERNAL_SIMULATION`）、`sku_source_confirmations` 采购人工确认历史，以及 `internal_skus.created_from_offer_id`（仅 T3 从货源新建的 SKU 记录来源，用于防止同一货源重复建档）；不新增任何采购单、库存、财务表或数据
  - `V161__t5_purchase_orders_schema.sql`（T5）：`purchase_orders`、`purchase_order_lines`（冻结货源标识/标题/供应商/单价/来源快照与 T4 补货快照）、`purchase_order_allocations`（采购行 × 仓库分配）与采购单编号序列；只新增采购单相关表，不创建平台订单、预付款、发货、收货、验收、上架、差异、退款或财务表
  - `V181__t6_simulated_platform_order_prepayment.sql`（T6）：1688 模拟平台订单表 `platform_orders`（一张采购单最多一个平台订单；状态 `PENDING_PULL` 待拉取 / `PAID` 订单拉取后视为已支付）与预付款表 `prepayments`（一张采购单/一个平台订单最多一笔唯一预付款）；只新增模拟平台订单与预付款事实，不创建发货、收货、验收、上架、差异、退款或关闭表
  - `V201__t7_supplier_shipment_batches.sql`（T7）：发货批次表 `shipment_batches`（采购行 × 目的仓、供应商声明发货量、状态 `DECLARED`、模拟物流承运商/模拟物流单号、操作人与审计事件）；只新增模拟发货声明事实，不创建收货、验收、上架、差异、退款或关闭表
  - `V221__t8_warehouse_receipts.sql`（T8）：仓库实收表 `goods_receipts`（发货批次 × 目的仓、本次实收数量、状态 `RECEIVED_NOT_ACCEPTED`、操作人与审计事件）；只新增仓库点收事实，只记录已实收未验收，不写库存余额/流水、验收、上架、差异、退款或关闭表
  - `V241__t9_warehouse_acceptances.sql`（T9）：验收事实表 `goods_acceptances`（批次 × 仓库、本次验收合格量/残次品量、状态 `ACCEPTED`、操作人与审计事件）与差异事项表 `discrepancy_items`（T9 只写入验收残次自动生成的 `DAMAGED`/`PENDING` 记录）；复用 T4 的 `inventory_balances` / `inventory_movements`（只写 `PENDING_LISTING` 与 `DEFECTIVE` 桶，不写 `SELLABLE`），不创建上架、退款或关闭表
  - `V261__t10_listing_and_store_recovery.sql`（T10）：上架事实表 `goods_listings` 与店铺恢复事件幂等唯一约束；上架只复用 T4 的库存余额/流水，在同一仓库把 `PENDING_LISTING` 转为 `SELLABLE`
  - `V281__t11_short_and_damaged_refund_no_replacement.sql`（T11）：为差异事项增加处理状态/处理人/时间/`REFUND_NO_REPLACEMENT`/退款金额（T11 只处理差异，不创建退款到账表）
  - `V301__t12_refund_arrival_and_purchase_order_close.sql`（T12）：`supplier_refund_arrivals` 退款到账事实与采购单关闭终态字段/约束
  - `V341__t14_snapshot_imports.sql`（T14）：`snapshot_imports` 导入记录（含 V3 基线种子导入记录：120 条真实货源）与 `offers.image_cache_stale` 图片缓存失效标记；不改写既有采购单、库存、财务表、基线快照或原始采集证据
- `V381__t14_snapshot_import_semantic_hash.sql`（code review 修复；使用本修复分支独占的 `V381`–`V399` 范围中的 `V381`）：为 `snapshot_imports` 增加可空 `semantic_sha256` 规范化语义哈希，支持旧版本快照在更高版本更新货源后仍幂等重放；仅新增列，不改写任何业务表或既有迁移
- T15 本身不需要 Schema 变化，未使用 `V361`–`V379` 版本范围；只新增离线准备/校验/重置脚本、浏览器主线与文档，不改既有迁移（code review 修复所需的 `V381` 见上）
- 迁移只应用一次；再次启动同一数据库不会重复播种。删除数据库文件后重启会得到完全相同的数据（种子固定编码与排序）。
- 重置演示数据：**先停止后端**，执行 `npm run demo:reset`（删除演示库、重新迁移/种子并启动；见“离线运行与重置”）。
  也可分步执行 `npm run reset:demo` 与 `npm run start:prepared`。
- 测试与浏览器端到端使用独立的内存 H2（`application-test.yml` / `application-e2e.yml`），不会触碰本地演示库。

## T1 交付内容

- 五个固定演示操作人：王老板（OWNER）、林采购（PURCHASER）、吴仓管（WAREHOUSE）、周财务（FINANCE）、苏店长（STORE）。
  前端切换即切换操作人标识（`X-Demo-Operator` 请求头）；角色由服务端按操作人查库得出，客户端声明角色的请求头会被忽略。
- 老板与店铺为**只读角色**：服务端对任何非 GET/HEAD/OPTIONS 的 `/api/**` 请求在路由前返回 403，并把这次被拒绝的写操作写入审计事件。
- 目录：`GET /api/catalog/skus`（关键词、内部归类、来源频道筛选 + 服务端分页）、
  `GET /api/catalog/skus/{skuCode}`（SKU 详情与全部关联货源）、
  `GET /api/catalog/offers`（120 条货源分页筛选）、`GET /api/catalog/offers/{offerId}`（货源详情与采集证据）、
  `GET /api/catalog/summary`（口径统计、分面、快照与来源证据、数据来源图例）。
- 统一错误契约：未知资源 404、非法参数/字段 422、权限 403、非法业务状态 409、内部错误 500；均返回可识别错误代码与中文说明。
- 审计基础：`GET /api/audit-events`（分页、按时间倒序）与只读角色写拒绝事件记录。
- 前端页面：商品与货源目录（概览、筛选、分页、来源证据）、内部 SKU 详情、1688 货源详情、审计事件；
  1366×768 与 1920×1080 可用的运营指挥台视觉基线。
- 健康状态：`GET /api/health`（公开）返回服务名、版本与 Asia/Shanghai 时间。

## T4 交付内容

- 店铺只读页 `/store` 与 `GET /api/store/overview`：主杯子 `SKU-0001` 的真实商品图（主货源 `962583634459`，本地缓存）、
  最近 7 个完整日模拟销量（前 5 天每天 7 个、最近 2 天 0 个，合计 35、日均 5.00，不排除断货日）、已断货 2 天与可卖库存 0。
  销量与库存明确标记为内部模拟数据；店铺不提供下单、付款、占用库存、拣货或发运按钮。
- 采购补货建议页 `/replenishment` 与 `GET /api/replenishment/suggestions`、`GET /api/replenishment/suggestions/{skuCode}`：
  主 SKU 建议 100，展示日均销量、内部模拟交期 7 天、覆盖 13 天、可卖库存 0、已采购未验收入库 0、目标库存 100，
  以及公式 `max(0, ceil(日均销量 ×（交期天数 + 覆盖天数）− 可卖库存 − 已采购未验收入库数量))` 与展开计算。
- `POST /api/replenishment/suggestions/{skuCode}/override`（仅采购）：请求 `{"quantity": 正整数, "reason": "非空原因"}`。
  原建议、新数量、原因、公式输入进入审计事件 `REPLENISHMENT_OVERRIDE`；只保存覆盖决策，
  不修改销量、库存或既有采购单，不自动生成采购单。最新覆盖作为生效数量展示，旧覆盖审计保留。
  错误可区分：越权 403 `PERMISSION_DENIED`（权限，写审计）；数量/原因输入错误 422
  `INVALID_REPLENISHMENT_QUANTITY` / `REASON_REQUIRED`（输入）；未知 SKU 404；
  已知但未纳入补货告警的 SKU 409 `REPLENISHMENT_NOT_MONITORED`（业务状态）。
- “最近 7 个完整日”按 `Asia/Shanghai` 当日动态解析（种子保存 `day_offset` 1–7，不落库会过期的日期）；
  `mabang.clock.fixed-date`（或环境变量 `MABANG_DEMO_FIXED_DATE`）可固定演示日期。销量窗口不排除断货日。
- 只有主 SKU 配置了补货策略并进入当前告警与店铺页；其余 116 个内部 SKU 在两个仓库各有确定性内部模拟背景库存，
  仅作为种子背景数据，不进入当前补货告警与店铺页。
- 下游约定：T4 迁移创建 `warehouses`、`inventory_balances`（桶 `PENDING_LISTING` / `SELLABLE` / `DEFECTIVE`）、
  `inventory_movements`、`store_events` 等表；T8–T10 已在同一 Schema 上扩展收货、验收、上架动作，T11/T12 复用差异与财务表。
  `store_events` 的 `INVENTORY_RECOVERED` 由 T10 上架流程写入，店铺接口读取并在 `recoveryEvents` 展示（已包含）。
  `incomingNotAccepted` 由服务端真实计算：未关闭采购单中尚未验收合格、且未被残次或取消扣除的已采购预期入库数量；
  T9 起按采购行扣除验收合格与残次品数量（T11 接入取消事实后继续扣除已取消未发），仍不接受客户端提交。

## T2 交付内容

- 本地模型以图找货：`POST /api/ai/image-search`（multipart 字段 `image`），只允许**采购**角色；`GET /api/ai/status` 供任意已登录演示身份查看模型/索引状态。
  返回最多 Top-5 内部 SKU 与 Top-5 真实 1688 货源候选：余弦相似分、最佳命中货源/成员货源分数、pHash（pHash-DCT64）与 Hamming 距离/近重复标记、
  真实标题、来源链接、本地图片、列表展示价、起订量（缺失时显示“平台列表未展示”）、供应商、频道、采集证据与逐字段 `dataSource` 标识。
- 可靠性：余弦相似分 ≥ 阈值（默认 `0.90`，可配置）才标记“已可靠匹配”；低于阈值标记“未可靠匹配”，全部低于阈值时整体状态为 `NO_RELIABLE_MATCH`，
  仍返回原始候选供人工核对，不强行给出确定 SKU。pHash 仅作近重复辅助证据，不替代阈值。
- 检索只提供 AI 候选与证据：不自动创建内部 SKU、采购单，不写库存或财务；上传与检索入口没有自动确认按钮。
  未可靠匹配时，T3 在候选卡片提供“从此真实货源创建新的内部 SKU”的人工入口（需采购明确点击并确认），仍不由 AI 自动完成。
  成功检索追加 `AI_IMAGE_SEARCH` 审计事件（查询图 SHA-256、模型/阈值、Top 候选摘要、耗时、来源 `AI_SUGGESTION`）；越权尝试记录 `PERMISSION_DENIED_ACTION`。
- 模型与索引：默认 `mabang.ai.provider=chinese-clip`（权重不在仓库）；启动时按固定清单校验 9 个模型文件的大小与 SHA-256，
  **准备/启动流程完成时**由 `AiIndexWarmup` 顺序推理 119 张已缓存真实货源图并写入 H2 索引缓存（目标机约 12 秒；`mabang.ai.warm-index-on-startup` 默认 `true`，可用 `MABANG_AI_WARM_INDEX_ON_STARTUP` 覆盖），
  因此第一个用户以图找货之前索引已经 warm（`index.cacheHit=true`），不再在首次查询时懒建索引，预热后单次查询约 0.3 秒；离线运行只读 jar 内本地图片与本地模型。
  确定性测试/浏览器测试 profile 显式关闭启动预热（`warm-index-on-startup=false`），保留首次检索按需构建的兼容行为，不无谓拖慢测试。第 120 张 `1043822428588` 源 CDN 404，
  明确列入 `skippedOffers`，不使用替代图；索引/图片/模型指纹变化时在内存中算好后原子替换旧索引。
- 上传防护：仅按内容识别 JPEG/PNG/WebP；上限 10 MB；解码前检查声明尺寸（单边 ≤8192、总像素 ≤24,000,000）。
  空文件、非法/损坏图片、不支持格式、过大图片、模型缺失/校验失败均有清晰错误代码与中文说明，不返回假候选。
- 前端：新增“AI 以图找货”页面（拖拽或选择图片、上传/识别状态、Top-5 SKU 与货源候选卡片、pHash/来源/数据来源标签、未可靠匹配提示、
  角色无权限说明、人工确认边界提示、候选不足时浏览目录入口），1366×768 与 1920×1080 可用。
- 测试与质量：业务 API/浏览器使用显式确定性 AI 替身（`MABANG_AI_PROVIDER=deterministic`，固定向量，仅测试）；真实模型质量单独通过同一 HTTP 检索接口运行
`scripts/ai-quality-eval.mjs` 并产出 [docs/evaluation/T2-ai-image-search-quality.md](evaluation/T2-ai-image-search-quality.md)。
  任何失败路径（服务不可用、provider 非真实模型、模型缺失/校验失败、正向/Top-K/负例/OOD 门槛不满足等）都会覆盖为明确 FAIL 报告并退出非零；
  分布外探针至少 1 个（不再允许 OOD 为空真空 PASS），并校验首个查询 `index.cacheHit=true` 证明准备阶段已预热。
  困难负例按 lead 裁定执行：目录内真实相近杯子被正确识别为自身 SKU 是允许的；不得误判为主内部 SKU、不得自动确认，也不把自身正确匹配压成“未可靠匹配”。
  回归测试：`npm run test:scripts`（假 HTTP 服务覆盖上述失败路径与 PASS 路径）；真实模型预热验证：`npm run verify:ai-index`。

## T3 交付内容

- **供应商比较**（`/sourcing`，`GET /api/sourcing/skus/{skuCode}/comparison`）：同一内部 SKU 下全部已绑定真实 1688 货源（主 SKU 为 4 个杯子货源）的单价、起订量、平台年限、来源链接、供应商、快照/原始页/SHA-256 与来源频道；缺失字段显示“未提供”（并保留 `平台列表未展示` 原始口径），不推定、不用其他字段补齐。`quantity` 可选（1–1,000,000），提供后评估起订量是否满足；未提供时标记“未指定（未评估）”，缺失起订量永远不能视为满足。
- **定制证据**：只依据真实 1688 标题是否明确包含“定制”。主 SKU 只有 `962583634459` 为“标题明确含‘定制’”，`1055156460227`、`1080236710938`、`1091495901844` 一律显示“未证实”，不推断为支持定制，也不视为满足定制要求。
- **内部模拟指标**：`offer_internal_metrics` 为交期与历史合格率（主 SKU 四货源分别为 7 天/98.00%、11 天/95.00%、9 天/90.00%、13 天/92.00%，样本量 50/30/24/28），在接口 `internalMetrics.dataSource=INTERNAL_SIMULATION` 与页面“内部模拟数据”标签中与真实快照字段分开标识。
- **确定性、可解释的推荐排序**：因子为单价（真实快照，越低越好）、交期（内部模拟，越短越好）、历史合格率（内部模拟，越高越好）、平台年限（真实快照，越长越好）。主场景默认权重为单价 40 / 交期 25 / 质量 25 / 平台年限 10；可通过 `mabang.sourcing.weights.*`（或环境变量 `MABANG_SOURCING_WEIGHT_*`）配置默认值，也可用比较接口查询参数 `weightPrice`、`weightLeadTime`、`weightQuality`、`weightPlatformYears` 做请求级覆盖（每项 0–100，总和大于 0，否则 422 `INVALID_RECOMMENDATION_WEIGHTS`）。默认权重下主货源 `962583634459` 得分 95.73 排第 1；权重只影响建议排序，不改变真实快照字段。
- **缺失值不按 0 分补值**：缺失因子不参与评分并显示 `score=null`，权重在其余可用因子间重新分配；响应返回逐因子公式/解释/权重/归一化权重/贡献、逐项推荐理由（每个理由带 dataSource）与数据完整度（单价、起订量、平台年限、交期、历史合格率 5 个字段；例如 `1080236710938` 缺平台年限时完整度 80.00%）。排序按综合分降序、完整度降序、货源 ID 升序稳定确定；评分规则为确定性规则，不是在线模型学习。
- **绝不自动选中**：比较/推荐接口只读（不写审计，不创建任何业务记录）；响应 `recommendation.autoSelected=false`，初始 `confirmedSource=null`。页面明确显示“系统优先推荐主货源，但绝不自动选中”，不预选、不自动确认。
- **采购人工确认**（`POST /api/sourcing/skus/{skuCode}/confirm`，`{"offerId":"..."}`）：仅采购可写；货源必须已绑定到该 SKU；记录人工确认历史（最新一条生效）并写审计 `SOURCE_CONFIRMED`（对象 `INTERNAL_SKU`、来源 `PURCHASER_DECISION`，含所选与系统推荐对照、操作人/角色、货源标题/链接/价格/起订量/供应商）；重复确认同一货源返回 409 `SOURCE_ALREADY_CONFIRMED`，可确认其他已绑定货源改选，历史审计保留。确认不创建采购单、不修改库存、预付款、成本或退款。确认记录供后续采购流程引用。
- **多货源绑定**（`POST /api/sourcing/skus/{skuCode}/offers/{offerId}/bind`）：仅采购可写；同一内部 SKU 可绑定多个真实货源（新绑定为非主货源关系）；已绑定到同一 SKU 时返回 409 `DUPLICATE_BINDING`；未知 SKU/货源 404；不可用于新采购的货源 409 `OFFER_INACTIVE_FOR_NEW_PURCHASE`；写审计 `OFFER_BOUND_TO_SKU`。
- **从真实货源创建内部 SKU**（`POST /api/sourcing/skus/from-offer`，body `offerId` 必填、`name`/`category` 可选）：仅采购可写；新 SKU 编码按现有最大 `SKU-xxxx` 递增（初始为 `SKU-0118`），默认名称保留真实货源标题、默认分类“待分类”，并绑定为主货源；原货源的标题、来源链接、图片、价格、起订量（含缺失原文）与供应商完整保留，不修改原货源；写审计 `INTERNAL_SKU_CREATED_FROM_OFFER`。同一真实货源经本流程只能建档一次（重复 409 `OFFER_ALREADY_HAS_INTERNAL_SKU`，并返回已建 SKU 编码）；仍可通过绑定接口把该货源关联到其他内部 SKU。非法 offerId/名称/分类分别返回 422 `INVALID_OFFER_ID` / `INVALID_SKU_NAME` / `INVALID_SKU_CATEGORY`。
- **入口与角色**：导航“供应商比较”默认 `SKU-0001`；内部 SKU 详情有“供应商比较与确认货源”入口；1688 货源详情有“从此真实货源创建新的内部 SKU”入口；T2 未可靠匹配的货源候选卡片也提供该人工建档入口（弹窗要求采购明确点击“确认创建内部 SKU”）。老板/店铺只读，仓库/财务对确认、绑定、建档均被服务端 403 拒绝并写审计；`/api/me` 新增所有角色可读的 `SOURCING_VIEW`，采购另有 `SOURCE_CONFIRM`、`OFFER_BIND`、`SKU_CREATE_FROM_OFFER`。
- **边界**：比较、确认、绑定、从货源建档只改目录/货源关系并写审计，均不写采购单、库存、预付款、成本或退款，不触发店铺/补货数据变化。新 SKU 与确认记录可被后续采购流程使用；T3 不提供修改/删除已有绑定、快照刷新或自动选源接口。

## T5 交付内容

- **采购单创建**（`POST /api/purchase-orders`，仅采购）：使用 T3 已人工确认、当前仍绑定且可用于新采购的真实 1688 货源，以及 T4 补货建议（或最新采购覆盖数量与原因）创建采购单。
  请求体为 `{"supplierId"?: "...", "lines": [{"skuCode": "...", "offerId": "...", "quantity": 正整数, "moqMissingAcknowledged"?: boolean, "allocations": [{"warehouseId": "WH-SZ", "quantity": 50}, ...]}]}`。
  采购单只对应一个供应商；所有采购行货源的供应商必须一致；每行 `allocations` 之和必须等于下单数量（仓库来自 T4 种子：`WH-SZ` 深圳仓、`WH-YW` 义乌仓）。
  参数/字段错误 422，未知 SKU/货源/仓库/采购单 404，未人工确认/未绑定/不可采购/列表价缺失 409，非采购 403；错误均带稳定错误码与中文说明。
- **起订量校验**：已知起订量时数量不得低于起订量（如主货源 50 个：49 个返回 422 `QUANTITY_BELOW_MOQ`，说明原因与 `moqQuantity`）；缺失起订量时（如 SKU-0009 货源 `985478552803` 的原始文案“已售100+件”）
  必须显式 `moqMissingAcknowledged: true`（“列表未展示起订量”），否则 422 `MOQ_CONFIRMATION_REQUIRED`；不推定数字、不用价格补齐，也不视为满足。
- **货源与价格冻结**：采购行冻结创建时的 `offerId`、真实标题、供应商（ID 与名称）、单价、MOQ 口径、来源链接、图片与来源快照信息（快照 ID、采集时间、原始页、SHA-256、频道、抽取方式、数据来源）；
  单价只取货源快照列表展示价，客户端提交 `unitPrice`/`price`/`listPrice` 等返回 422 `UNIT_PRICE_NOT_OVERRIDABLE`，提交 `totalAmount`/`lineAmount`/`amount` 等返回 422 `TOTAL_AMOUNT_NOT_OVERRIDABLE`；
  阶段、数量链、补货结果等客户端提交返回 422 `CLIENT_RESULT_NOT_ACCEPTED`。所有金额使用 `BigDecimal` 与十进制两位小数计算：主场景 100 × ¥13.80 = ¥1,380.00；多行按行金额求和。
- **T4 补货联动与覆盖原因**：监控中的内部 SKU 必须使用服务端当前补货生效数量（最新采购覆盖数量，否则为补货建议数量；请求合计不一致返回 422 `REPLENISHMENT_QUANTITY_MISMATCH`），
  创建时将创建时的建议、生效数量、公式输入与最新覆盖（含原因、覆盖 ID、操作人、时间）冻结到采购行 `replenishment` 与 `replenishment_context_json`，并写入审计；
  未监控 SKU 按手工数量创建（`creationQuantitySource=MANUAL`），仍须正整数并满足已知起订量。`incomingNotAccepted` 改为服务端真实计算：
  未关闭采购单中尚未验收合格且未被残次/取消扣除的已采购预期入库数量（T5 按未关闭采购行下单数量合计）。主场景创建 100 后，补货建议从 100 变为 0、输入 `incomingNotAccepted=100`、状态“无需补货”。
- **独立数量链与阶段**：列表与详情 API 及界面展示 `quantityChain`：`orderedQuantity`、`platformPaidQuantity`、`supplierDeclaredShippedQuantity`、`inTransitQuantity`、`warehouseReceivedQuantity`、`acceptedQualifiedQuantity`、`listedSellableQuantity`、`defectiveQuantity`、`cancelledUnshippedQuantity`、`settledQuantity`，未发生为 0；
  阶段 `stage.code=PENDING_SIMULATED_ORDER`、`label=待模拟下单`、`dataSource=SERVER_DERIVED`。主场景创建后下单量 100、其余口径 0；不显示已发货、已实收、已验收或可卖进度。
- **创建边界**：创建采购单的同一事务只写 `purchase_orders`、`purchase_order_lines`、`purchase_order_allocations` 与一条审计事件 `PURCHASE_ORDER_CREATED`（对象 `PURCHASE_ORDER`、ID 为采购单号如 `PO-0001`、来源 `PURCHASER_DECISION`，包含冻结单价/金额、数量、仓库分配、来源快照、补货覆盖原因与 `doesNotWrite` 边界）；
  不创建 1688 平台订单、预付款、库存、验收、发货、收货、上架、差异或财务记录，店铺仍断货、可卖库存仍为 0。老板/店铺由授权守卫 403 并写 `PERMISSION_DENIED_WRITE`；仓库/财务由服务端角色校验 403 并写 `PERMISSION_DENIED_ACTION`；采购单列表/详情/创建选项所有角色可读。
- **前端**：主导航新增“采购单”；列表页 `/purchase-orders` 展示采购单号、供应商、采购行/SKU、下单量、总金额、阶段“待模拟下单”、独立数量链摘要与创建入口（非采购禁用并说明原因）；
  创建页 `/purchase-orders/new` 默认主场景 SKU-0001 + 货源 `962583634459` + 数量 100（T4 服务端建议）+ 深圳仓 50 / 义乌仓 50，展示冻结单价 ¥13.80（无可编辑价格输入）、来源快照、起订量与缺失起订量显式确认、监控 SKU 的补货建议/覆盖原因（调整数量需先在 T4 补货建议页覆盖并填写原因）、同供应商多采购行与仓库分配合计提示；
  详情页 `/purchase-orders/{id}` 展示采购单摘要、采购单与采购行两级独立数量链、补货建议与覆盖依据、冻结货源的采购行、仓库分配与来源快照信息。1366×768 与 1920×1080 可用。

## T14 交付内容

- **独立运维/演示导入入口**：`POST /ops/snapshots/import`（位于 `/api` 之外，只接受受控 `X-Ops-Token`，默认 `local-demo-ops-token`，可用 `MABANG_OPS_TOKEN` 覆盖）。
  由 `scripts/import-1688-snapshot.mjs`（`npm run import:snapshot -- <snapshot.json> [--base-url ...]`）提交本地快照文件；
  不新增第六个业务角色、不写 `demo_operators`，不进入任何业务角色权限或导航动作；不进行真实 1688 抓取、登录或绕过验证码。
  审计事件 `SNAPSHOT_IMPORTED` / `SNAPSHOT_IMPORT_REPLAYED` 使用 `source=DEMO_OPERATIONS`、`operator.role=DEMO_OPS`（演示运维，非业务角色），记录来源、内容 SHA-256、变更计数与“不写采购单/库存/财务”的边界；被拒绝的导入尝试记 `OPS_IMPORT_DENIED`。
  **lead 裁定（显式运维例外）**：主规格“所有写操作携带当前演示操作人”的业务角色规则对 T14 快照导入是显式例外——导入由独立、可配置的本地演示 `X-Ops-Token` 保护，不以五个业务操作人身份写入，写 `DEMO_OPS` 审计，不暴露为业务角色或业务动作；这是 ticket #15 明确要求的“不新增第六个业务角色”。
- **快照结构校验**：提交体必须是符合约定的 JSON（`snapshotId`、`platform=1688`、`sourceKind`、`capturedAt`、`offerCount`、`sourceSummaries`、`caveats`、`offers`）。
  逐条校验平台商品标识（数字且快照内唯一）、标题、与 offerId 一致的 1688 来源链接、图片 URL、CNY 列表价（最多两位小数）、起订量原文/数值、供应商（名称、可选平台年限）、服务标签、频道关键词/1688 频道 URL、采集时间/原始页文件/SHA-256/抽取方式；来源元数据校验 `file`、`sha256`、频道关键词/URL、采集时间与卡片计数。
  坏 JSON 返回 422 `INVALID_SNAPSHOT_JSON`；字段/来源/商品标识校验失败返回 422 `INVALID_SNAPSHOT`（`details.errors` 列出具体字段与中文原因）；过大文件 422 `SNAPSHOT_TOO_LARGE`；令牌缺失/错误 403 `OPS_TOKEN_REQUIRED` / `OPS_TOKEN_INVALID`（`PERMISSION`）；同版本不同内容 409 `SNAPSHOT_VERSION_CONFLICT`（`BUSINESS_STATE`）。
  校验在任何写入之前完成，写入在单个事务内；失败整体回滚，不留下新货源、快照行或导入记录。
- **按平台商品标识幂等生效**：同一 `snapshotId` + 相同文件内容（换行统一为 LF 并去首尾空白后的 SHA-256），或仅 JSON 排版/字段顺序不同但语义与已导入版本一致时，重复提交返回既有导入记录（`status=IDEMPOTENT_REPLAY`、`idempotentReplay=true`、`changed=false`），不新增记录、不重复变更；同版本不同业务内容 409，快照版本不可覆盖，需要新 `snapshotId`。
  `V381__t14_snapshot_import_semantic_hash.sql` 为 `snapshot_imports` 增加 `semantic_sha256`（规范化语义哈希）：即使后续更高版本已把 `offers.snapshot_id` 更新到新版本，再次提交语义等价（仅 JSON 字段顺序/排版变化）的旧版本仍幂等返回其原导入记录，而不是误报 409；旧版本重放不会污染当前目录，也不会改写历史采购单冻结值。
  新快照内新增货源插入并置为可用于新采购；已存在货源按 offerId 更新快照字段（标题、价格、供应商、起订量、来源、频道、服务标签、采集证据），并刷新 `snapshot_id`；新快照中不存在的在售货源仅 `active_for_new_purchase=false`（只停用，不删除货源、绑定、确认记录、来源证据或历史引用）。
  `T3` 绑定/确认与 `T5` 采购单创建选项继续复用既有检查：停用货源显示不可用原因，创建采购单返回 409 `OFFER_INACTIVE_FOR_NEW_PURCHASE`；重新出现在后续快照中的货源恢复为可用于新采购（计入更新）。
- **历史采购单冻结值不变**：导入只写 `offers`/`suppliers`（新供应商）/`snapshots`/`snapshot_sources`/`snapshot_imports` 以及 AI 索引缓存清理，绝不更新 `purchase_orders`、`purchase_order_lines`、`purchase_order_allocations`、库存或财务表。
  采购单行的 `offerId`、标题、供应商（ID/名称）、单价/金额、数量、仓库分配与来源快照（snapshotId、采集时间、原始页、SHA-256 等）保持创建时冻结值；即使货源价格变化或被停用，历史采购单详情不变。新采购单使用刷新后的快照价格/标题/供应商/来源（复用 T5 创建规则）。
- **基线兼容与图片/AI 规则**：V3 的 120 条真实快照、原始采集页与 SHA-256 继续保留为基线；V341 写入一条基线种子导入记录（`added=120`）。导入新快照后目录、当前快照与来源证据切换为新版本，未更新/已停用货源仍保留各自原快照来源证据。
  新增货源若本地无图片（不下载、不访问网络）接口 `imageCached=false`，页面按“图片未缓存/未使用替代图”标识；刷新后 `imageUrl` 变化的已有货源标记 `image_cache_stale`，旧本地图不再冒充新图，同样显示未缓存/不可用。
  任一导入产生新增/更新/停用变更时删除 T2 的 `ai_index_state`，`GET /api/ai/status` 变为 `NOT_BUILT`，下次启动预热或首次检索按当前货源集合与本地可用图片重建；未缓存与图片失效货源在 `skippedOffers` 中分别以 `IMAGE_NOT_CACHED` / `IMAGE_CACHE_STALE` 明确跳过，不使用替代图。
- **只读来源/导入记录页**：`GET /api/catalog/snapshot-imports`（五个演示角色均可只读）与前端 `/sources`「来源与导入」展示当前快照版本、采集时间、来源证据、导入记录（快照版本、导入时间、导入身份、来源、快照内/导入后货源总数、新增/更新/停用/未变计数与逐条变更明细）。页面没有导入/上传/修改动作，也不暴露运维令牌或导入入口。
- **CLI**：`node scripts/import-1688-snapshot.mjs <snapshot.json> [--base-url http://127.0.0.1:8080]`（或 `npm run import:snapshot -- <snapshot.json>`）。
  仅访问本地服务的 `/ops/snapshots/import`；令牌取 `MABANG_OPS_TOKEN`（默认 `local-demo-ops-token`），来源通过 `X-Ops-Source` 记录；失败时以非零退出码输出服务端错误码/说明/明细。
- **测试**：`SnapshotImportApiTest`（独立内存库：令牌/坏文件/字段缺失/重复标识/坏来源/链接与标识不一致/混合有效与无效整体拒绝/基线幂等重放/新增更新停用/图片未缓存与失效/只读导入记录/版本冲突/运维审计/AI 索引失效与重建，跳过列表明确标识）；`SnapshotImportPurchaseHistoryApiTest`（独立内存库：主货源价格/标题/供应商刷新后旧采购单详情完整不变、停用货源与新采购单 409、新采购单使用新价格、再次导入停用主货源后两张历史采购单仍冻结；另覆盖 A→B→重放 A（仅 JSON 字段顺序/排版变化）仍幂等返回 A 原导入记录、同 snapshotId 不同业务内容仍 409、当前目录保持 B 值且历史采购单冻结值不变；仅通过 HTTP 与运维入口断言）。
  Playwright：`frontend/e2e/source-imports.spec.ts`（主套件，基线只读记录/无导入动作/角色只读/无横向溢出）与独立 `frontend/e2e-t14/snapshot-import.spec.ts`（端口 18114，独立 JVM/内存库：运维入口真实导入 + 幂等重放 + 坏快照拒绝后，只读页展示新快照版本/导入时间/货源总数/变更摘要，展开记录可见新增/更新/停用明细，目录页显示停用标识与更新后的货源值）。

## T6 交付内容

- **模拟下单**（`POST /api/purchase-orders/{purchaseOrderId}/simulate-order`，仅采购）：为已创建采购单生成一条待拉取的 1688 模拟平台订单
  （`platformOrderNo` 形如 `SIM-1688-PO-0001`，状态 `PENDING_PULL`，带 `simulated=true`、`simulationLabel=模拟`、`dataSource=SIMULATED_PLATFORM_ACTION`）；
  金额与数量直接取采购单冻结总额/下单量（主场景 ¥1,380.00 / 100 个）。模拟下单不生成预付款、不视为已支付、平台已付量为 0、不允许发货或收货。
  每张采购单最多一个平台订单；重复模拟下单返回 409 `PLATFORM_ORDER_ALREADY_EXISTS`，不会生成第二条订单或审计。
- **订单拉取**（`POST /api/purchase-orders/{purchaseOrderId}/pull-order`，仅采购）：在同一事务内把模拟平台订单标记为 `PAID`（视为已支付，仅模拟）
  并只生成一笔预付款 `PREPAY-PO-0001`（金额等于平台订单/采购单整单总额，主场景 ¥1,380.00；`paidQuantity=100`；
  `status=RECORDED`、`simulated=true`）；采购单阶段更新为 `PENDING_SHIPMENT`（待发货，备注“付款后等待发货”），数量链 `platformPaidQuantity` 等于下单数量。
  重复/并发订单拉取幂等：返回 200、`idempotent=true` 与原审计 `auditEventId`，不生成第二笔预付款、不追加审计；数据库唯一约束与采购单行锁共同防重。
  尚未模拟下单时拉取返回 409 `PLATFORM_ORDER_NOT_PLACED`。
- **状态边界**：详情 API `fulfillmentBoundary` 给出 `orderPulled`、`shipmentAllowed`、`receiptAllowed`、`reason`、`note`：
  仅完成订单拉取（视为已支付）后才 `shipmentAllowed=true`（后续发货由 T7 实现）；`receiptAllowed` 在 T6 始终为 false（收货由 T8 实现），
  T8 起按真实状态派生：仅当模拟平台订单已拉取（视为已支付）、采购单未关闭且存在尚未收完且采购行仍有可收余量的发货批次时为 true，
  全部实收完成、未支付或已关闭时为 false。
  未拉取订单不视为已支付，不显示已付数量/预付款，不能发货或收货。
- **权限与错误契约**：只有采购可写模拟下单/订单拉取；老板/店铺由授权守卫 403 `PERMISSION_DENIED` 并写 `PERMISSION_DENIED_WRITE`，
  仓库/财务由服务端角色校验 403 `PERMISSION_DENIED` 并写 `PERMISSION_DENIED_ACTION`（财务仍可只读查看预付款）。
  `/api/me` 为采购新增 `SIMULATE_PLATFORM_ORDER`、`PULL_PLATFORM_ORDER`，所有角色新增 `FINANCE_VIEW`。
  请求体（`Content-Type: application/json`）发送 `{}` 或留空；提交金额/状态等客户端结果字段返回 422 `CLIENT_RESULT_NOT_ACCEPTED`，非 JSON 对象返回 422 `INVALID_REQUEST_BODY`；
  未知采购单返回 404。
- **审计**：模拟下单写 `SIMULATED_PLATFORM_ORDER_PLACED`，订单拉取写 `SIMULATED_PLATFORM_ORDER_PULLED`；对象 `PURCHASE_ORDER`、
  ID 为采购单号，来源 `SIMULATED_PLATFORM_ACTION`（界面标签“模拟平台动作”）。审计记录操作人、角色、时间、平台订单号、金额（两位小数）、数量、
  预付款编号、`simulated=true`、`realTransaction=false`、`realPayment=false` 及“不代表真实交易或真实付款”的摘要。
- **财务只读视图**：`GET /api/finance/purchase-orders`（分页）与 `GET /api/finance/purchase-orders/{purchaseOrderId}`，五个角色均可只读；
  返回采购单、阶段、模拟平台订单、平台已付量、预付款（金额、已付数量、编号、记录时间、记录人、模拟标识）与 `prepaymentStatus`（`RECORDED` / `NOT_RECORDED`）；
  T9 起展示由验收合格量 × 采购行冻结单价派生的已验收成本与成本明细、验收合格/残次/待上架数量；
  T11 起展示供应商待退与差异明细，T12 起展示退款到账/待退余额与关账条件（均已包含）。
  财务在 `POST /api/finance/purchase-orders/{id}/refund-arrival` 确认模拟退款到账（仅 FINANCE）；该只读视图本身没有写入口，财务不能执行模拟下单或订单拉取。
- **前端**：采购单详情新增“模拟 1688 平台订单与预付款”区（模拟下单/订单拉取按钮、角色禁用原因、平台订单号/状态/下单与拉取时间、平台已付量、
  “财务视图 · 预付款”金额与编号、发货/收货状态边界与操作结果/错误提示）；主导航新增“财务对账”页 `/finance`，只读列出预付款与平台已付数量。
  金额与状态全部来自服务端；按钮、表单与错误提示统一使用“模拟”标识。
- **迁移**：`V181__t6_simulated_platform_order_prepayment.sql`（ticket 独占 `V181`–`V199` 范围）；不修改 `V161` 及更早迁移。T6 当时未实现发货/收货/验收/上架/差异/退款/关闭；这些已由 T7–T12 后续交付并包含在本分支。

## T7 交付内容

- **模拟供应商分批发货**（`POST /api/purchase-orders/{purchaseOrderId}/shipments`，仅采购；兼容路径 `/shipment-batches`）：
  请求体为 `{"lineId": 1, "warehouseId": "WH-SZ", "quantity": 48, "logisticsNote"?: "..."}`（`lineNo`、`declaredQuantity`、`destinationWarehouseId` 为兼容别名）。
  仅已完成订单拉取（模拟平台订单视为已支付）且未关闭的采购单可发货；未模拟下单返回 409 `PLATFORM_ORDER_NOT_PLACED`，待拉取返回 409 `ORDER_NOT_PAID`，
  已关闭返回 409 `PURCHASE_ORDER_CLOSED`。每批属于一个采购行并指定一个已分配给该行的目的仓；不存在的仓库返回 422 `UNKNOWN_WAREHOUSE`，
  未分配给该行的仓库返回 422 `WAREHOUSE_NOT_ALLOCATED`，非法数量/字段返回 422 `INVALID_SHIPMENT_QUANTITY` 等 INPUT 错误；
  超过该仓分配量返回 409 `WAREHOUSE_ALLOCATION_EXCEEDED`，超过未发余量返回 409 `UNSHIPPED_QUANTITY_EXCEEDED`，失败请求无副作用。
- **数量规则**：仓配余量 = 该仓分配量 - 该采购行在该仓的累计声明发货量；未发余量 = 下单数量 - 累计声明发货量 - 已取消未发数量（T7 阶段已取消未发恒为 0，T11 接入取消事实后自动生效）。
  主场景：深圳仓 48 + 义乌仓 47 = 供应商声明发货量 95、在途 95、未发余量 5，仓库实收/验收合格/上架可卖仍为 0；阶段从“待发货”变为“履约中”（`PERFORMANCE_IN_PROGRESS`）。
  详情响应新增 `shipmentBatches`、`shipmentSummary`、采购行 `shipmentSummary`/`shipmentBatches`，仓库分配新增 `declaredShippedQuantity` 与 `shippableRemainingQuantity`；
  数量链新增 `unshippedQuantity`（未发余量）。发货只产生供应商声明发货与在途，不写库存/库存流水、已验收成本或预付款，不自动生成未发差异。
- **模拟标识与审计**：批次带 `simulated=true`、`simulationLabel=模拟`、`dataSource=SIMULATED_PLATFORM_ACTION`、服务端生成的模拟承运商
  （`模拟物流（演示）`）与模拟物流单号（如 `SIM-TRACK-SHIP-0001`）；审计动作 `SIMULATED_SUPPLIER_SHIPMENT_DECLARED`，来源 `SIMULATED_PLATFORM_ACTION`，
  记录操作人、角色、时间、采购单号、批次号、采购行、目的仓、声明发货量、累计声明发货、仓配余量、未发余量、模拟物流单号及 `realLogistics=false`、
  `doesNotWrite`（库存/成本/预付款/未发差异）边界。采购单行锁保证并发发货不会超发或重复记账。
- **权限**：只有采购可创建发货批次（`/api/me` 新增 `CREATE_SHIPMENT_BATCH`）；老板/店铺由授权守卫 403 `PERMISSION_DENIED` 并写 `PERMISSION_DENIED_WRITE`，
  仓库/财务由服务端角色校验 403 `PERMISSION_DENIED` 并写 `PERMISSION_DENIED_ACTION`；五个角色均可只读查看批次、仓配余量与数量链。
- **前端**：采购单详情新增“模拟供应商分批发货”区（采购行/目的仓/供应商声明发货量表单、模拟物流备注、批次表、汇总条、角色/未支付禁用原因与错误提示）；
  采购行仓库分配展示各仓已声明发货与仓配余量，数量链新增“未发余量”，批次与审计均标注“模拟”。1366×768 与 1920×1080 可用。
- **迁移**：`V201__t7_supplier_shipment_batches.sql`（ticket 独占 `V201`–`V219` 范围）；不修改 `V181` 及更早迁移。T7 当时未实现收货/验收/上架/差异/退款/关闭；这些已由 T8–T12 后续交付并包含在本分支。

## T8 交付内容

- **仓库上下文与待收批次**：新增“仓库作业”页（`/warehouse`）与仓库实收接口：
  `GET /api/warehouse/warehouses`（仓库上下文列表，五个角色均可读）、
  `GET /api/warehouse/receipt-batches?warehouseId=WH-SZ`（当前仓库上下文工作台）。仓库操作人可显式切换深圳仓 / 义乌仓；
  每个上下文页面与接口只返回发往所选仓库的发货批次与该仓实收记录，服务端对查询和动作都校验当前仓库上下文。不新增第六个角色。
- **确认仓库实收**（`POST /api/warehouse/receipt-batches/{shipmentBatchId}/receipts`，仅仓库）：
  请求体 `{"warehouseId": "WH-SZ", "quantity": 20}`。缺少/非法上下文返回 422 `WAREHOUSE_CONTEXT_REQUIRED` / `INVALID_WAREHOUSE_CONTEXT`，
  未知仓库返回 422 `UNKNOWN_WAREHOUSE`；仓库上下文与批次目的仓不一致返回 403 `WAREHOUSE_CONTEXT_MISMATCH` 并写越权审计；
  老板/店铺只读（授权守卫 403 `PERMISSION_DENIED` 并写 `PERMISSION_DENIED_WRITE`），
  采购/财务不能代替收货（403 `PERMISSION_DENIED` 并写 `PERMISSION_DENIED_ACTION`）。
- **双重数量限制与分批实收**：某批次累计实收不得超过供应商声明发货量（超出 409 `BATCH_RECEIPT_EXCEEDED`），
  采购行累计实收不得超过采购行可收余量（下单数量 - 累计实收 - 已取消未发；T8 无取消事实，超出 409 `PURCHASE_LINE_RECEIVABLE_EXCEEDED`）；
  非法数量/字段返回 422 `INVALID_RECEIPT_QUANTITY` / `INVALID_REQUEST_BODY`，客户端提交累计实收、未验收数量、库存、成本、预付款、退款、状态或单据结果返回 422 `CLIENT_RESULT_NOT_ACCEPTED`。
  允许在批次剩余量内分批实收，剩余未收数量继续保留为在途；所有失败请求无副作用。采购单行锁保证并发的实收请求不会超出批次剩余量或重复记账。
- **数量链与“未验收”**：数量链新增 `receivedNotAcceptedQuantity`（未验收）；`inTransitQuantity = 供应商声明发货量 - 仓库实收量`，
  `warehouseReceivedQuantity` 来自仓库实收事实。主场景深圳仓实收 48、义乌仓实收 47 后：
  供应商声明发货量 95、在途 0、采购单/采购行仓库实收 95、未验收 95、验收合格 0、上架可卖 0、残次 0、已取消未发 0、已结算 0；
  已验收成本 `acceptedCost=0.00`，预付款仍 `PREPAY-PO-0001` ¥1,380.00，店铺可卖库存仍 0、状态仍“断货”、无恢复事件。
  采购单详情批次与仓库分配补充已实收、批次剩余、采购行可收余量、实收状态与未验收数量；财务只读视图补充已验收成本（T8 为 0.00）与已实收未验收数量。
- **实收事实与边界**：`goods_receipts` 只记录某批次在某仓的点收数量（状态 `RECEIVED_NOT_ACCEPTED`，数据来源 `WAREHOUSE_ACTION`）。
  实收只写实收事实、审计与数量链派生；不写 `inventory_balances` / `inventory_movements`，不产生验收合格、上架可卖、残次、已验收成本、预付款或退款，
  不使店铺恢复。验收（T9）、上架（T10）、差异（T11）、退款到账与关闭（T12）已由后续 ticket 交付并包含在本分支。
- **可收状态边界**：`fulfillmentBoundary.receiptAllowed` 按真实状态派生：未模拟下单/待拉取、已关闭或没有任何尚未收完且采购行仍有可收余量的批次时为 false；
  模拟平台订单已拉取（视为已支付）、采购单未关闭且存在尚未收完的批次时为 true（即使未发余量为 0 也可继续实收）。
  `reason` 与 `note` 同时说明待收批次/数量与不可收原因；采购单详情页边界标签同时显示发货与收货能力（如“允许后续发货与收货”“允许后续发货，暂不可收货”）。
- **审计**：每次实收写 `WAREHOUSE_RECEIPT_CONFIRMED`（对象 `SHIPMENT_BATCH`、对象 ID 为批次号），记录经办仓库、批次、采购单、采购行、
  操作人、角色、时间、本次实收量与累计数量，明细含 `warehouseId/warehouseName`、`shipmentBatchId`、`receivedQuantity`、
  `cumulativeBatchReceivedQuantity`、`remainingReceivableQuantity`、`lineReceivedQuantity`、`lineReceivableRemainingQuantity` 以及
  `doesNotWrite`（库存/库存流水/已验收成本/预付款/退款/店铺恢复）边界。
- **前端**：主导航新增“仓库作业”页：当前仓库上下文切换（深圳仓/义乌仓，带当前上下文提示）、本仓实收汇总、本仓待收货批次表、
  “确认实收”表单（待收批次、本次实收数量、本次最多可收提示与超量错误提示）、本仓实收未验收批次表与本仓实收记录表；
  角色无权时禁用并说明原因（老板/店铺只读，采购/财务不能代替收货），模拟物流/批次信息沿用 T7 的“模拟”标识，不声称真实物流。
  采购单详情批次表与财务对账页同步展示实收/未验收与已验收成本 0；1366×768 与 1920×1080 可用。
- **迁移**：`V221__t8_warehouse_receipts.sql`（ticket 独占 `V221`–`V239` 范围）；不修改 `V201` 及更早迁移。T8 当时未实现验收/上架/差异/退款/关闭；这些已由 T9–T12 后续交付并包含在本分支。
- **测试**：`WarehouseReceiptApiTest`（主场景 48/47、分批实收、超批次/超可收余量 409、错误仓库上下文/角色 403、数量/字段 422、客户端结果拒绝、并发、审计与无库存/成本/店铺副作用）；
  Playwright `frontend/e2e-t8/warehouse-receipt.spec.ts`（独立端口 18084、独立 JVM/内存库：界面走通两仓分批实收、超收拒绝、未验收、店铺未恢复、角色禁用、审计与 1920×1080）。

## T9 交付内容

- **仓库验收**（`POST /api/warehouse/receipt-batches/{shipmentBatchId}/acceptances`，仅仓库）：
  请求体 `{"warehouseId":"WH-SZ","qualifiedQuantity":46,"defectiveQuantity":2}`（缺少某一方按 0 处理）。
  只有仓库角色可在当前仓库上下文验收发往本仓的实收批次；仓库上下文与批次目的仓不一致返回 403 `WAREHOUSE_CONTEXT_MISMATCH`
  并写越权审计；其他角色 403 `PERMISSION_DENIED`（老板/店铺由授权守卫拒绝并写 `PERMISSION_DENIED_WRITE`，
  采购/财务由服务端角色校验拒绝并写 `PERMISSION_DENIED_ACTION`）。未知批次 404。
  合格量与残次量均为非负整数、合计为正，且合计不得超过该批次尚未验收的实收量（实收总量 - 该批累计已验收合格 - 累计残次）；
  负输入/小数/合计为 0 返回 422 `INVALID_ACCEPTANCE_QUANTITY` / `ACCEPTANCE_QUANTITY_REQUIRED`；
  尚未实收返回 409 `BATCH_NOT_RECEIVED`，已全部验收仍验收返回 409 `BATCH_ALREADY_ACCEPTED`，
  超过待验收量返回 409 `BATCH_ACCEPTANCE_EXCEEDED`，采购单已关闭返回 409 `PURCHASE_ORDER_CLOSED`；
  客户端提交累计量、库存、已验收成本、差异、阶段等结果字段返回 422 `CLIENT_RESULT_NOT_ACCEPTED`。失败请求无任何副作用。
- **库存桶与不可变流水（复用 T4）**：验收合格进入对应仓库 `PENDING_LISTING` 桶，残次进入对应仓库 `DEFECTIVE` 桶，
  每次验收合格/残次各追加一条不可变 `inventory_movements`（`GOODS_ACCEPTED_QUALIFIED` / `GOODS_ACCEPTED_DEFECTIVE`，
  关联验收单号）；未验收数量不进入任何库存桶。验收不写 `SELLABLE`、不写 `store_events`、不改变预付款；
  上架（T10）是成为可卖库存的唯一入口。仓库工作台响应新增本仓 `acceptances`、`discrepancies`、`inventoryBuckets`、
  `inventoryMovements`、待验收/待上架/残次/已验收成本与批次验收状态。
- **自动破损差异**：验收残次时在同一事务自动追加一条 `discrepancy_items` 记录（`DAMAGED`、`PENDING`、数量 = 本次残次品量、
  冻结单价取采购行单价、来源验收单号）；T9 只创建待处理记录，不退款、不取消、不补发、不关闭；差异处理由 T11 交付。
- **已验收成本与数量链**：已验收成本 = Σ(验收合格量 × 采购行冻结单价)，十进制两位小数；残次品、未验收与未发数量不计入成本。
  主场景深圳仓验收 46 + 2 后成本 ¥634.80、义乌仓验收 47 后累计成本 93 × ¥13.80 = ¥1,283.40，预付款仍 ¥1,380.00。
  采购单详情/列表/采购行的独立数量链新增 `pendingListingQuantity`（待上架），`acceptedQualifiedQuantity` 与
  `defectiveQuantity` 来自验收事实，`receivedNotAcceptedQuantity = 仓库实收 - 验收合格 - 残次`；
  `listedSellableQuantity` 在 T9 仍为 0（T10 上架后写入）。采购单详情新增 `acceptedCost`、`acceptedCostLines`、
  `acceptances`、`discrepancyItems`；财务只读视图新增 `defectiveQuantity`、`pendingListingQuantity`、`acceptedCostLines`
  并按真实验收成本更新 `acceptedCost` / `acceptedQualifiedQuantity` / `receivedNotAcceptedQuantity`。
- **补货联动**：`ReplenishmentService` 的 `incomingNotAccepted` 由 `PurchaseOrderRepository` 按采购行计算为
  `下单数量 - 累计验收合格 - 累计残次品`（未关闭采购单；T11 再扣已取消未发）；未验收的实收仍属于预期入库数量。
  主场景创建 100 后建议 0；全部实收并验收 93 合格 + 2 残次后 `incomingNotAccepted=5`、可卖仍 0、建议 `max(0, 100 - 0 - 5)=95`；
  初始建议 100 等既有行为不变。客户端不能提交该结果。
- **审计**：每次验收写 `WAREHOUSE_ACCEPTANCE_RECORDED`（对象 `SHIPMENT_BATCH`，来源 `WAREHOUSE_ACCEPTANCE_ACTION`），
  记录仓库、批次、采购行、本次验收合格量、残次品量、批次累计与待验收数量、操作人、角色、时间、已验收成本增量与
  `doesNotWrite`（可卖库存/店铺恢复/预付款/退款/关闭）边界；残次自动写 `DAMAGED_DISCREPANCY_CREATED`
  （对象 `DISCREPANCY_ITEM`，关联来源验收）。`/api/me` 为仓库新增 `CONFIRM_WAREHOUSE_ACCEPTANCE`。
- **前端**：仓库作业页新增“本仓待验收批次”表与“录入仓库验收”表单（待验收批次、本次验收合格数量、本次验收残次数量、
  上限提示、超量 409 错误与角色禁用原因）、“本仓验收记录”、“本仓待处理到货破损差异”、
  “本仓库存桶（待上架 / 可卖 / 残次）”与“本仓验收库存流水”面板，汇总条新增待上架；采购单详情新增“仓库验收与已验收成本”区
  （已验收成本、合格/待上架/残次/未验收/上架可卖、成本明细、验收记录、待处理破损差异与验收入口/角色说明）；
  财务对账展示已验收成本明细与合格/待上架/残次数量。保留 T8 运营指挥台视觉与 1366×768 / 1920×1080 可用性。
- **迁移**：`V241__t9_warehouse_acceptances.sql`（ticket 独占 `V241`–`V259` 范围）；不修改其他版本迁移；
  T9 当时不实现 T10 上架、T11 差异处理/退款、T12 关闭；这些已由后续 ticket 交付并包含在本分支。
- **测试**：新增 `WarehouseAcceptanceApiTest`（主场景 46+2、47、最终合格 93/残次 2/待上架 93/可卖 0/成本 ¥1,283.40/
  预付款不变/店铺断货/补货 incoming 5 与建议 95、审计）、`WarehouseAcceptanceBoundaryApiTest`（分批验收、超量/负输入/小数/
  合计 0/错误仓库/错误批次/错误状态 409/422/403、客户端结果字段、分桶与流水、无副作用、残次成本不计入）、
  `WarehouseAcceptanceBatchApiTest`（同批次多张实收单合并验收、并发验收串行化）；Playwright
  `frontend/e2e-t9/warehouse-acceptance.spec.ts`（主场景、角色与仓库上下文边界、1920×1080）使用独立端口 18085 与独立 JVM/内存库。

## T10 交付内容

- **仓库上架**（`POST /api/warehouse/receipt-batches/{shipmentBatchId}/listings`，仅仓库）：
  请求体 `{"warehouseId":"WH-SZ","quantity":46}`。只能由仓库在当前仓库上下文内，把该仓已验收合格且尚未上架的数量分批转入
  **同一仓库**的可卖库存；仓库上下文与批次目的仓不一致返回 403 `WAREHOUSE_CONTEXT_MISMATCH` 并写越权审计，
  非仓库角色 403（老板/店铺由授权守卫拒绝并写 `PERMISSION_DENIED_WRITE`，采购/财务由服务端角色校验拒绝并写 `PERMISSION_DENIED_ACTION`）。
  非法数量/字段返回 422 `INVALID_LISTING_QUANTITY` / `INVALID_REQUEST_BODY`，未知/非法仓库上下文返回 422；
  未验收、残次品、跨仓、超过待上架数量、已全部上架或采购单已关闭返回 409（`BATCH_NOT_ACCEPTED`、`BATCH_NO_QUALIFIED_GOODS`、
  `BATCH_LISTING_EXCEEDED`、`BATCH_ALREADY_LISTED`、`PURCHASE_ORDER_CLOSED` 等）且无副作用；客户端提交累计量、
  库存、成本、状态等结果字段返回 422 `CLIENT_RESULT_NOT_ACCEPTED`。
- **库存与可卖**：上架复用 T4 的 `inventory_balances` / `inventory_movements`，在同一仓库把 `PENDING_LISTING` 转为
  `SELLABLE` 并写不可变流水；上架是成为可卖库存的唯一入口。主场景深圳仓上架 46 后全仓可卖 46、店铺由断货变为在售；
  义乌仓上架 47 后全仓可卖 93；待上架 = 验收合格 - 已上架。数量链 `listedSellableQuantity` 来自真实上架事实（T9 的占位 0 结束）。
- **店铺恢复事件**：首次上架使主 SKU 全仓可卖库存由 0 变正时，在同一事务写 1 条 `store_events.INVENTORY_RECOVERED`
  （唯一约束保证同一店铺 × SKU × 事件类型只写一次，不重复恢复）；T13 起额外追加只读审计 `STORE_INVENTORY_RECOVERED`。
  店铺页与接口展示恢复事件、在售状态和全仓可卖库存；后续上架不重复写恢复事件。
- **审计**：每次上架写 `WAREHOUSE_LISTING_RECORDED`（对象 `SHIPMENT_BATCH` / 上架单 `LST-xxxx`，来源 `WAREHOUSE_LISTING_ACTION`），
  记录仓库、批次、采购行、本次上架量与累计可卖、是否首次触发店铺恢复以及 `doesNotWrite` 边界。`/api/me` 为仓库新增 `CONFIRM_WAREHOUSE_LISTING`。
- **前端**：仓库作业页新增“本仓待上架批次”与“确认上架”表单（待上架上限、部分上架、超量 409、角色/上下文禁用原因）、
  “本仓上架记录”与恢复提示；采购单详情增加上架记录与店铺恢复信息；库存桶显示待上架/可卖/残次。
  保留 1366×768 / 1920×1080 可用性且无横向溢出。
- **迁移**：`V261__t10_listing_and_store_recovery.sql`（ticket 独占 `V261`–`V279` 范围）新增 `goods_listings` 与
  店铺恢复唯一约束；不修改 T1–T9/T14 迁移，不创建退款或关闭表。
- **测试**：`WarehouseListingApiTest`（主场景 46 → 93、首次恢复仅 1 条、部分/超量/残次/未验收/跨仓/关闭 409、
  角色越权 403 与审计、金额/数量/成本/预付款不变、幂等与流水）与 Playwright
  `frontend/e2e-t10/listings.spec.ts`（独立端口 18110、独立 JVM/内存库：两仓上架、店铺恢复、超量与角色边界、1920×1080）。

## T11 交付内容

- **未发差异（`SHORT`）**：`POST /api/purchase-orders/{purchaseOrderId}/discrepancies`，仅采购。请求体
  `{"lineId": 1, "quantity": 5}`（`lineNo` 兼容）；只能对采购行未发余量（下单 - 已声明发货 - 已取消未发）创建，
  且必须在模拟订单已拉取（视为已支付）且该行已有声明发货之后；待处理 SHORT 会预占未发余量，
  可创建余量 = 未发余量 - 待处理 SHORT 累计量，不能重复超建；超量/被预占返回 409
  `UNSHIPPED_QUANTITY_EXCEEDED` / `UNSHIPPED_QUANTITY_RESERVED_BY_PENDING_SHORT`，非法数量/字段返回 422
  `INVALID_SHORT_QUANTITY` / `INVALID_REQUEST_BODY`。创建不立即取消、不立即形成供应商待退；写 `SHORT_DISCREPANCY_CREATED` 审计。
- **到货破损差异（`DAMAGED`）**：由 T9 验收残次自动生成 `DAMAGED`/`PENDING`，数量 = 本次残次品量，冻结单价取采购行单价；
  残次品数量保留在残次品库存桶，不进入可卖。
- **差异处理**：`POST /api/purchase-orders/{purchaseOrderId}/discrepancies/{discrepancyId}/process`，仅采购；
  首版唯一处理类型为 `REFUND_NO_REPLACEMENT`（退款、不补发）。确认 `SHORT` 后对应数量记为已取消未发（释放预占并减少未发余量、可收余量），
  确认 `DAMAGED` 后残次品仍留在残次品库存桶；两类差异均按 **差异数量 × 采购行冻结单价** 形成供应商待退
  （主场景破损 2 = ¥27.60、未发 5 = ¥69.00，合计 7 个 ¥96.60）；确认后不可撤回、不可重复处理，重复返回 409
  `DISCREPANCY_ALREADY_PROCESSED`；撤回接口返回 409 `DISCREPANCY_WITHDRAW_NOT_ALLOWED`。写
  `DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED` 审计。不补发、不退货、不支持部分退款/人工改金额。
- **数量与财务联动**：确认 SHORT 后 `cancelledUnshippedQuantity` 增加、未发余量与可收余量减少；
  供应商待退/已处理差异明细在采购单详情、财务只读视图与总览展示；T11 不确认到账、不自动关闭采购单
  （由 T12 财务确认退款到账后触发关闭）。`incomingNotAccepted` 继续扣除验收合格/残次与已取消未发。
- **审计与权限**：仅采购可创建/处理/撤回差异；老板/店铺由授权守卫 403 并写 `PERMISSION_DENIED_WRITE`，
  仓库/财务由服务端角色校验 403 并写 `PERMISSION_DENIED_ACTION`，所有失败请求无副作用。`/api/me` 为采购新增
  `CREATE_SHORT_DISCREPANCY`、`PROCESS_DISCREPANCY`。
- **前端**：采购单详情新增“未发与破损差异处理”区（未发余量与预占、创建未发差异、逐条处理为退款不补发、
  供应商待退/已取消未发、只读/角色说明）；财务对账与总览显示待退金额/明细；保留 1366×768 / 1920×1080 可用性。
- **迁移**：`V281__t11_short_and_damaged_refund_no_replacement.sql`（ticket 独占 `V281`–`V299` 范围）扩展差异处理字段/约束；
  不创建退款到账表或关闭逻辑（T12 交付）。
- **测试**：`PurchaseOrderDiscrepancyApiTest`（主场景未发 5 + 破损 2 → 取消 5、待退 ¥96.60、采购单未关闭与审计）、
  `PurchaseOrderDiscrepancyBoundaryApiTest`（超量/重复/角色/状态/字段/不撤回、无副作用）、
  `PurchaseOrderShortReservationApiTest` 与 `PurchaseOrderShortReservationShipmentApiTest`（待处理 SHORT 预占上限、
  预占后禁止发货与超建、处理解除预占）；Playwright `frontend/e2e-t11/discrepancies.spec.ts`（独立端口 18086、独立 JVM/内存库）。

## 数据与来源

- 真实快照：`data/snapshots/1688-offers.json`（2026-12-29 从 1688 两个公开 SEO 频道页采集，共 120 条；不含任何合成 1688 货源）。
- 原始采集证据：`data/raw/1688/chanpin-B1A3CEF1B1AD.html`、`data/raw/1688/chanpin-C5AEC5AE.html`；
  快照内记录每个原始页的 SHA-256，目录接口与页面均展示。页面运行时不访问 1688。
- 快照字段：平台商品标识、标题、原始链接、图片 URL、列表展示价、起订量文案与解析值、供应商与平台年限、服务标签、
  频道来源、采集时间、原始页、SHA-256、抽取方式。价格为列表展示口径，**未在详情页复核**，不等于阶梯价或成交价。
- 10 条货源没有可解析起订量（如原始文案“已售100+件”）：接口返回 `moqQuantity=null`、`moqMissing=true`、
  `moqLabel="平台列表未展示"`，界面显示“平台列表未展示”与原始文案，不推定数字、不用价格补齐。
- 52 条货源缺少平台年限：保持为空，界面显示“平台列表未展示”，不推断。
- 117 个内部 SKU：主内部 SKU `SKU-0001`「客户定制款 316 不锈钢卡通吸管保温杯」聚合 4 个真实杯子货源
  （主货源 `962583634459`；另有 `1055156460227`、`1080236710938`、`1091495901844`）；其余 116 条货源各形成一个内部 SKU。
  分类是本系统内部整理字段（`INTERNAL_CATALOG`），不冒充 1688 分类。
- 商品图：119 张真实商品图已下载、校验并缓存为 `backend/src/main/resources/static/images/1688/<offerId>.jpg`（随仓库提交，离线可用）；
  清单见 `data/images/1688-manifest.json`（每个文件的来源 URL、字节数、SHA-256、下载时间、失败报告）。
  **唯一缺失**：货源 `1043822428588` 的源图 URL 及其常见变体在 CDN 返回 404（共重试 8 次），未下载到图片；
  接口返回 `imageCached=false`，页面明确显示“图片未缓存 / 未使用替代图”，不使用任何替代图片冒充真实商品图。
- 数据来源标签（接口 `dataSource` / 页面标签）：
  - `REAL_1688_SNAPSHOT` 真实 1688 快照
  - `INTERNAL_CATALOG` 内部目录主数据（内部 SKU 与分类）
  - `INTERNAL_SIMULATION` 内部模拟数据（T4 模拟销量、库存、交期/覆盖与补货建议使用）
  - `SIMULATED_PLATFORM_ACTION` 模拟平台动作（模拟下单/拉取/发货/退款到账等；均不代表真实交易、付款或物流）
  - `AI_SUGGESTION` AI 建议（T2 以图找货结果与审计事件）
- 重新准备（一般不需要，仓库已包含图片与生成的种子 SQL）：
  - `npm run prepare:images` 重新下载/校验缺失图片（低频、重试并输出报告，仅访问快照中记录的 CDN 图片 URL，不爬 1688 页面）
  - `npm run generate:seed` 由快照重新生成 `V3__seed_catalog.sql`（输出确定性 SQL）

## HTTP API

除 `/api/health` 与 `/api/operators` 外，所有请求必须携带演示操作人请求头：`X-Demo-Operator: <operatorId>`。
演示操作人：`op-owner`（老板，只读）、`op-purchaser`（采购）、`op-warehouse`（仓库）、`op-finance`（财务）、`op-store`（店铺，只读）。
缺少操作人返回 401 `OPERATOR_REQUIRED`；未知操作人返回 401 `UNKNOWN_OPERATOR`。

| 方法与路径 | 说明 |
| --- | --- |
| `GET /api/health` | 公开。服务状态、服务名、版本、+08:00 时间 |
| `GET /api/operators` | 公开。五个固定演示操作人及其角色、只读标记 |
| `GET /api/me` | 当前操作人、服务端推导的角色、只读标记与服务端权限（所有角色含 `CATALOG_VIEW`、`AUDIT_VIEW`、`OVERVIEW_VIEW`、`TIMELINE_VIEW`、`STORE_VIEW`、`REPLENISHMENT_VIEW`、`SOURCING_VIEW`、`PURCHASE_ORDER_VIEW`、`FINANCE_VIEW`、`WAREHOUSE_RECEIPT_VIEW`；采购另有 `REPLENISHMENT_OVERRIDE`、`AI_IMAGE_SEARCH`、`SOURCE_CONFIRM`、`OFFER_BIND`、`SKU_CREATE_FROM_OFFER`、`PURCHASE_ORDER_CREATE`、`SIMULATE_PLATFORM_ORDER`、`PULL_PLATFORM_ORDER`、`CREATE_SHIPMENT_BATCH`、`CREATE_SHORT_DISCREPANCY`、`PROCESS_DISCREPANCY`；仓库另有 `CONFIRM_WAREHOUSE_RECEIPT`、`CONFIRM_WAREHOUSE_ACCEPTANCE`、`CONFIRM_WAREHOUSE_LISTING`；财务另有 `CONFIRM_REFUND_ARRIVAL`） |
| `GET /api/overview` | T13。老板总览：缺货/店铺状态、在途、待处理差异、供应商待退/待退款、七阶段采购单摘要与时间线摘要；全部服务端从真实事实派生，含下钻路径；五个角色只读 |
| `GET /api/timeline` | T13。全局统一时间线（分页、按 `occurred_at` + `event_id` 升序，`order=asc\|desc`）；可选过滤 `role`、`objectType`、`objectId`、`action`、`purchaseOrderId`；与采购单时间线使用同一审计事件与同一 `TimelineEventView` |
| `GET /api/purchase-orders/{purchaseOrderId}/timeline` | T13。采购单详情内时间线（同 `/api/timeline?purchaseOrderId=...`，未知采购单 404）；包含创建前用于该单的以图找货/货源确认/绑定/建档来源事件与仓库/差异/店铺恢复事件；支持同样的角色/对象过滤与分页 |
| `GET /api/catalog/summary` | 统计（120/117/4/10/52/0/119 cached/1 missing/117）、快照、来源证据、分面、数据来源图例 |
| `GET /api/catalog/skus` | 参数 `keyword`、`category`、`source`、`page`（默认 1）、`size`（默认 20，1–100）；按主 SKU 优先、SKU 编码稳定排序 |
| `GET /api/catalog/skus/{skuCode}` | 内部 SKU 详情、全部关联货源与口径说明 |
| `GET /api/catalog/offers` | 货源分页，参数同上；按快照采集顺序 |
| `GET /api/catalog/offers/{offerId}` | 1688 货源详情、来源证据与快照口径说明 |
| `GET /api/audit-events` | 审计事件分页（`page`、`size`），按时间/ID 倒序 |
| `GET /api/ai/status` | T2。模型提供方/版本/权重哈希/许可证、阈值、Top-K、索引状态（119/120 与跳过货源）、JVM 内存；不返回候选 |
| `POST /api/ai/image-search` | T2。multipart `image`；仅采购可调用。返回 Top-5 SKU/货源候选、证据、可靠性、模型/索引/查询信息；不写业务状态 |
| `GET /api/sourcing/skus/{skuCode}/comparison` | T3。同一内部 SKU 下全部真实 1688 货源比较、缺失值、定制证据、内部模拟指标、逐项推荐理由与数据完整度；可选 `quantity`、`weightPrice`、`weightLeadTime`、`weightQuality`、`weightPlatformYears`；只读且不自动确认 |
| `POST /api/sourcing/skus/{skuCode}/confirm` | T3。仅采购。人工确认某个已绑定货源（body `offerId`），写 `SOURCE_CONFIRMED` 审计，不创建采购单或修改库存/财务 |
| `POST /api/sourcing/skus/{skuCode}/offers/{offerId}/bind` | T3。仅采购。为内部 SKU 绑定真实 1688 货源，写 `OFFER_BOUND_TO_SKU` 审计；重复绑定 409 |
| `POST /api/sourcing/skus/from-offer` | T3。仅采购。从真实 1688 货源创建新的内部 SKU 并绑定主货源（body `offerId`、可选 `name`/`category`），保留来源字段并写 `INTERNAL_SKU_CREATED_FROM_OFFER` 审计 |
| `GET /api/store/overview` | T4。模拟店铺只读概览：主推商品与真实主图、可卖库存（全仓 SELLABLE）、断货状态/天数、最近 7 个完整日模拟销量、恢复事件 |
| `GET /api/replenishment/suggestions` | T4。监控中内部 SKU（当前仅 SKU-0001）的补货建议列表、公式输入/展开、覆盖与来源说明 |
| `GET /api/replenishment/suggestions/{skuCode}` | T4。单个内部 SKU 的补货建议；未监控 SKU 返回 409 |
| `POST /api/replenishment/suggestions/{skuCode}/override` | T4。采购覆盖补货数量（正整数 + 非空原因），写审计，不生成采购单 |
| `GET /api/purchase-orders` | T5/T13。采购单分页列表（`page`、`size`，可选 `stage` 按七个派生阶段筛选），含供应商、下单量、总金额、派生阶段、独立数量链与 SKU；五个角色均可只读查看 |
| `GET /api/purchase-orders/creation-options` | T5。创建选项：两仓、每个内部 SKU 最新人工确认的货源（是否可用/原因）、冻结价格/起订量/来源快照与 T4 当前补货建议/覆盖；五个角色均可只读查看 |
| `GET /api/purchase-orders/{purchaseOrderId}` | T5。采购单详情：阶段、独立数量链（采购单与采购行两级）、冻结货源的采购行、仓库分配、T4 补货建议/覆盖原因与来源快照；五个角色均可只读查看 |
| `POST /api/purchase-orders` | T5。仅采购。创建采购单（body `supplierId` 可选、`lines` 数组：`skuCode`、`offerId`、`quantity`、`moqMissingAcknowledged` 可选、`allocations`）；写 `PURCHASE_ORDER_CREATED` 审计，不创建平台订单、预付款、库存、验收或财务记录 |
| `GET /api/catalog/snapshot-imports` | T14。只读快照导入记录：当前快照版本、导入时间、导入身份/来源、快照内与导入后货源总数、新增/更新/停用/未变计数与逐条变更明细；五个演示角色均可读，不含任何导入动作 |
| `POST /ops/snapshots/import` | T14。独立运维/演示快照导入入口（位于 `/api` 外，不属于五个业务角色）：请求头 `X-Ops-Token`（受控令牌）、`X-Ops-Source`（来源名，可选）；请求体为 1688 快照 JSON；按平台商品标识幂等新增/更新/停用，写 `SNAPSHOT_IMPORTED` 审计；不抓取 1688、不写采购单/库存/财务 |
| `POST /api/purchase-orders/{purchaseOrderId}/simulate-order` | T6。仅采购。模拟下单：生成一条待拉取（`PENDING_PULL`）的 1688 模拟平台订单，不生成预付款、不视为已支付；重复模拟下单 409 `PLATFORM_ORDER_ALREADY_EXISTS`；写 `SIMULATED_PLATFORM_ORDER_PLACED` 审计 |
| `POST /api/purchase-orders/{purchaseOrderId}/pull-order` | T6。仅采购。订单拉取：同一事务把模拟平台订单标记为已支付（`PAID`，仅模拟）并只生成一笔预付款（金额=整单总额，平台已付数量=整单数量）；重复/并发拉取幂等 200 `idempotent=true`，不生成第二笔预付款；未模拟下单 409 `PLATFORM_ORDER_NOT_PLACED`；写 `SIMULATED_PLATFORM_ORDER_PULLED` 审计 |
| `POST /api/purchase-orders/{purchaseOrderId}/shipments` | T7。仅采购（兼容路径 `/shipment-batches`）。body `lineId`/`lineNo`、`warehouseId`、`quantity`、可选 `logisticsNote`；仅已拉取订单（模拟视为已支付）且未关闭的采购单可发货；每批属于一个采购行并指定一个已分配目的仓；受仓配余量与未发余量限制（超量 409），只产生供应商声明发货与在途，不写库存/成本/预付款；写 `SIMULATED_SUPPLIER_SHIPMENT_DECLARED` 审计 |
| `GET /api/finance/purchase-orders` | T6。财务只读视图分页列表（`page`、`size`）：采购单、阶段、模拟平台订单、平台已付数量、预付款与金额；五个角色均可只读查看，无任何写入口 |
| `GET /api/finance/purchase-orders/{purchaseOrderId}` | T6。单张采购单的财务只读视图（同上）；未知采购单 404 |
| `POST /api/finance/purchase-orders/{purchaseOrderId}/refund-arrival` | T12。仅财务（兼容路径 `/refund-arrivals`、`/confirm-refund-arrival`）。请求体为空或空 JSON 对象；确认前本单所有差异必须已处理为退款、且存在待退（否则 409）；结清截至当时的全部未到账待退，重复确认幂等 200、不重复记账；全部关闭条件满足时同一事务自动关闭采购单；写 `SUPPLIER_REFUND_ARRIVAL_CONFIRMED` 审计（模拟财务到账动作） |
| `GET /api/warehouse/warehouses` | T8。仓库上下文列表（深圳仓 `WH-SZ`、义乌仓 `WH-YW`）；五个角色均可读，不新增业务角色 |
| `GET /api/warehouse/receipt-batches?warehouseId=WH-SZ` | T8。当前仓库上下文工作台：只返回发往所选仓库的发货批次与该仓实收记录，含待收数量、已实收未验收、批次剩余与采购行可收余量；缺少/未知 `warehouseId` 返回 422 |
| `POST /api/warehouse/receipt-batches/{shipmentBatchId}/receipts` | T8。仅仓库。body `{"warehouseId":"WH-SZ","quantity":20}`；仓库上下文须与批次目的仓一致；受批次剩余量与采购行可收余量双重限制（超量 409），只写实收事实与审计，不写库存/成本/预付款/退款 |
| `POST /api/warehouse/receipt-batches/{shipmentBatchId}/acceptances` | T9。仅仓库。body `{"warehouseId":"WH-SZ","qualifiedQuantity":46,"defectiveQuantity":2}`；仓库上下文须与批次目的仓一致；合格+残次合计不得超过批次未验收量；验收合格进入待上架库存桶、残次进入残次品库存桶并自动生成待处理破损差异；只写验收/库存/差异/审计，不写可卖库存、不改变预付款 |
| `POST /api/warehouse/receipt-batches/{shipmentBatchId}/listings` | T10。仅仓库。body `{"warehouseId":"WH-SZ","quantity":46}`；仓库上下文须与批次目的仓一致；只能在同一仓库把已验收合格且未上架的数量转入可卖库存（未验收/残次/跨仓/超量 409）；首次使主 SKU 全仓可卖库存大于 0 时写 1 条店铺恢复事件（不重复）；写 `WAREHOUSE_LISTING_RECORDED` 审计 |
| `POST /api/purchase-orders/{purchaseOrderId}/discrepancies` | T11。仅采购。仅对未发余量创建 `SHORT` 差异（已拉取订单且已有声明发货后；待处理 SHORT 预占未发余量）；数量非法/超过可创建余量 422/409；写 `SHORT_DISCREPANCY_CREATED` 审计，创建后不立即取消、不形成待退 |
| `POST /api/purchase-orders/{purchaseOrderId}/discrepancies/{discrepancyId}/process` | T11。仅采购。首版唯一处理类型 `REFUND_NO_REPLACEMENT`（退款、不补发）；`SHORT` 确认后取消未发数量、`DAMAGED` 保留残次品库存，两类都按差异数量 × 冻结单价形成供应商待退；确认后不可撤回/重复处理；写 `DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED` 审计 |
| `POST /api/purchase-orders/{purchaseOrderId}/discrepancies/{discrepancyId}/withdraw` | T11。仅采购但首版不支持撤回；待处理与已处理差异均返回 409 `DISCREPANCY_WITHDRAW_NOT_ALLOWED` 且无副作用 |
错误响应统一结构（HTTP 状态 + 错误代码 + 大类 + 中文说明 + 路径 + +08:00 时间戳）：

```json
{
  "code": "INVALID_PARAMETER",
  "category": "INPUT",
  "message": "参数 size 必须在 1 到 100 之间。",
  "path": "/api/catalog/skus",
  "timestamp": "2026-12-29T19:00:00.123+08:00"
}
```

| HTTP | `code` 示例 | `category` | 场景 |
| --- | --- | --- | --- |
| 401 | `OPERATOR_REQUIRED` / `UNKNOWN_OPERATOR` | `AUTHENTICATION` | 缺少/未知演示操作人 |
| 403 | `PERMISSION_DENIED` | `PERMISSION` | 只读角色执行写方法，或非采购角色调用以图找货/覆盖补货/创建采购单（同时写入审计） |
| 404 | `RESOURCE_NOT_FOUND` | `NOT_FOUND` | 未知 SKU/货源/仓库/采购单/路径 |
| 405 | `METHOD_NOT_ALLOWED` | `METHOD_NOT_ALLOWED` | 可写角色对只读端点使用不支持的方法 |
| 422 | `INVALID_PARAMETER` | `INPUT` | 分页越界、非数字参数、未知分类/来源、超长关键词 |
| 422 | `INVALID_REPLENISHMENT_QUANTITY` / `REASON_REQUIRED` / `INVALID_REQUEST_BODY` | `INPUT` | T4 覆盖补货数量非正整数、原因为空/缺失或请求体损坏 |
| 422 | `INVALID_RECOMMENDATION_WEIGHTS` / `INVALID_OFFER_ID` / `INVALID_SKU_NAME` / `INVALID_SKU_CATEGORY` | `INPUT` | T3 权重不在 0–100 或总和为 0、offerId 缺失/非字符串/空/超长、SKU 名称或分类非法 |
| 409 | `DUPLICATE_BINDING` / `OFFER_NOT_BOUND_TO_SKU` / `SOURCE_ALREADY_CONFIRMED` / `OFFER_ALREADY_HAS_INTERNAL_SKU` / `OFFER_INACTIVE_FOR_NEW_PURCHASE`（T3） | `BUSINESS_STATE` | T3 重复绑定、确认未绑定货源、重复确认同一货源、从同一货源重复建档、货源不可用于新采购 |
| 422 | `IMAGE_REQUIRED` / `EMPTY_IMAGE` / `INVALID_IMAGE` / `UNSUPPORTED_IMAGE_FORMAT` / `IMAGE_TOO_LARGE` / `INVALID_UPLOAD` | `INPUT` | T2 上传缺失/为空、损坏/非图片、非 JPEG/PNG/WebP、超过 10MB 或声明尺寸过大、非 multipart 等；均不返回候选 |
| 409 | `REPLENISHMENT_NOT_MONITORED`（T4） | `BUSINESS_STATE` | 已知内部 SKU 不在当前补货告警范围；后续流程继续使用同一契约 |
| 422 | `INVALID_PURCHASE_LINES` / `INVALID_PURCHASE_LINE` / `INVALID_SKU_CODE` / `INVALID_OFFER_ID` / `INVALID_PURCHASE_QUANTITY` / `INVALID_MOQ_ACKNOWLEDGEMENT` / `INVALID_SUPPLIER_ID` | `INPUT` | T5 采购单创建缺少采购行、行结构/SKU/货源/数量/起订量确认字段/供应商字段非法 |
| 422 | `MOQ_CONFIRMATION_REQUIRED` / `QUANTITY_BELOW_MOQ` | `INPUT` | T5 起订量缺失未显式确认「列表未展示起订量」；数量低于货源已知起订量 |
| 422 | `ALLOCATIONS_REQUIRED` / `INVALID_ALLOCATION` / `DUPLICATE_WAREHOUSE_ALLOCATION` / `ALLOCATION_SUM_MISMATCH` / `DUPLICATE_PURCHASE_LINE` / `SUPPLIER_MISMATCH` | `INPUT` | T5 仓库分配缺失/非法/重复/合计不等于下单数量、重复采购行、请求或采购行包含多个供应商 |
| 422 | `REPLENISHMENT_QUANTITY_MISMATCH` | `INPUT` | T5 监控 SKU 的采购数量合计与服务端 T4 当前补货生效数量（建议或最新覆盖）不一致；需先在 T4 覆盖数量并填写原因 |
| 422 | `UNIT_PRICE_NOT_OVERRIDABLE` / `TOTAL_AMOUNT_NOT_OVERRIDABLE` / `CLIENT_RESULT_NOT_ACCEPTED` | `INPUT` | T5 客户端试图提交单价、总金额/行金额，或阶段/数量链/补货结果等应由服务端计算的字段 |
| 409 | `SOURCE_NOT_CONFIRMED` / `OFFER_NOT_BOUND_TO_SKU` / `OFFER_INACTIVE_FOR_NEW_PURCHASE` / `OFFER_PRICE_UNAVAILABLE` | `BUSINESS_STATE` | T5 货源未经采购人工确认（或不是当前最新确认）、未绑定到该 SKU、已不可用于新采购、快照列表价缺失 |
| 403 | `OPS_TOKEN_REQUIRED` / `OPS_TOKEN_INVALID` | `PERMISSION` | T14 运维导入令牌缺失或错误；未读取/写入快照数据，并记录 `OPS_IMPORT_DENIED` 审计 |
| 422 | `INVALID_SNAPSHOT_JSON` / `INVALID_SNAPSHOT` / `SNAPSHOT_TOO_LARGE` | `INPUT` | T14 快照不是合法 JSON、字段/来源元数据/平台商品标识校验失败（`details.errors` 给出具体字段与原因）或文件过大；整体不写入 |
| 409 | `SNAPSHOT_VERSION_CONFLICT` | `BUSINESS_STATE` | T14 同一 `snapshotId` 已导入但内容不同；快照版本不可覆盖，需使用新版本号 |
| 409 | `PLATFORM_ORDER_ALREADY_EXISTS` / `PLATFORM_ORDER_NOT_PLACED` | `BUSINESS_STATE` | T6 重复模拟下单被拒绝；尚未模拟下单时尝试订单拉取 |
| 422 | `CLIENT_RESULT_NOT_ACCEPTED` / `INVALID_REQUEST_BODY` | `INPUT` | T6 模拟平台动作请求体提交金额/状态等客户端结果字段，或请求体不是 JSON 对象 |
| 403 | `PERMISSION_DENIED` | `PERMISSION` | T6 非采购角色（老板/店铺由授权守卫，仓库/财务由服务端角色校验）执行模拟下单或订单拉取，并写审计 |
| 403 | `WAREHOUSE_CONTEXT_MISMATCH` | `PERMISSION` | T8 仓库在错误仓库上下文确认发往其他仓库的批次实收；不产生实收，并写 `PERMISSION_DENIED_ACTION` 审计 |
| 409 | `BATCH_RECEIPT_EXCEEDED` / `PURCHASE_LINE_RECEIVABLE_EXCEEDED` / `PURCHASE_ORDER_CLOSED` | `BUSINESS_STATE` | T8 某批累计实收超过供应商声明发货量、采购行累计实收超过可收余量，或采购单已关闭；不写入实收、库存、成本、预付款或退款 |
| 422 | `INVALID_RECEIPT_QUANTITY` / `WAREHOUSE_CONTEXT_REQUIRED` / `INVALID_WAREHOUSE_CONTEXT` / `UNKNOWN_WAREHOUSE` / `CLIENT_RESULT_NOT_ACCEPTED` | `INPUT` | T8 实收数量非正整数、缺少/非法/未知仓库上下文，或客户端提交累计实收、未验收数量、库存、成本、预付款、退款、状态与单据结果字段 |
| 403 | `PERMISSION_DENIED` / `WAREHOUSE_CONTEXT_MISMATCH` | `PERMISSION` | T9 非仓库角色尝试录入验收，或仓库在错误仓库上下文验收其他仓库批次；不产生验收/库存/差异/成本并写 `PERMISSION_DENIED_ACTION` 审计 |
| 409 | `BATCH_NOT_RECEIVED` / `BATCH_ALREADY_ACCEPTED` / `BATCH_ACCEPTANCE_EXCEEDED` / `PURCHASE_ORDER_CLOSED` | `BUSINESS_STATE` | T9 批次尚未实收、已全部验收、本次合格+残次超过该批未验收量，或采购单已关闭；不写入验收、库存、成本或差异 |
| 422 | `INVALID_ACCEPTANCE_QUANTITY` / `ACCEPTANCE_QUANTITY_REQUIRED` / `WAREHOUSE_CONTEXT_REQUIRED` / `INVALID_WAREHOUSE_CONTEXT` / `UNKNOWN_WAREHOUSE` / `CLIENT_RESULT_NOT_ACCEPTED` | `INPUT` | T9 验收合格/残次数量为负、小数、超过上限或合计为 0，缺少/非法/未知仓库上下文，或客户端提交累计量、库存、已验收成本、差异、阶段等结果字段 |
| 503 | `AI_MODEL_UNAVAILABLE` / `AI_MODEL_INTEGRITY_FAILED` / `AI_INDEX_BUILD_FAILED` / `AI_INFERENCE_FAILED` / `AI_BUSY` | `UNAVAILABLE` | T2 模型缺失/加载失败、文件校验失败、索引/推理失败或并发繁忙；不返回假候选 |
| 500 | `INTERNAL_ERROR` | `INTERNAL` | 未预期异常；不暴露堆栈或底层文本 |

T1 没有业务写接口。写方法（POST/PUT/PATCH/DELETE）对老板与店铺一律 403 并被审计；采购、仓库、财务通过授权守卫后，
T1 尚无写端点，因此得到正常的 404/405。T4 增加唯一业务写接口 `POST /api/replenishment/suggestions/{skuCode}/override`：
老板与店铺仍由授权守卫拒绝；仓库与财务可过守卫但被服务端角色校验以 403/`PERMISSION` 拒绝并写审计；只有采购可写入。
T2 的 `POST /api/ai/image-search` 仅产生 AI 候选、一条审计事件（以及首次/变化时的 AI 索引缓存写入），不创建内部 SKU、采购单、库存或财务记录。
T5 的 `POST /api/purchase-orders` 仅采购可写：老板/店铺仍由授权守卫 403 并写 `PERMISSION_DENIED_WRITE`；仓库/财务由服务端角色校验 403 并写 `PERMISSION_DENIED_ACTION`。
采购单创建只写采购单、采购行、仓库分配与审计事件，不创建 1688 平台订单、预付款、库存、验收或财务记录；详情页初始阶段为“待模拟下单”。
T6 的 `POST /api/purchase-orders/{id}/simulate-order` 与 `POST /api/purchase-orders/{id}/pull-order` 同样仅采购可写：老板/店铺由授权守卫 403 并写 `PERMISSION_DENIED_WRITE`；
仓库/财务由服务端角色校验 403 并写 `PERMISSION_DENIED_ACTION`（财务仍可通过采购单详情与 `GET /api/finance/purchase-orders` 只读查看预付款）。
模拟下单只写模拟平台订单与审计；订单拉取在同一事务写模拟平台订单状态、唯一预付款与审计（均属模拟平台动作，不代表真实交易或真实付款）。
T7–T13 在同一授权守卫下增加发货、实收、验收、上架、差异处理、退款到账、关闭、总览与时间线等业务动作；T14 增加独立运维导入入口。
T14 的写入口 `POST /ops/snapshots/import` 位于 `/api` 之外，不使用 `X-Demo-Operator`，也不属于任何业务角色的权限或导航动作；
它只接受受控 `X-Ops-Token`，审计记为 `DEMO_OPS`（非业务角色）。读入口 `GET /api/catalog/snapshot-imports` 对所有演示角色只读开放；
`/api` 下对导入记录只有 GET，采购等业务角色 POST 得到 405，老板/店铺被授权守卫 403，且 `/api/me` 不包含任何导入权限。

## 测试

```bash
# 后端 HTTP API 接缝（真实 Spring 上下文 + Flyway 迁移 + 内存 H2，不 mock 领域服务）
npm run test:backend
# 等价：mvn -B -f backend/pom.xml test

# 5,000 个合成容量 SKU 的分页/关键词检索/响应预算（独立 capacity profile 内存库；不影响演示目录）
npm run test:capacity
# 等价：mvn -B -f backend/pom.xml test -Dtest=CapacityPaginationApiTest

# 离线资产与启动/重置验收（需要已准备模型与已打包 jar；见“离线运行与重置”）
npm run verify:assets
npm run verify:demo

# 前端类型检查与构建
npm --prefix frontend run build

# 浏览器主线（Playwright + 系统 Chrome）
# 前置：已构建 frontend/dist 并重新打包后端 jar（可用 npm run build，或 npm run demo:prepare）
npm run build
npm run test:e2e
# 等价于依次运行（在 frontend 目录下执行）：
#   (cd frontend && npx playwright test)                                   # T1–T4，端口 18080，共享初始演示库
#   (cd frontend && npx playwright test --config playwright.t5.config.ts)  # T5，端口 18081，独立 JVM/内存库从初始状态出发
#   (cd frontend && npx playwright test --config playwright.t6.config.ts)  # T6，端口 18082，独立 JVM/内存库从初始状态出发
#   (cd frontend && npx playwright test --config playwright.t7.config.ts)  # T7，端口 18083，独立 JVM/内存库从初始状态出发
#   (cd frontend && npx playwright test --config playwright.t8.config.ts)  # T8 仓库实收，端口 18084，独立 JVM/内存库
#   (cd frontend && npx playwright test --config playwright.t9.config.ts)  # T9 验收，端口 18085，独立 JVM/内存库
#   (cd frontend && npx playwright test --config playwright.t10.config.ts) # T10 上架，端口 18110，独立 JVM/内存库
#   (cd frontend && npx playwright test --config playwright.t11.config.ts) # T11 差异退款不补发，端口 18086，独立 JVM/内存库
#   (cd frontend && npx playwright test --config playwright.t12.config.ts) # T12 退款到账与关闭，端口 18087，独立 JVM/内存库
#   (cd frontend && npx playwright test --config playwright.t13.config.ts) # T13 总览/下钻/统一时间线，端口 18088，独立 JVM/内存库
#   (cd frontend && npx playwright test --config playwright.t14.config.ts) # T14 只读来源/导入记录，端口 18114，独立 JVM/内存库
#   (cd frontend && npx playwright test --config playwright.t15.config.ts) # T15 完整主线/角色/双分辨率，端口 18089，独立 JVM/内存库
#   (cd frontend && npx playwright test --config playwright.t15-history.config.ts) # T15 快照刷新历史冻结值/停用货源，端口 18091，独立 JVM/内存库

# 全部（后端测试 + 浏览器测试；浏览器测试需要先有最新 jar）
npm test
```

**Playwright 端口与环境变量**：每个配置启动独立 Java 进程与独立内存 H2，不能复用已有进程（`reuseExistingServer: false`），
因此对应端口必须空闲；端口被占用时用环境变量覆盖。主套件 T1–T4 用 `E2E_PORT`（默认 18080），T5–T13 分别用
`E2E_T5_PORT`…`E2E_T13_PORT`（默认 18081/18082/18083/18084/18085/18110/18086/18087/18088），
T14 用 `E2E_T14_PORT`（默认 **18114**；此前与 T7 同为 18083，现已改为独立端口避免人工并行运行冲突），
T15 用 `E2E_T15_PORT`（默认 18089）与 `E2E_T15_HISTORY_PORT`（默认 18091）。
浏览器默认使用本机 Chrome；如只有 Edge 可设 `PLAYWRIGHT_CHANNEL=msedge`，安装 Playwright Chromium 后可设 `PLAYWRIGHT_CHANNEL=chromium`。
`npm run test:e2e` 按上述顺序串行运行全部 13 套；浏览器测试使用 `application-e2e.yml` 的确定性 AI 替身，不加载真实模型，
真实模型质量另有独立评测（见下）。后端容量测试使用 `application-capacity.yml`（独立内存库 + 测试类路径下的 5,000 个合成 SKU 迁移），
不会写入演示库，测试数据带 `SYNTHETIC_CAPACITY_TEST` 标识且不对应任何 1688 货源。

- 后端测试位于 `backend/src/test/java/com/mabang/`：健康、身份、目录汇总、目录/详情、只读与审计、错误契约、图片本地服务；
  T4 新增 `StoreSimulationApiTest`（店铺初始断货/真实图片/模拟销量/可卖 0 与角色只读）、`ReplenishmentApiTest`
  （建议 100/公式输入/权限与输入/状态错误/覆盖审计/不生成采购单）、`ReplenishmentClockApiTest`（固定演示日期下最近 7 个完整日窗口）。
- T2 新增 `AiImageSearchApiTest`（HTTP 契约、Top-5/证据/pHash、未可靠匹配、角色/审计/无业务写入、422 上传防护）、
  `AiModelMissingApiTest` 与 `AiModelIntegrityApiTest`（真实 provider 的缺失/校验失败 503）；业务测试使用测试 profile 的确定性 AI 替身。
- 容量验证 `CapacityPaginationApiTest`（`@ActiveProfiles("capacity")`，独立内存库 + 测试类路径 `V900__synthetic_capacity_skus.sql`）：
  5,000 个明确标记 `SYNTHETIC_CAPACITY_TEST` 的合成 SKU（无货源绑定、不进入演示库/演示目录、不冒充 1688 货源）与 117 个真实内部 SKU
  合计 5,117 个；验证第 1/52 页、越界分页、关键词等值/分类组合、120 条真实货源与 117 个真实 SKU 计数不变，以及 100 条分页响应预算
  （三次最小值 < 1500 ms，H2 本地期望几十毫秒级）。T15 为浏览器主线新增的确定性替身派生图正向用例也加入 `AiImageSearchApiTest`。
- T3 新增 `SupplierComparisonApiTest`（独立内存库，避免写入影响共享测试数据）：四个真实货源比较/来源证据/缺失值“未提供”/内部模拟指标/定制证据/权重与推荐理由、权重请求覆盖与非法输入、老板/店铺/仓库/财务越权审计、人工确认与自由改选/重复确认、多货源绑定与重复绑定、从货源创建内部 SKU/来源字段保留/重复建档/非法名称分类；全部通过公开 HTTP 接口断言，不 mock 领域服务、不直接查库。另验证 `/api/me` 的 T3 权限；`SourcingWeightConfigApiTest` 用独立配置验证服务端默认权重（交期 100、其余 0）驱动排序；`/sourcing` SPA 深链回退由浏览器测试验证。
- 浏览器测试：`frontend/e2e/catalog.spec.ts`（T1 目录概览与来源证据、五角色切换与刷新持久化、SKU/货源详情、
  关键词/分类/来源筛选与分页、缺失图片明确标识、1366×768 与 1920×1080 无横向溢出）与
   `frontend/e2e/store-replenishment.spec.ts`（T4 店铺断货、补货建议 100 与公式、覆盖/空原因/非法数量、审计可见、
  非采购禁用说明与 1920 宽屏）与 `frontend/e2e/image-search.spec.ts`（T2 采购上传与识别状态、Top-5 候选与证据、未可靠匹配、
  角色边界与结果清空、非法/过大图片错误提示、1920×1080 无横向溢出）与 `frontend/e2e/sourcing.spec.ts`（T3 四货源比较、
  缺失值“未提供”、内部模拟/定制证据/AI 推荐理由、采购数量与权重配置、人工确认与自由改选、多货源绑定与重复错误、
  未可靠匹配时从 T2 候选人工创建内部 SKU 并保留来源字段、目录入口、审计可见与 1920×1080 无横向溢出）。
- T5 新增 `PurchaseOrderApiTest`（独立内存库，覆盖主场景创建/冻结价格与来源快照/两仓分配/独立数量链与阶段/审计/无平台订单或库存财务副作用、采购单创建权限与越权审计、未确认与未绑定货源拒绝、数量/起订量/分配/供应商/客户端字段校验、覆盖数量与原因保留、起订量缺失显式确认、同一供应商多采购行与混合供应商拒绝、列表分页）与
  `PurchaseOrderReplenishmentLinkApiTest`（独立内存库，初始建议 100 / 已采购未验收入库 0 → 创建 100 后建议 0 / incomingNotAccepted 100 / 店铺仍断货 / 无平台与财务审计，重复采购数量与客户端提交结果被拒）；全部通过公开 HTTP 接口断言，不 mock 领域服务、不直接查库。
- T6 新增 `SimulatedPlatformOrderApiTest`（独立内存库，覆盖主场景模拟下单/订单拉取/预付款 ¥1,380.00 与平台已付 100 的完整流程、重复模拟下单 409、重复订单拉取幂等不新增审计与预付款、两位小数精确金额 ¥58.40、未模拟下单拉取 409、未拉取不可发货/收货状态边界、财务视图与详情读取预付款、老板/店铺/仓库/财务 403 与越权审计、客户端结果字段 422、未知采购单 404、并发模拟下单/订单拉取不产生重复平台订单或预付款）；全部通过公开 HTTP 接口断言，不 mock 领域服务、不直接查库。
- 浏览器测试新增 `frontend/e2e-t6/simulated-platform-order.spec.ts`（T6 主场景：采购确认货源并创建 PO-0001 → 模拟下单生成待拉取平台订单且无预付款 → 订单拉取后平台已付 100、预付款 ¥1,380.00、阶段待发货 → 重复拉取幂等且审计只有一条 → 刷新持久化 → 财务对账页/详情读取预付款但按钮禁用并说明不能执行模拟下单或订单拉取 → 老板/店铺/仓库/财务角色边界 → 店铺仍断货；1920×1080 无横向溢出）。
- 浏览器测试新增 `frontend/e2e-t5/purchase-orders.spec.ts`（T5 主场景：采购人工确认货源 → 默认补货建议 100 → 创建采购单 → 冻结单价 ¥13.80 / 总额 ¥1,380.00 / 深圳 50 / 义乌 50 → 独立数量链下单 100 其余 0 与阶段“待模拟下单” → 刷新保持 → 列表与审计 → 补货建议 0 / 已采购未验收入库 100 / 店铺仍断货；已知起订量 1 < 2 被 422 拒绝后改为 2 创建成功；缺失起订量必须勾选确认后才能创建；角色只读/禁用说明；T4 覆盖 110 并填写原因后创建采购单保留覆盖数量/原因与审计；1920×1080 无横向溢出）。
- T14 新增 `SnapshotImportApiTest`（独立内存库：运维令牌/坏文件/字段缺失/重复标识/坏来源/链接与标识不一致/混合有效与无效整体拒绝/基线幂等重放/新增更新停用/图片未缓存与失效/只读导入记录/版本冲突/运维审计/AI 索引失效与重建）与
  `SnapshotImportPurchaseHistoryApiTest`（独立内存库：刷新主货源价格/标题/供应商后历史采购单详情完全不变、停用货源创建新采购单 409、新采购单使用刷新后的价格/供应商/来源、再次导入停用主货源后两张历史采购单仍冻结）；全部通过公开 HTTP 接口与运维入口断言，不 mock 领域服务、不直接查库。
- T9 新增 `WarehouseAcceptanceApiTest`（独立内存库：主场景 46+2、47、最终合格 93/残次 2/待上架 93/可卖 0、已验收成本 ¥1,283.40、预付款不变、店铺仍断货、补货 incoming 5 与建议 95、审计）、
  `WarehouseAcceptanceBoundaryApiTest`（分批验收、超量/负输入/小数/合计 0、错误角色/仓库/批次/状态 403/404/409/422、客户端结果字段、分桶与不可变流水、失败无副作用、残次不计成本）、
  `WarehouseAcceptanceBatchApiTest`（同批次多张实收单合并验收、并发验收串行化）；全部通过公开 HTTP 接口断言，不 mock 领域服务、不直接查库。
- T10 新增 `WarehouseListingApiTest`（独立内存库：主场景深圳 46 → 店铺在售 46 → 义乌 47 → 可卖 93、首次恢复事件仅 1 条、
  超量/残次/未验收上架 409、仓库上下文/角色 403 与审计、库存流水/数量链/成本/预付款不变）；全部通过公开 HTTP 接口断言，不直接查库。
- T11 新增 `PurchaseOrderDiscrepancyApiTest`、`PurchaseOrderDiscrepancyBoundaryApiTest`、`PurchaseOrderShortReservationApiTest`、
  `PurchaseOrderShortReservationShipmentApiTest`（未发 5 + 破损 2 处理为退款不补发、取消 5、待退 ¥96.60、预占上限/禁止超建与发货、
  角色/状态/字段/不撤回错误与无副作用）；全部通过公开 HTTP 接口断言，不直接查库。
- T13 新增 `OwnerOverviewTimelineApiTest`（独立内存库，4 个有序场景：初始总览断货/0 在途/0 差异/0 待退/七阶段桶与五角色只读一致；
  主线从创建采购单到关闭期间总览在途 48→95→0、待处理差异 1 条 2 个 ¥27.60→2 条 7 个 ¥96.60→0、
  待退款 27.60→96.60→0、店铺 断货→在售 46→93、七阶段逐阶段变化与最终金额/数量；采购单详情与全局时间线同一组 20 条事件、
  每个事件的操作人/角色/时间/对象/关键数量/金额依据/来源、跨角色逐字段一致、角色与对象过滤、分页/升降序/刷新持久与
  422/404 契约；阶段筛选下钻与只读端点写方法 403/405）。全部通过公开 HTTP 接口断言，不 mock 领域服务、不直接查库。
- T13 浏览器测试 `frontend/e2e-t13/overview-timeline.spec.ts`（独立配置，端口 18088、独立 JVM/内存库，4 项）：总览初始/只读/下钻、
  以图找货→货源确认→采购单→模拟下单/拉取/两批发货→在途批次下钻、两批实收/验收/上架/差异/退款到账/关闭→总览逐阶段变化与
  「已关闭」阶段筛选下钻、采购单详情与全局时间线 20 条事件/审计字段/跨角色一致/角色与对象过滤/刷新保持、1920×1080 无横向溢出。
- 浏览器测试新增 `frontend/e2e/source-imports.spec.ts`（主套件：基线只读记录、无导入/上传动作、店铺只读视角、来源证据与 1366/1920 无横向溢出）与 `frontend/e2e-t14/snapshot-import.spec.ts`（独立配置：通过运维入口真实导入 + 幂等重放 + 坏快照拒绝后，只读页展示新快照版本/导入时间/货源总数/变更摘要，展开记录显示新增/更新/停用明细，目录页显示停用标识与刷新后的货源值）。
- T15 新增 `frontend/e2e-t15/mainline.spec.ts`（独立配置 `playwright.t15.config.ts`，端口 18089、独立 JVM/内存库）：一条完整主线从
  初始断货 2 天开始，采购上传真实主杯图的派生照片 `data/ai-eval/queries/pos-crop.jpg`（确定性替身同样识别该已记录正样本，
  仅测试替身，不代表真实模型质量）→ 人工确认主货源 `962583634459` → 创建 100 × ¥13.80（深圳 50 / 义乌 50）→ 模拟下单/订单拉取 →
  两批 48/47 发货 → 仓库两批实收/验收（46+2、47）/上架 → 采购处理破损 2 与未发 5 → 财务确认退款到账 ¥96.60 → 采购单自动关闭；
  断言最终可卖 93、残次 2、已取消 5、已付 ¥1,380.00、已验收成本 ¥1,283.40、退款 ¥96.60、已关闭、五角色只读可见性、
  店铺恢复事件（1 条，可卖 46 → 93）以及 1366×768 / 1920×1080 下 16 个主要页面无横向溢出。
- T15 新增 `frontend/e2e-t15-history/snapshot-history.spec.ts`（独立配置 `playwright.t15-history.config.ts`，端口 18091、独立 JVM/内存库）：
  补齐此前只有 API 测试的两个浏览器缺口——先在界面创建 PO-0001 并改确认将被停用的货源，再导入刷新快照，浏览器直接断言
  历史采购单标题/供应商/单价/数量/来源快照/总额仍为冻结值，且停用货源在创建页明确列为“不可用于新采购”、创建接口 409
  `OFFER_INACTIVE_FOR_NEW_PURCHASE` 且不生成新采购单。
- Playwright 配置 `frontend/playwright.config.ts`：自动启动已打包的 jar（`--spring.profiles.active=e2e`，内存 H2，端口 18080），用于 T1–T4。
  T5 使用独立配置 `frontend/playwright.t5.config.ts`（端口 18081，独立 Java 进程与内存库，从无人工确认、无采购单、建议 100 的初始状态出发），T6 使用独立配置 `frontend/playwright.t6.config.ts`（端口 18082，独立 Java 进程与内存库，从初始状态出发），T7 使用独立配置 `frontend/playwright.t7.config.ts`（端口 18083，独立 Java 进程与内存库，从初始状态出发），由 `npm run test:e2e` 在主套件之后依次运行，避免采购单/T6/T7 写入改变其他套件依赖的初始状态。
  T8 使用独立配置 `frontend/playwright.t8.config.ts`（端口 18084），T9 使用独立配置 `frontend/playwright.t9.config.ts`（端口 18085），各自启动独立 Java 进程与内存库。
  T10/T11/T12/T13 分别使用独立配置（端口 18110 / 18086 / 18087 / 18088），各自启动独立 Java 进程与内存库。
  T14 使用独立配置 `frontend/playwright.t14.config.ts`（端口 **18114**，独立 Java 进程与内存库，通过受控运维入口准备快照刷新场景），
  T15 主线与 T15 历史快照缺口分别使用 `playwright.t15.config.ts`（端口 18089）与 `playwright.t15-history.config.ts`（端口 18091），
  均由 `npm run test:e2e` 在各自独立 JVM 中串行运行。
  默认使用本机 Chrome；如只有 Edge，可设 `PLAYWRIGHT_CHANNEL=msedge`，或安装 Playwright Chromium 后设 `PLAYWRIGHT_CHANNEL=chromium`；
  各套端口可通过 `E2E_PORT`、`E2E_T5_PORT`…`E2E_T15_PORT`、`E2E_T15_HISTORY_PORT`、`E2E_T14_PORT` 覆盖（详见上文）。
- 后端测试与浏览器测试使用同一套迁移与种子；浏览器测试通过界面点击、角色切换与可见文字走通，不用 API 替代用户点击。

### 真实模型质量评测（单独运行）

真实模型质量不在普通后端/浏览器测试中运行；它通过**同一个 HTTP 检索接口**在真实模型配置下单独评测，并写出可读报告：

```powershell
# 服务须以真实模型启动（默认 provider=chinese-clip），并指向已校验模型缓存
$env:MABANG_AI_MODEL_DIR = 'D:\mabang-model-cache\chinese-clip-vit-base-patch16'
$env:SERVER_PORT = '18090'
java -jar backend/target/mabang-backend.jar '--spring.datasource.url=jdbc:h2:mem:mabang-ai-eval;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE'

# 另一个终端：真实模型执行 5 个正向查询 + 4 个困难负例 + 1 个分布外探针
node scripts/ai-quality-eval.mjs --base-url http://127.0.0.1:18090 --server-pid <JAVA_PID> --report docs/evaluation/T2-ai-image-search-quality.md
```

报告记录模型/许可证/哈希、每个查询的 Top-1/Top-3、主 SKU/主货源排名、pHash 证据、失败样例、服务端与端到端耗时、JVM 堆与进程工作集内存；
质量门槛包括 5 个正向、至少 3 个困难负例、**至少 1 个分布外探针**（不再允许 OOD 为空真空 PASS）、每次响应阈值/Top-K 与清单一致、
119/120 索引覆盖，以及**首个用户查询前索引已由准备/启动预热**（所有查询 `index.cacheHit=true`）且预热后服务端耗时 < 5 秒。
**任何失败路径**（服务不可用、provider 非真实模型、模型缺失/校验失败、阈值/Top-K 不一致、正向/负例/OOD 门槛不满足等）都会覆盖写出一份明确 `FAIL` 报告并以非零码退出，不静默退回替身或沿用旧报告。
困难负例口径（lead 裁定）：目录内真实相近杯子被模型正确识别为自身内部 SKU 是允许的；门槛是不得被误判为主内部 SKU `SKU-0001`、不得自动确认，也不把自身正确匹配压成未可靠匹配。
评测用例在 `data/ai-eval/eval-cases.json`，派生查询图在 `data/ai-eval/queries/`。脚本级回归测试 `npm run test:scripts` 使用本地假 HTTP 服务验证 PASS 与全部主要 FAIL 路径；`npm run verify:ai-index` 用干净临时库 + 真实模型验证首次查询已 warm。

## T12 交付内容

- **财务确认退款到账**（`POST /api/finance/purchase-orders/{purchaseOrderId}/refund-arrival`，仅 `FINANCE`）：
  请求体必须为空或空 JSON 对象，金额/数量/状态等结果字段由服务端按已处理差异与采购行冻结单价计算（客户端提交 422）。
  确认前本单所有差异事项必须都已处理为「退款、不补发」（存在 PENDING 差异返回 409
  `REFUND_CONFIRMATION_BLOCKED_BY_PENDING_DISCREPANCIES`）；尚无已处理差异形成的待退返回 409 `NO_SUPPLIER_REFUND_TO_CONFIRM`。
  非财务角色（采购/仓库 403 `PERMISSION_DENIED` 并写越权审计；老板/店铺由授权守卫 403 并写 `PERMISSION_DENIED_WRITE`）。
  每次确认结清截至当时的全部未到账待退；没有新增待退时重复确认幂等（200 `idempotent=true`），不新增到账记录、不重复记账、不追加审计；
  并发确认由采购单行锁串行化并只生成一条到账事实。退款到账是财务确认的模拟记录（`FINANCE_REFUND_ACTION`，不代表真实银行流水），
  只结清供应商待退，不改变已验收成本、预付款、库存或差异处理事实。
- **退款到账事实**：迁移 `V301__t12_refund_arrival_and_purchase_order_close.sql`（ticket 独占 `V301`–`V319` 范围）
  新增 `supplier_refund_arrivals`（编号 `REFARR-xxxx`、采购单、供应商、金额两位小数、退款数量、币种、状态 `ARRIVED`、
  模拟标识、来源 `FINANCE_REFUND_ACTION`、记录时间/操作人/角色、审计事件 ID），并为 `purchase_orders.closed_*` 增加终态一致性约束。
  不修改 T5–T11/T14 的任何迁移。
- **自动关闭条件**（`PurchaseOrderCloseService`，全部由真实事实派生）：
  所有采购行可收余量（下单 − 累计实收 − 已取消未发）= 0；所有采购行未发余量（下单 − 已声明发货 − 已取消未发）= 0；
  全部仓库实收量都完成验收（实收 = 验收合格 + 残次）；全部验收合格量都完成上架（验收合格 = 已上架可卖）；
  没有待处理（PENDING）差异；本单供应商待退全部退款到账（已到账金额/数量不少于已处理差异形成的待退；无待退自然满足）。
  最后一个满足条件的写入动作（如财务确认退款到账、仓库最后一次上架等）在同一事务内写入 `closed_at` 与触发操作人，
  并追加 `PURCHASE_ORDER_CLOSED` 审计事件（含触发动作、逐项条件与操作人/角色），无需额外“关闭”按钮。
  退款到账本身不等于关闭：其他条件（例如仍有待上架数量、未发未取消、验收未完成）未满足时采购单保持打开。
- **关闭是终态**：阶段派生为 `CLOSED` /「已关闭」，`closed=true`、`closedBy` 为触发动作的操作人；
  关闭后模拟下单/订单拉取、发货批次、实收、验收、上架、创建/处理/撤回差异与新的退款到账确认均返回 409 `PURCHASE_ORDER_CLOSED`
  并保持终态（权限校验优先：其他角色仍先返回 403）。T7/T8/T9/T10/T11 的 `PURCHASE_ORDER_CLOSED` 守卫统一读取真实 `closed_at`；
  已到账且无新增待退的重复确认按幂等返回 200 且不新增记录。
- **数量与对账口径**：独立数量链 `settledQuantity`（已结算量）= 已确认退款到账的差异数量；
  采购单详情与财务视图新增 `refundArrivedAmount/refundArrivedQuantity/supplierRefundOutstandingAmount/refundStatus/refundArrival/refundArrivals/closeReadiness`，
  采购单详情与财务视图新增可收余量、未发余量等最终对账口径；主场景最终：已付 100 个 ¥1,380.00、已验收成本 ¥1,283.40、
  供应商待退/已退款 ¥96.60、待退余额 ¥0.00、可卖 93（深圳 46、义乌 47）、残次 2、未发已取消 5、可收余量 0、待上架 0、阶段「已关闭」。
- **统一计算口径（code review 修复）**：采购单详情、财务视图、差异处理审计、退款到账确认与关闭条件统一使用 `SupplierRefundLedger` 计算：只统计已处理为「退款、不补发」的差异，单条金额优先取处理时服务端保存的 `refund_amount`，缺失时按数量 × 采购行冻结单价（两位小数），已到账金额/数量来自退款到账事实，待退余额 = max(0, 待退 − 已到账)；消除各路径各自计算的分叉风险，业务结果不变。回归测试：`SupplierRefundLedgerTest`（已保存金额优先/缺失回退/不出现负余额）与 `PurchaseOrderRefundArrivalApiTest` 中详情、财务视图、关闭条件与确认到账逐字段一致断言。
- **前端**：财务对账页新增「确认退款到账」按钮（仅财务启用，其他角色禁用并显示原因）、待退/到账状态、到账记录、
  成功/幂等提示与关闭条件/阻塞原因；采购单详情新增「采购单关闭与最终对账（T12）」区（关闭状态、关闭时间与触发人、
  完整最终对账、关闭条件逐项结果、阻塞原因与退款到账记录），关闭后所有动作按钮禁用；1366×768 与 1920×1080 可用。
- **测试**：`PurchaseOrderRefundArrivalApiTest`（仅财务可确认、待处理差异拒绝、字段 422、重复/并发幂等、退款到账不无条件关闭、
  最后动作自动关闭、无待退订单最后上架关闭、关闭后全部写入 409 与终态不变、最终金额/数量/阶段/审计）；
  Playwright `frontend/e2e-t12/refund-close.spec.ts`（独立端口 18087、独立 JVM/内存库：主场景确认到账→自动关闭→最终对账/店铺/审计/终态禁用，
  退款到账但待上架未完成保持打开与最后上架触发关闭，非财务禁用原因与 1920×1080 无横向溢出）。

## T13 交付内容

- **老板总览**（`GET /api/overview`，前端 `/overview`；五个演示角色均可只读查看）：
  由服务端从真实业务事实聚合（`dataSource=SERVER_DERIVED`），随主线从初始断货到采购单关闭实时变化：
  - `store`：缺货/店铺状态（主推 SKU `SKU-0001` 的状态、可卖库存、断货天数、缺货/在售 SKU 数、缺货 SKU 列表与图片缓存标识），
    可下钻到 `/store` 与 `/catalog/skus/{skuCode}`；
  - `inTransit`：在途合计、采购单数、未收完批次数与逐批次明细（采购单、SKU、仓库、声明发货/已实收/在途数量），
    下钻到 `/purchase-orders/{id}#batch-{shipmentBatchId}`；
  - `pendingDiscrepancies`：仍为 `PENDING` 的 SHORT/DAMAGED 差异条数、数量、金额（数量 × 采购行冻结单价）与明细，
    下钻到 `/purchase-orders/{id}#discrepancy-{discrepancyId}` 与差异对象时间线；
  - `pendingRefunds`：已处理差异形成的供应商待退、已到账与待退余额（按采购单与数量）、逐单明细，
    下钻到采购单对账锚点 `#purchase-order-closing` 与 `/finance`；
  - `purchaseOrders`：七个阶段桶（`PENDING_SIMULATED_ORDER` 待模拟下单、`PENDING_ORDER_PULL` 待拉取订单、
    `PENDING_SHIPMENT` 待发货、`PERFORMANCE_IN_PROGRESS` 履约中、`PENDING_DISCREPANCY` 待处理差异、
    `PENDING_REFUND_ARRIVAL` 待退款到账、`CLOSED` 已关闭），每桶含张数、数量、金额与采购单号，下钻到
    `/purchase-orders?stage={code}`；逐单摘要含总金额、下单/平台已付/声明发货/在途/实收/验收合格/上架可卖/残次/
    已取消未发/已结算、待处理差异数、已验收成本、供应商待退、已退款、待退余额，下钻到采购单详情与详情内时间线；
  - `timeline`：审计事件数与最新事件时间，下钻到 `/timeline`；另有 `dataSourceLegend` 与 `notes` 口径说明。
  总览不提供任何写操作；员工无权动作仍由各工作台按角色禁用并说明原因，服务端继续返回 403/409。
- **统一时间线**（`GET /api/timeline` 与 `GET /api/purchase-orders/{purchaseOrderId}/timeline`，
  兼容 `/api/timeline/purchase-orders/{id}`；前端 `/timeline` 与采购单详情内「统一时间线」区）：
  采购单详情内与全局时间线读取**同一张只追加 `audit_events` 表**、使用同一个 `TimelineEventView` 服务端模型，
  同一采购单在两种入口返回完全相同的事件 ID 与顺序（`/api/timeline?purchaseOrderId=PO-xxxx` 与详情内时间线一致）。
  采购单范围由三部分组成：`object_id=采购单号` 的事件、明细中带 `purchaseOrderId` 的仓库/差异/店铺恢复事件，
  以及创建采购单前用于该单的来源事件（按真实审计记录解析：最近一次 `SOURCE_CONFIRMED`、`OFFER_BOUND_TO_SKU`、
  `INTERNAL_SKU_CREATED_FROM_OFFER` 与 `AI_IMAGE_SEARCH`，仅限 `occurred_at <= 采购单创建时间`，不跨单借用、不由演示脚本生成）。
  主线覆盖：以图找货及候选来源、货源确认、采购单创建、模拟下单、订单拉取与预付款、两批发货、两批实收、两批验收
  （含自动破损差异）、两批上架、店铺恢复、未发/破损差异创建与处理、供应商待退、退款到账与采购单关闭。
  每个 `TimelineEventView` 展示：`id`、`occurredAt`、`operator`（id/name/role/roleLabel）、`action`/`actionLabel`、
  `category`/`categoryLabel`、`objectType`/`objectId`/`objectLabel`、`purchaseOrderId`、`skuCode`、`summary`、
  `source`/`sourceLabel`、`details`（原始审计明细）、`quantities`（关键数量口径）、`amount`/`amountLabel`/`amountBasis`
  （金额与依据）、`sources`（货源链接、供应商、快照、预付款号、模拟物流、上架单等）、`simulated`/`simulationLabel`、`drillPath`。
  时间线只看追加审计事件，不重新计算业务结果、不修改业务状态。
- **审计补齐（仅追加，不改业务状态与既有语义）**：
  - 店铺首次恢复在原有 `store_events.INVENTORY_RECOVERED` 与上架审计之外，追加一条
    `STORE_INVENTORY_RECOVERED`（对象 `STORE`，`storeId=STORE-0001`，来源 `WAREHOUSE_LISTING_ACTION`），
    记录触发上架的仓库/操作人、采购单/批次/上架单、恢复前/后可卖库存与状态变化；不新增业务写入副作用。
  - `AI_IMAGE_SEARCH` 审计追加 `candidateOffers`（候选货源排名、offerId、标题、真实链接、列表展示价、供应商、起订量、分数、可靠性）
    与 `candidateSkus`（候选内部 SKU 排名、编码、名称、分类、分数、可靠性），既有字段保持。
  - `PURCHASE_ORDER_CLOSED` 审计追加 `totalQuantity`、`totalAmount`、`conditionsSatisfied`、`conditionsTotal`，
    既有条件明细、触发动作与终态字段保持。
  - 不新增 Flyway 迁移（本 ticket 的 `V321`–`V339` 范围不需要使用）；复用既有 `audit_events` 与业务表，不改任何存量迁移。
- **阶段筛选下钻**：`GET /api/purchase-orders?stage={code}` 在原分页参数之外新增可选 `stage`（七个派生阶段之一；
  非法值 422 `INVALID_PARAMETER`），前端 `/purchase-orders?stage=...` 显示当前阶段筛选与「清除阶段筛选」。
  `stage` 为空时列表行为与既有分页完全一致。
- **跨角色与只读边界**：总览与时间线对所有五个演示身份只读开放；`/api/me` 增加所有角色可读的 `OVERVIEW_VIEW`、`TIMELINE_VIEW`。
  老板/店铺对总览/时间线发起写请求由授权守卫 403 `PERMISSION_DENIED` 并写审计；采购/仓库/财务对只读端点 POST 返回
  405 `METHOD_NOT_ALLOWED`，不会产生任何半成品记录。`role`/`objectType`/`objectId`/`action`/`purchaseOrderId` 过滤只缩小显示范围，
  默认不隐藏任何核心事件；`role` 仅接受五个业务角色或 `DEMO_OPS`，非法值 422。采购单详情内时间线与全局时间线对五个角色
  返回完全一致的 20 条主线事件（操作人、角色、时间、对象、数量、金额依据、来源与明细逐字段一致）。
- **前端**：左侧导航新增「决策总览」分组与「老板总览」「统一时间线」入口（`/` 默认进入老板总览）；
  `/overview` 展示上述每个摘要与下钻链接；`/timeline` 支持角色/对象类型/对象 ID/动作代码/采购单号筛选、清除筛选与分页，
  事件卡片展示全部审计字段并可展开原始明细；采购单详情新增「统一时间线（T13）」区，任何动作更新后自动重新读取，
  批次行（`#batch-{id}`）、差异行（`#discrepancy-{id}`）与关闭对账区（`#purchase-order-closing`）提供下钻锚点并自动滚动；
  审计事件页直接使用服务端返回的动作标签（覆盖 T7–T13 与运维导入动作）；SPA 深链回退新增 `/overview`、`/timeline`。保留既有页面功能、摘要下钻链接与
  1366×768 / 1920×1080 运营指挥台视觉基线，无横向溢出。
- **审计标签映射（T13 新增/补全）**：
  `AI_IMAGE_SEARCH` 以图找货（AI 候选与来源，AI 建议）；`SOURCE_CONFIRMED` 采购人工确认货源；
  `OFFER_BOUND_TO_SKU` 为内部 SKU 绑定真实 1688 货源；`INTERNAL_SKU_CREATED_FROM_OFFER` 从真实货源创建内部 SKU；
  `PURCHASE_ORDER_CREATED` 创建采购单；`SIMULATED_PLATFORM_ORDER_PLACED` 模拟下单；
  `SIMULATED_PLATFORM_ORDER_PULLED` 订单拉取（模拟视为已支付并记录预付款）；`SIMULATED_SUPPLIER_SHIPMENT_DECLARED` 模拟供应商发货；
  `WAREHOUSE_RECEIPT_CONFIRMED` 仓库确认实收（未验收）；`WAREHOUSE_ACCEPTANCE_RECORDED` 仓库录入验收（合格/残次）；
  `DAMAGED_DISCREPANCY_CREATED` 验收残次自动生成到货破损差异；`SHORT_DISCREPANCY_CREATED` 采购创建未发差异；
  `DISCREPANCY_REFUND_NO_REPLACEMENT_CONFIRMED` 差异处理为退款、不补发；`WAREHOUSE_LISTING_RECORDED` 仓库上架；
  `STORE_INVENTORY_RECOVERED` 店铺库存恢复（断货变在售）；`SUPPLIER_REFUND_ARRIVAL_CONFIRMED` 财务确认退款到账（模拟）；
  `PURCHASE_ORDER_CLOSED` 采购单自动关闭（终态）。各事件的中文标签、分类、数量口径、金额依据与来源由服务端统一产生：
  `AuditActionMetadata` 是动作标签/分类的单一来源，`TimelinePresenter` 与审计 API（`GET /api/audit-events` 返回 `actionLabel`、`category`、`categoryLabel`）共用它；
  审计事件页（`AuditPage`）直接显示服务端 `actionLabel`，不再维护前端本地 `ACTION_LABELS` 映射（此前 `REPLENISHMENT_OVERRIDE` 与 `OFFER_BOUND_TO_SKU` 两个标签已漂移，现由服务端统一为「采购覆盖补货数量」「为内部 SKU 绑定真实 1688 货源」）；事件原始 `details` 可展开核对。
- **测试**：新增 `OwnerOverviewTimelineApiTest`（独立内存库，4 个有序场景：初始总览与七阶段桶/五角色只读一致性；
  主线从断货到关闭期间总览在途/差异/待退/阶段/金额/数量的逐阶段变化；采购单详情与全局时间线同一组 20 条事件、
  每个事件的操作人/角色/时间/对象/数量/金额依据/来源、跨角色逐字段一致、角色与对象过滤、分页、升降序、刷新持久与
  422/404 错误契约；阶段筛选下钻与总览/时间线只读及写方法拒绝）。新增 Playwright
  `frontend/e2e-t13/overview-timeline.spec.ts`（独立配置 `playwright.t13.config.ts`，端口 18088、独立 JVM/内存库，4 项：
  总览初始/只读/下钻、以图找货→货源确认→采购单→模拟下单/拉取/两批发货与在途下钻、两批实收/验收/上架/差异/退款到账/关闭
  与阶段下钻、时间线 20 条事件/审计字段/跨角色一致/过滤/刷新保持、1920×1080 宽屏无横向溢出）。
  T15 收口时全量后端测试共 **98 项**（T1–T13 的 97 项 + T15 的确定性替身派生图回归 1 项），Playwright 共 **十三套 63 项**
  （T1–T13 的十一套 56 项 + T15 主线 5 项 + T15 快照历史缺口 2 项）；code review 修复新增启动预热、审计标签、统一退款与 T14 重放回归后，全量后端测试为 **103 项**，
  另有 `npm run test:scripts` **9 项** 脚本级评测回归，全部通过的真实结果记录在 T15 交付说明与提交记录中。

## T15 交付内容

- **可复现准备与启动**：新增 `scripts/demo.mjs` 与 `npm run demo`：校验 Java 21 / Maven 3.9+ / Node 20+ → 按
  `frontend/package-lock.json` 安装/复用依赖（以锁文件哈希标记幂等跳过）→ 前端类型检查与构建 → Maven 打包（前端、真实快照、
  原始采集证据与 119 张本地商品图进入同一个 jar）→ 准备/校验本地 AI 模型（默认 `./models/chinese-clip-vit-base-patch16`，
  已有缓存逐个校验大小与 SHA-256，幂等复用；缺失时首次从固定 Hugging Face revision 下载）→ 校验真实快照/原始页 SHA-256、
  商品图清单（119 cached + 1 个已记录源 CDN 404）、依赖清单与 ONNX Runtime `1.20.0` → 启动同源单端口应用；
  应用启动完成时默认预热 AI 索引（119 张真实源图嵌入写入 H2 缓存，`mabang.ai.warm-index-on-startup=true`），第一个用户以图找货之前已 warm。
  不依赖手工多步或本机未说明的缓存路径；`MABANG_AI_MODEL_DIR` 可指向已校验缓存，脚本只校验该目录。
- **离线运行**：首次准备后可断网、无外部 API 密钥运行。`npm run start:prepared`（仅校验 jar/图片/模型后启动，不下载、不重新构建）
  与 `npm run demo:offline`（`mvn -o` 全离线重建并校验后启动）均不会下载模型或发起外网请求；`npm run verify:assets`
  单独核对真实快照、原始页、图片清单、模型 9 个文件与依赖清单，`npm run verify:demo` 用已打包 jar 与临时文件型 H2 验证
  启动/页面可访问/初始断货 2 天可卖 0、写入覆盖后重置、再次启动回到同一初始状态（若配置了真实模型，还验证索引已在首次查询前预热为 READY）。
  `npm run verify:ai-index` 用干净临时库 + 真实 Chinese-CLIP 模型验证首个用户查询已是 `index.cacheHit=true` 且服务端耗时 < 5 秒（不把模型下载/进程冷启动计入）。缺失或哈希不符时脚本、`/api/ai/status`
  与检索接口均明确报错，不回退假模型/假候选/替代图；真实模型质量与业务测试的确定性替身边界保持不变。
  仓库新增 `.gitattributes`（文本统一 LF、图片/模型二进制），避免 Windows CRLF 检出改变原始采集页字节而使快照记录的 SHA-256 失真。
- **明确的重置命令**：`npm run demo:reset` 删除默认演示库（或 `MABANG_DB_FILE` 指定的库）→ Flyway 重新迁移并导入同一初始种子 →
  启动，可立即重复完整演示；也可分步 `npm run reset:demo` + `npm run start:prepared`。重置脚本在文件被占用时提示先停后端。
- **完整浏览器主线**：`frontend/e2e-t15/mainline.spec.ts`（`playwright.t15.config.ts`，端口 18089、独立 JVM/内存 H2、
  确定性 AI 替身）从初始断货 2 天由真实界面走通到关闭，覆盖采购上传真实杯子派生照片、人工确认内部 SKU/主货源、
  创建采购单、模拟下单/拉取、两批 48/47 发货、两批实收/验收（46+2、47）/上架、处理破损 2 与未发 5、财务确认退款 ¥96.60、
  自动关闭与最终对账；断言可卖 93、残次 2、已取消 5、已付 ¥1,380.00、已验收成本 ¥1,283.40、退款 ¥96.60、已关闭、
  五角色可见性/只读边界与店铺恢复事件，以及 1366×768 与 1920×1080 下 16 个主要页面无横向溢出。
  为让浏览器主线可上传真实派生照片，测试专用 `DeterministicEmbeddingProvider` 额外识别 `data/ai-eval/queries/` 中 4 个已记录
  正向查询图的 SHA-256；这只影响确定性替身，真实 Chinese-CLIP 与质量门槛不变。新增 HTTP 回归测试
  `AiImageSearchApiTest#derived_real_cup_photo_is_a_stable_positive_query_for_the_deterministic_browser_standin`。
- **补齐快照刷新浏览器缺口**：`frontend/e2e-t15-history/snapshot-history.spec.ts`（`playwright.t15-history.config.ts`，端口 18091、
  独立 JVM/内存库）先从界面创建 PO-0001 并改确认即将停用的货源，再导入刷新快照；浏览器直接验证历史采购单冻结的标题/供应商/
  单价/数量/来源快照/总额不变，且停用货源在创建页明确不可用、创建接口 409 `OFFER_INACTIVE_FOR_NEW_PURCHASE` 且不生成新采购单。
- **容量验证**：`npm run test:capacity`（`CapacityPaginationApiTest`，`application-capacity.yml` 独立内存库 +
  测试类路径 `V900__synthetic_capacity_skus.sql`）验证 5,000 个 `SYNTHETIC_CAPACITY_TEST` 合成 SKU 的分页/关键词/分类组合检索、
  52 页边界、120 条真实货源与 117 个真实 SKU 不进入/不受影响，以及 100 条分页响应预算（< 1500 ms）；
  合成数据只在测试类路径，不进入演示目录、不绑定 1688 货源、不冒充真实数据。
- **文档与测试命令收口**：修正本 README 的接口表断行、T10/T11 交付说明与 T5–T14 的“后续状态”陈旧表述，补充迁移清单、
  端口/环境变量说明、容量与离线命令；Playwright T14 默认端口从与 T7 冲突的 18083 改为 18114（可用 `E2E_T14_PORT` 覆盖）。
  `npm run test:e2e` 依次运行全部 13 套（T1–T15），`npm run verify:assets` / `verify:demo` / `verify:ai-index` / `test:scripts` 可重复执行（后两者分别需要已校验真实模型缓存与本地 Node 环境，不访问外网）。
- **T15 验证结果（2026-12-30，本分支）**：`npm run test:backend` **103/103** 通过；`npm run test:capacity` **1/1** 通过
  （5,117 个 SKU 分页/检索/计数与响应预算）；`npm run test:e2e` **13 套 63/63** 通过（含 T15 主线 5 项、T15 历史快照缺口 2 项）；
  `npm run verify:assets` 通过（120 条真实货源/2 个原始页/119 张真实图片 + 1 个明确缺失/模型 9 文件/依赖清单）；
  `npm run verify:demo` 通过（启动、页面可访问、初始断货 2 天可卖 0、覆盖后重置并回到同一初始状态；真实模型下还验证索引在首次查询前预热为 READY）；
  `npm run verify:ai-index` 通过（干净临时库 + 真实 Chinese-CLIP：首个用户查询前索引 READY 119/120，首次查询 `index.cacheHit=true`，服务端 394 ms、端到端 492 ms）；
  `npm run test:scripts` **9/9** 通过（本地假 HTTP 服务覆盖服务不可用、模型不可用、provider 非真实模型、阈值/Top-K 不一致、OOD 为空、困难负例误判主 SKU、响应 Top-K 不一致、懒建索引等 FAIL 路径与 PASS 路径）；
  另以确定性替身服务实测失败路径：评测脚本写出明确 `FAIL` 报告（provider=DETERMINISTIC_STANDIN）并以退出码 1 结束；
  `npm run demo:prepare` 与 `node scripts/demo.mjs --offline --prepare-only` 通过（分别使用 `MABANG_AI_MODEL_DIR` 与默认 `./models` 缓存）；
  真实模型质量评测 `node scripts/ai-quality-eval.mjs` **PASS**：5/5 正向查询主 SKU 排名 1 且主货源前 3、4/4 困难负例不误判为主 SKU（允许正确识别自身 SKU）、
  1/1 分布外探针未可靠匹配、首个查询前索引已预热（所有查询 `index.cacheHit=true`）、预热最大服务端耗时约 0.35 秒，报告已更新为 [docs/evaluation/T2-ai-image-search-quality.md](evaluation/T2-ai-image-search-quality.md)。
  演示视频未制作。
- **范围**：不新增业务范围、不改写业务语义、不使用 `V361`–`V379` 迁移、不制作演示视频（旁白/字幕/剪辑留待后续）。

## 测试接缝（已确认）

1. **HTTP API 接缝**：真实 Spring Boot 上下文 + 版本化迁移 + 内存 H2，只通过公开 HTTP 接口创建、变更和读取状态；不直接查库断言业务结果。
2. **Playwright 浏览器接缝**：驱动后端同源托管的构建前端，使用可访问名称与用户可见文字定位，验证目录浏览、角色切换、来源证据、店铺断货、补货建议与覆盖审计、T2 以图找货上传/候选/证据/未可靠匹配、T5 采购单创建、T6 模拟下单/订单拉取/预付款/财务可见性与角色边界、T7 模拟供应商分批发货 48/47、仓配上限、未发余量、模拟标识与角色边界、T8–T12 仓库实收/验收/上架/差异/退款到账/关闭、T13 老板总览/下钻/统一时间线与跨角色一致、T14 快照刷新只读记录，以及 T15 从初始断货到采购单关闭的完整主线、快照刷新历史冻结值/停用货源浏览器验证与 1366×768 / 1920×1080 主要页面无横向溢出。
3. **AI 质量验证**：不新增代码测试接缝；通过同一 HTTP 检索接口在真实模型配置下运行 `scripts/ai-quality-eval.mjs` 并保存报告。

## 已知限制与非目标

- `1043822428588` 的真实商品图源 CDN 404，无法缓存；这是唯一缺失图片，界面与接口均明确标注，未使用替代图。
- 本分支已包含 T1–T15：目录、本地 AI 以图找货、供应商比较/货源确认/建档、店铺断货与补货建议、创建采购单与独立数量链、
  模拟下单/订单拉取/预付款、模拟供应商分批发货、仓库实收、验收/残次/已验收成本、上架可卖与店铺恢复、差异退款不补发、
  退款到账与采购单关闭、老板总览/下钻与统一时间线、真实快照刷新与历史价格保留，以及 T15 的一键准备/启动、离线运行/重置、
  5,000 合成容量 SKU 验证与完整浏览器主线。T15 不制作演示视频（旁白/字幕/剪辑留待后续）。
- T15 首次准备仍需联网获取 npm/Maven 依赖与首次下载模型（之后 `demo:offline` / `start:prepared` 可断网运行）；
  模型权重不随仓库分发。5,000 个合成容量 SKU 只存在于测试类路径的独立 `capacity` profile 内存库，不进入演示种子/演示目录。
  T15 浏览器主线使用确定性 AI 替身，并把 `data/ai-eval/queries/` 的 4 个已记录主图派生查询纳入替身的正向哈希集合；
  这不代表真实模型质量，真实模型仍以 `docs/evaluation/T2-ai-image-search-quality.md` 的五查询/困难负例/OOD/预热门槛为准。
- T2 只交付本地 AI 以图找货；候选只能人工确认。T3 提供人工确认/绑定/建档接口与页面，但仍没有自动确认、自动选源或 AI 直接建档接口。
- T3 的推荐排序是确定性规则（不是在线训练模型），交期与历史合格率为内部模拟演示数据，不代表真实供应商履约表现；权重默认值来自服务端配置，请求级覆盖不持久化。
- T3 从货源创建内部 SKU 时允许真实货源已存在于历史种子 SKU 的其他绑定中（多对多绑定）；为防止误重复建档，同一货源经 T3 建档一次后再次创建返回 409；历史种子 SKU 未回填 `created_from_offer_id`。新建 SKU 默认分类为“待分类”，采购可在建档时填写名称与分类，T3 不提供后续改名接口。
- T3 仅验证真实标题是否明确包含“定制”字样；未出现时显示“未证实”，不推断其他定制能力，也不代表该供应商不能定制。
- T2 真实模型阈值 `0.90` 只在主杯子 + 4 个相近杯子困难负例 + 1 个分布外噪声探针上校准；服装、灯具、饰品等其他品类的阈值需在真实样本上重新评估。
  困难负例口径按 lead 裁定：目录内真实相近杯子被正确识别为自身内部 SKU 是允许的；要求是不得被误判为主内部 SKU `SKU-0001`、不得自动确认，也不压低/改坏自身正确匹配；分布外探针仍必须为 `NO_RELIABLE_MATCH`。
- T2 模型权重不在仓库；Chinese-CLIP 上游代码为 MIT，但 HF 权重卡与 Xenova 转换卡未显式声明权重许可证，对外分发前需与上游确认。
  ONNX Runtime 固定 `1.20.0`（1.21–1.32 在本机原生初始化失败/崩溃，升级前须在目标机做最小 smoke test）。DINOv2 回退已探路验证但 T2 未启用。
- T5 的 `incomingNotAccepted` 已改为服务端真实计算：未关闭采购单中尚未验收合格且未被残次或取消扣除的已采购预期入库数量；T9 起在采购行上扣除验收合格与残次品数量，
  T11 接入取消事实后再继续扣除已取消未发；仍不接受客户端提交。
- T5 创建采购单本身只写采购单、采购行、仓库分配与审计并展示独立数量链；初始阶段为“待模拟下单”，T5 只读数据尚不包含平台订单/预付款。
  T6 才由模拟下单与订单拉取更新阶段与平台已付量；不提供修改/删除已创建采购单、修改冻结单价或仓库分配、关闭采购单的接口。监控中的内部 SKU 数量取自服务端 T4 建议/最新覆盖（客户端不能任意填写；调整需先在 T4 覆盖并填写原因），
  未监控的 SKU 可按手工数量创建；同一采购单同 SKU 同货源不允许重复行。已创建采购单中的供应商与单价/来源快照为冻结副本，后续快照刷新（T14）不会改写历史采购单。
- T6 交付 1688 模拟下单、订单拉取（模拟视为已支付）与预付款：平台订单号 `SIM-1688-PO-xxxx` 与预付款号 `PREPAY-PO-xxxx` 按采购单确定且每单最多一个平台订单/一笔预付款；
  未拉取订单的平台已付量为 0、无预付款、不能发货或收货；订单拉取后的 `fulfillmentBoundary.shipmentAllowed=true` 是 T7 发货的状态边界
  （T7/T8 已后续交付发货与收货写入接口，T6 本身不提供）。
  T9 起财务视图展示已验收成本与成本明细、验收合格/残次/待上架数量；T11 起展示供应商待退与明细；
  T12 起财务可确认退款到账（仅 FINANCE、重复/并发幂等，结清待退不等于无条件关闭），全部关闭条件满足后采购单自动关闭，
  关闭后所有写入 409。
- T5–T15 的独立 E2E 配置分别使用独立内存库端口：T5 18081、T6 18082、T7 18083、T8 18084、T9 18085、T10 18110、T11 18086、
  T12 18087、T13 18088、T14 18114（不再与 T7 冲突）、T15 主线 18089、T15 历史快照缺口 18091，
  因此 `npm run test:e2e` 会比仅运行主套件多启动若干次演示 jar。所有端口均可用对应 `E2E_*_PORT` 环境变量覆盖。
- T13 老板总览通过既有 `PurchaseOrderService.detail` 与店铺只读视图聚合当前全部采购单，适合本地演示规模；它不是为海量采购单设计的报表引擎。
  时间线角色/对象过滤只缩小显示范围，默认不隐藏核心事件；`role` 仅接受五个业务角色或 `DEMO_OPS`，该过滤不改变事件内容与审计字段。
  采购单时间线只纳入创建前用于该单的来源事件（最近一次确认/绑定/建档/以图找货，`occurred_at <= 采购单创建时间`），
  不追溯更早的历史重复检索，也不跨采购单借用事件；所有事件仍可通过全局时间线查看。
- T14 的快照版本以 `snapshotId` 不可变：同一版本重复提交必须与既有文件内容一致（统一换行为 LF 并去首尾空白后比较 SHA-256），或规范语义哈希与导入时保存的一致（容错 JSON 排版/字段顺序/等价价格表示差异；即使后续更高版本已更新货源快照指向，旧版本语义等价重放仍幂等返回原导入记录且不污染目录/历史采购单）；同版本不同业务内容返回 409，需使用新版本号；不提供删除/回滚快照版本的接口。
- T14 只刷新本地货源目录与来源元数据，不下载新图片、不访问 1688；新增货源或图片 URL 变化的货源保持 `imageCached=false` / `image_cache_stale`，页面按“未缓存/不可用”标识，AI 索引明确跳过（`IMAGE_NOT_CACHED` / `IMAGE_CACHE_STALE`），不使用替代图。
- T14 不自动把新货源绑定到内部 SKU、不自动创建/修改采购人工确认记录；采购仍需通过 T3 绑定/确认货源，通过 T5 创建采购单。新快照缺失的货源只停用为不可用于新采购，仍保留在目录与历史引用中。
- `/ops/snapshots/import` 的 `X-Ops-Token` 是本地演示/运维级受控入口，不是生产级认证边界；默认令牌 `local-demo-ops-token` 仅用于本地演示，可用 `MABANG_OPS_TOKEN` 覆盖。导入令牌不会出现在 `/api/me` 权限、前端页面或业务角色流程中。
  这是主规格业务角色规则的显式运维例外（lead 裁定）：快照导入不以五个业务操作人身份写入、不暴露为业务角色/动作；审计写 `DEMO_OPS`，由可配置本地演示令牌保护。
- 店铺 `INVENTORY_RECOVERED` 恢复事件由首次上架写入；T13 起同事务追加一条只读审计 `STORE_INVENTORY_RECOVERED` 供统一时间线展示，
  不新增业务状态或改变上架/关闭语义。
- 目录页的价格与起订量是 1688 列表展示口径，未在详情页复核；不得当作成交价、阶梯价或当前有效报价。
- 首版无登录：`X-Demo-Operator` 是演示身份标识而非安全认证边界。
- 快照只有 120 条真实货源（两个公开 SEO 频道页各 60 条），没有扩充为 200 条，也没有新增任何真实采集或绕过登录/验证码的能力。
