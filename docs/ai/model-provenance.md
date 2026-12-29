# T2 本地 AI 以图找货：模型来源、许可证与可复现缓存

本文记录 ticket #3（T2）真实本地模型与索引的固定口径。模型权重不进入仓库；业务测试与浏览器测试使用显式的确定性 AI 替身，真实模型质量由单独的 HTTP 评测脚本运行并产出报告。
准备/启动流程默认会在第一个用户以图找货之前预热并缓存 119 张真实源图嵌入索引（`mabang.ai.warm-index-on-startup=true`，可用 `MABANG_AI_WARM_INDEX_ON_STARTUP=false` 关闭）；确定性测试/浏览器 profile 显式关闭，保留首次检索按需构建的兼容路径。

## 1. 采用的模型

| 项目 | 值 |
| --- | --- |
| 主模型 | Chinese-CLIP ViT-B/16 量化 ONNX（`onnx/model_quantized.onnx`） |
| 转换仓库 | `Xenova/chinese-clip-vit-base-patch16` |
| 上游模型 | `OFA-Sys/chinese-clip-vit-base-patch16` |
| 固定 revision | `f26904860903e70e050b8f48255e5f48401816e9`（HF API `lastModified` 2025-07-08T14:45:16Z） |
| 来源 URL 模式 | `https://huggingface.co/Xenova/chinese-clip-vit-base-patch16/resolve/<revision>/<path>` |
| 模型维度 | 512 维图像嵌入（`image_embeds`） |
| 推理路径 | 本机 Java 进程内 ONNX Runtime Java CPU API；不调用外部 AI API，不需要 GPU/API key |
| 运行时 | `com.microsoft.onnxruntime:onnxruntime:1.20.0`（**固定，不得盲升**） |
| 图片解码 | JDK ImageIO + TwelveMonkeys `imageio-webp:3.12.0`、`imageio-jpeg:3.12.0` |
| 默认阈值 | 余弦相似分 `0.90`（`MABANG_AI_THRESHOLD` / `mabang.ai.threshold` 可配置） |
| 预处理版本 | `chinese-clip-v1-direct224-rgb-white-bicubic-clip-mean-std` |
| 权重位置 | 仓库外本地缓存；默认 `./models/chinese-clip-vit-base-patch16`，可用 `MABANG_AI_MODEL_DIR` 或 `mabang.ai.model-dir` 覆盖 |

### 1.1 固定文件清单（字节数与 SHA-256）

机器可读清单在 `backend/src/main/resources/ai/chinese-clip-vit-base-patch16.manifest.json`，应用启动时逐个文件校验大小与 SHA-256。

| 本地文件 | HF 来源路径 | 字节数 | SHA-256 |
| --- | --- | ---: | --- |
| `model_quantized.onnx` | `onnx/model_quantized.onnx` | 190842404 | `a2c2849329eafb24100acec5a9421a39f8cb445296444c5c98855b69e5e7a751` |
| `config.json` | `config.json` | 844 | `19447ad8c20d274f0644a6663af56286be98bd2d0e5f9472fcb318e04fcd6961` |
| `preprocessor_config.json` | `preprocessor_config.json` | 546 | `61a78fdd2c7ac17b54b6190c0f4cb23423192c535003d52528d01e318a47608b` |
| `quantize_config.json` | `quantize_config.json` | 912 | `ebbfe407578315cd38814ef0acdff9079805cd96af776f6e69e9ae91567288ad` |
| `tokenizer.json` | `tokenizer.json` | 439124 | `7dfbf1966ebf99d471c3796e9b457329d2b2182b817e144f1e904b957745c839` |
| `tokenizer_config.json` | `tokenizer_config.json` | 1315 | `38fbc894183595cc1168e36150251b2fb658197b3a49f6908cce88ae22acd52a` |
| `special_tokens_map.json` | `special_tokens_map.json` | 125 | `b6d346be366a7d1d48332dbc9fdf3bf8960b5d879522b7799ddba59e76237ee3` |
| `vocab.txt` | `vocab.txt` | 109540 | `45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c` |
| `README.md` | `README.md` | 1973 | `273183f3846fe3441aa7903b2479f0f07fea81272d24d03bed7f1f5c973b4f64` |

`model_quantized.onnx` 的 SHA-256 与 Hugging Face LFS oid 一致。tokenizer 文件为完整性而校验；T2 图像路径不需要中文分词器（ONNX 图是完整 ChineseCLIPModel，图像嵌入与 dummy 文本输入无关，探路已用两种不同 dummy 文本验证 `image_embeds` 最大绝对差为 0）。

### 1.2 许可证

- 上游代码仓库 `OFA-Sys/Chinese-CLIP` 的许可证为 **MIT**（`MIT-LICENSE.txt`，版权 2022–2023 OFA-Sys Team；GitHub license API 已验证）。
- 上游 HF 模型卡 `OFA-Sys/chinese-clip-vit-base-patch16` 与转换仓库 `Xenova/chinese-clip-vit-base-patch16` 的元数据 / README **没有显式声明权重许可证**；转换仓库没有单独 LICENSE 文件。
- 因此**不在缺乏法律确认的情况下对外宣称转换权重为 MIT**；权重不进入仓库，只在首次准备时下载并校验哈希。对外分发或再分发系统/模型缓存前，需要与上游确认权重和转换件的许可条款。

## 2. 模型加载与校验行为

- 默认 `mabang.ai.provider=chinese-clip`。应用启动时：
  1. 读取并解析仓库内固定 manifest；
  2. 校验模型目录中 9 个文件均存在、字节数一致、SHA-256 一致；
  3. 通过后创建单例 `OrtEnvironment` 与 `OrtSession`：`intra-op` 线程数默认 4（可配置）、`inter-op` 1、`ALL_OPT`，显式 `addCPU(true)`，不注册 CUDA/DirectML 等 GPU 执行提供方。
- 模型文件缺失 → `GET /api/ai/status` 返回 `available=false, unavailableCode=AI_MODEL_UNAVAILABLE`；检索 `POST /api/ai/image-search` 返回 **503** 同代码与中文恢复说明。
- 文件大小或 SHA-256 不一致 → `AI_MODEL_INTEGRITY_FAILED`（503）。ORT 在目标机加载失败同样显式不可用。
- **不会**在模型缺失/校验失败时回退到假向量、假候选或确定性替身；状态接口与检索都会明确报错，不返回 `skus`/`offers`。
- 启动预热（`AiIndexWarmup`）也遵循同一规则：模型不可用时只记录警告并跳过，不创建索引、不使用替身，也不阻断应用启动与只读页面；状态与检索继续返回明确错误。
- ONNX Runtime 版本固定在 `1.20.0`。技术探路在目标 Windows 机器上的实测：1.21–1.29 原生库初始化失败（`UnsatisfiedLinkError`），1.30.0/1.31.1/1.32.0 在 `OrtEnvironment.getEnvironment()` 原生崩溃（`msvcp140.dll`，`EXCEPTION_ACCESS_VIOLATION`）；1.20.0 可正常加载 CPU 推理。升级前必须在目标机做最小 smoke test（创建环境、加载模型、一次推理），不要升级系统驱动/运行库来绕过未经验证的版本问题。

## 3. 预处理与输出口径

严格按 `preprocessor_config.json`：

1. 解码为 RGB；透明图先铺白底（`Graphics2D.fillRect` 白色后 `drawImage`）；
2. bicubic **直接缩放到 224×224**（`do_resize=true`、`do_center_crop=false`，拉伸而非保持比例 + center crop）；
3. 逐像素 `(v/255 - mean[c]) / std[c]`，mean = `[0.48145466, 0.4578275, 0.40821073]`，std = `[0.26862954, 0.26130258, 0.27577711]`；
4. NCHW `float32 [1,3,224,224]`；`input_ids = [[0,2]]`（BERT `[CLS]`、`[SEP]`）、`attention_mask = [[1,1]]`；只请求输出 `image_embeds [1,512]`；
5. 对输出做 L2 归一化后存储；检索时余弦相似度 = 两个归一化向量的点积。

若更换 ONNX 导出、上游模型版本或图像缩放库，必须重新验证输入/输出名与形状以及真实质量门槛，不能沿用本报告结论。

## 4. 索引缓存、启动预热与重建

- 迁移 `V101__ai_image_search.sql`（ticket #3 独占 `V101`–`V119`，不修改 V1–V3）新增 `ai_index_state` 与 `ai_offer_embeddings`；只存货源嵌入向量（float32 小端 BLOB）、图片 SHA-256、pHash 与模型/预处理指纹，不存任何业务结果。
- **启动预热（默认开启）**：应用启动完成（Flyway 迁移与演示种子就绪）后，`AiIndexWarmup`（`ApplicationRunner`）调用 `AiIndexService.ensureIndex` 在第一个用户以图找货之前顺序推理 **119 张已缓存真实货源图**（约 12 秒），然后在一个事务内写入索引状态与向量行并缓存到 H2。`mabang.ai.warm-index-on-startup=true`（默认，环境变量 `MABANG_AI_WARM_INDEX_ON_STARTUP` 可覆盖）；离线运行只读 jar 内本地图片与本地模型，不要求外网。索引已是最新时幂等复用（只校验指纹/图片 SHA-256，不重复推理）。
- **确定性测试/浏览器测试 profile 显式关闭**（`application-test.yml`、`application-e2e.yml`、`application-capacity.yml` 中 `warm-index-on-startup=false`），避免每个测试上下文重复构建索引，保留“首次检索（或索引指纹/图片哈希变化后）按需构建并缓存”的兼容行为；需要验证启动预热的 `AiIndexStartupWarmupApiTest` 显式覆盖为 `true`。
- 启动预热失败（例如推理异常）会记录错误但不回退假向量；首次检索会重试构建，失败时回滚并保留旧索引，响应 `AI_INDEX_BUILD_FAILED`（503），不返回假候选。
- 索引指纹包含：索引 schema 版本、provider、modelId、model revision、权重 SHA-256、预处理版本、向量维度。另逐条比对 119 张图的当前 SHA-256 与已存 `image_sha256` 以及 offer 集合/总数；变化即重建。
- 运行时每次上传的查询图只做一次嵌入；不在每次查询时重算货源图向量。
- 缺失图片明确跳过：真实货源 `1043822428588` 的源 CDN 返回 404，未缓存、未使用替代图；索引状态与检索响应列出 `skippedOffers: [{offerId: "1043822428588", reason: "IMAGE_NOT_CACHED"}]`，索引覆盖 119/120。
- 重置缓存：删除演示 H2 数据文件（`npm run reset:demo`，先停后端）后重新启动/检索；或删除 `ai_index_state` 后重启。模型缓存可用脚本重新准备/校验：

```powershell
# 下载到默认 ./models/chinese-clip-vit-base-patch16（已在仓库 .gitignore 中）
npm run prepare:ai-model

# 或校验/使用已有本地缓存
node scripts/prepare-ai-model.mjs --target D:\mabang-model-cache\chinese-clip-vit-base-patch16 --verify-only
$env:MABANG_AI_MODEL_DIR = 'D:\mabang-model-cache\chinese-clip-vit-base-patch16'
```

真实模型下验证“干净演示库 + 首次查询已 warm”（临时文件型 H2，不触碰演示库；不含模型下载/进程冷启动）：

```powershell
$env:MABANG_AI_MODEL_DIR = 'D:\mabang-model-cache\chinese-clip-vit-base-patch16'
npm run build:backend
npm run verify:ai-index
```

脚本先轮询 `/api/ai/status` 确认 `index.state=READY`（119/120，发生在任何检索之前），再发起第一个 `POST /api/ai/image-search`，断言 `index.cacheHit=true` 且服务端 `latencyMs < 5000`；失败时非零退出。

## 5. 检索、阈值与证据

- 只允许**采购**角色调用 `POST /api/ai/image-search`（multipart 字段 `image`）；上传与检索只返回 AI 候选和证据，不创建内部 SKU、采购单、库存或财务记录。成功检索追加一条 `AI_IMAGE_SEARCH` 审计事件（操作人、角色、查询图 SHA-256、模型/阈值、Top 候选摘要、耗时、来源 `AI_SUGGESTION`）；越权尝试记录 `PERMISSION_DENIED_ACTION`（只读角色写拒绝仍由 T1 授权守卫记录 `PERMISSION_DENIED_WRITE`）。
- 每条候选返回：内部 SKU 候选（Top-5，SKU 分为其绑定货源分的最大值，附最佳命中货源、全部成员货源分数、绑定关系）与 1688 货源候选（Top-5，含真实标题、来源链接、本地图片、列表展示价、起订量是否缺失标识、供应商、频道、采集证据）。每个 SKU/货源均带 `dataSource` 标识（内部 SKU/分类为 `INTERNAL_CATALOG`，货源字段为 `REAL_1688_SNAPSHOT`，整体为 `AI_SUGGESTION`）。
- 余弦相似度低于阈值（默认 0.90）的候选标记 `reliable=false, reliabilityLabel="未可靠匹配"`；全部低于阈值时整体 `status="NO_RELIABLE_MATCH", statusLabel="未可靠匹配"`，但保留原始候选供人工核对，不强行给出确定 SKU。
- 同时计算 64-bit **pHash（pHash-DCT64）**：灰度 32×32 → 二维 DCT → 左上 8×8 低频系数 → 中位数二值化；候选返回 `phash`、与查询图的 `phashDistance`、`nearDuplicate`（默认 Hamming 距离 ≤10）与阈值说明。pHash 仅作近重复辅助证据，**不替代**余弦阈值判定和 `reliable` 标记。
- 上传/解码防护：
  - 仅接受内容识别为 JPEG/PNG/WebP 的图片，不信任扩展名或 Content-Type；
  - 默认文件上限 10 MB（`spring.servlet.multipart.max-file-size=10MB`、`mabang.ai.max-upload-bytes=10485760`），超限返回 422 `IMAGE_TOO_LARGE`；
  - 解码前用 `ImageReader.getWidth/getHeight` 检查声明尺寸，默认单边 ≤8192、总像素 ≤24,000,000，防解压炸弹；超限同样 `IMAGE_TOO_LARGE`（`details.limitType=DIMENSIONS`）；
  - 空文件 `EMPTY_IMAGE`、损坏/非图片 `INVALID_IMAGE`、不支持的图片格式 `UNSUPPORTED_IMAGE_FORMAT`、缺少字段 `IMAGE_REQUIRED`、非 multipart `INVALID_UPLOAD`，均为 422 `INPUT` 且不返回候选；
  - Tomcat `max-swallow-size=20MB`，确保超过 multipart 上限的上传能收到明确 422 而不是提前断连。
- 并发：最多 2 个并发检索许可（超时 30 秒后返回 503 `AI_BUSY`）；模型推理会话在进程内共享并串行执行；索引构建在单 JVM 内互斥，避免重复创建 session/索引。

## 6. 质量验证与回退

- 真实模型质量必须通过 `scripts/ai-quality-eval.mjs` 针对真实 `provider=chinese-clip` 服务运行并查看生成的 `docs/evaluation/T2-ai-image-search-quality.md`。门槛：5 个主图正向查询主内部 SKU 排名第 1且主货源进入前 3；至少 3 个相近杯子困难负例不被自动认定为主内部 SKU；**至少 1 个分布外探针**显示 `未可靠匹配`（OOD 为空不得真空通过）；每次响应的阈值/Top-K 与固定清单一致；119/120 索引覆盖；**首个用户查询前索引已由准备/启动预热**（所有查询 `index.cacheHit=true`，无懒建索引）；预热后单次服务端查询 < 5 秒。
- **lead 裁定（困难负例口径）**：困难负例是目录内真实的相近杯子 SKU，被模型正确识别为自身内部 SKU（甚至自身分数达到阈值）是允许的；门槛要求它们**不得被误判为主内部 SKU `SKU-0001`、主 SKU 不得排名第 1/达到阈值/被标为可靠、不得自动确认任何候选**。不要把自身正确匹配压成“未可靠匹配”，也不得降低模型或阈值；分布外探针仍必须整体为 `NO_RELIABLE_MATCH`。
- 真实模型不可用/校验失败/质量门槛不达标时不回退假匹配；应用报错，评测脚本退出码非零。**任何失败路径**（服务不可用、provider 非真实模型、模型缺失/校验失败、阈值/Top-K 不一致、正向/负例/OOD/预热门槛不满足、脚本/用例异常）都会生成或覆盖一份明确的 `FAIL` 报告（写明失败原因与当时模型/索引状态），再以非零码退出，不沿用旧 PASS 报告。
- 评测脚本回归测试：`npm run test:scripts`（`scripts/ai-quality-eval.test.mjs`，本地假 HTTP 服务）覆盖 PASS、服务不可用、模型不可用、provider 非真实模型、阈值/Top-K 不一致、OOD 为空、困难负例误判主 SKU、响应 Top-K 不一致与首个查询懒建索引（cacheHit=false）等失败路径，断言报告为明确 FAIL 且退出码非零。
- DINOv2 回退在技术探路中已验证可达标（阈值不同，必须单独校准为 0.85；预处理也不同，不能与 CLIP 索引混用）。T2 主模型 Chinese-CLIP 质量达标，因此本仓库**未启用** DINOv2 回退；若未来添加，必须显式配置模型选择、单独校准阈值并重建对应索引，禁止静默混用。
- 确定性测试替身：`mabang.ai.provider=deterministic` 仅用于业务 API 与浏览器测试；状态/响应中明确标注 `DETERMINISTIC_STANDIN`、`确定性测试替身（固定图片向量，仅测试/浏览器验证）`，不代表真实模型质量。业务测试与 e2e 配置显式设置该 provider，生产/演示默认仍为 `chinese-clip`。
- T15 浏览器主线需要上传真实主杯图的派生照片：确定性替身除主图外，还识别 `data/ai-eval/queries/` 中四个已记录正向查询（裁剪/压缩/旋转/亮度）的 SHA-256，并返回同一固定高相似向量（`AiImageSearchApiTest` 有 HTTP 回归）。这只扩展测试替身的固定样本集合，不改变真实 Chinese-CLIP 模型、阈值或质量评测结论。
