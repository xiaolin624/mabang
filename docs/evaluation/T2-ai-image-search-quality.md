# T2 本地 AI 以图找货质量报告（真实模型）

- 生成时间：2026-12-30 04:31:43（Asia/Shanghai）
- 评测脚本：`scripts/ai-quality-eval.mjs`（仅通过公开 HTTP 检索接口）
- 评测用例：`data/ai-eval/eval-cases.json`
- 服务：`http://127.0.0.1:18090` · 检索接口 `POST /api/ai/image-search`（multipart `image`）
- **总体结论：PASS**

## 1. 模型、数据与运行环境

| 项目 | 值 |
| --- | --- |
| 模型提供方 | CHINESE_CLIP · Chinese-CLIP ViT-B/16 量化 ONNX（本地 CPU） |
| 模型 ID | `Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx)` |
| 固定版本 / revision | `f26904860903e70e050b8f48255e5f48401816e9` |
| 权重 SHA-256 | `a2c2849329eafb24100acec5a9421a39f8cb445296444c5c98855b69e5e7a751` |
| 许可证 | 上游代码 MIT；HF 模型卡与 Xenova 转换卡未显式声明权重许可证 |
| 许可证说明 | OFA-Sys/Chinese-CLIP 代码仓库为 MIT。HF 模型卡与 Xenova 转换卡未显式声明权重许可证；权重不随仓库分发，对外分发/再分发前需与上游确认。 |
| 运行时 / 向量维度 | ONNX Runtime Java (CPU) 1.20.0 · 512 维 · CPU |
| 预处理版本 | `chinese-clip-v1-direct224-rgb-white-bicubic-clip-mean-std` |
| 判定阈值 / Top-K | 0.9 / 5 |
| 嵌入索引 | READY · 119/120 条货源 · 跳过 1043822428588 · 首次构建 14179 ms · 构建于 2026-12-30T04:31:37.612+08:00 |
| 索引指纹 | `a062d196f01b32a6a7e34ffb4cfb217b9cae320b186554e37df26e8a9f9b5be0` |
| 执行环境 | win32 10.0.26300 · 11th Gen Intel(R) Core(TM) i5-11400H @ 2.70GHz · 12 逻辑核 · 内存 16219.3 MB · Node v24.13.0 |
| JVM | Java 21.0.9（Oracle Corporation）· 可用处理器 12 · 最大堆 4056.0 MB |
| JVM 堆使用（评测前后） | 88.4 MB → 178.8 MB |
| 进程工作集（评测前后） | 793.1 MB → 839.6 MB · 私有字节 904.6 MB → 948.0 MB |

## 2. 验收门槛

| 门槛 | 结果 | 证据 |
| --- | --- | --- |
| 使用真实本地 Chinese-CLIP 模型（CPU/ONNX Runtime，权重不随仓库分发） | PASS | Chinese-CLIP ViT-B/16 量化 ONNX（本地 CPU） · ONNX Runtime Java (CPU) 1.20.0 |
| 可靠阈值与固定清单一致（0.90）且 Top-K=5 | PASS | threshold=0.9 · topK=5 |
| 每次检索响应的可靠阈值与 Top-K 与清单一致（0.90 / 5） | PASS | 全部 10 次响应一致 |
| 5 个主图正向查询：主内部 SKU 均排名第 1，主货源均进入 1688 货源前 3（5/5） | PASS | 见第 3 节 |
| 困难负例不被自动匹配为主内部 SKU（4/4，至少 3 个） | PASS | 见第 4 节 |
| 分布外探针明确显示未可靠匹配（1/1，至少 1 个） | PASS | 见第 5 节 |
| 索引覆盖 119/120 条真实货源，缺失源图 1043822428588 明确跳过且未使用替代图 | PASS | indexedOffers=119 · totalOffers=120 · skipped=1043822428588 |
| 索引在首个用户查询前已由准备/启动预热构建并缓存（无懒建索引） | PASS | 首个查询 index.cacheHit=true · 冷建用例=无 |
| 预热后单次查询服务端耗时 < 5000 ms（最大 352 ms，n=10） | PASS | mean=309.1 ms · median=312 ms · p95=352 ms |

## 3. 正向查询（主杯子主图 + 四种派生查询）

| 查询 | Top-1 SKU（分数） | 主 SKU 排名/分数 | 主货源排名/分数 | 整体状态 | 服务端 ms | 端到端 ms | 结果 |
| --- | --- | --- | --- | --- | ---: | ---: | --- |
| `pos-original` | SKU-0001 (1.0000) | 1 / 1.0000 | 1 / 1.0000 | RELIABLE_MATCH | 352 | 458 | PASS |
| `pos-crop` | SKU-0001 (0.9641) | 1 / 0.9641 | 1 / 0.9641 | RELIABLE_MATCH | 313 | 335 | PASS |
| `pos-compress` | SKU-0001 (0.9667) | 1 / 0.9667 | 1 / 0.9667 | RELIABLE_MATCH | 312 | 329 | PASS |
| `pos-rotate` | SKU-0001 (0.9617) | 1 / 0.9617 | 1 / 0.9617 | RELIABLE_MATCH | 339 | 390 | PASS |
| `pos-bright` | SKU-0001 (0.9741) | 1 / 0.9741 | 1 / 0.9741 | RELIABLE_MATCH | 332 | 359 | PASS |

## 4. 困难负例（不得被自动匹配为主内部 SKU）

这些查询图来自目录中真实的相近杯子货源；它们被正确识别为自身内部 SKU 是允许的（不得因此压低或改成未可靠匹配），门槛要求是**不得被系统自动认定为主内部 SKU `SKU-0001`**，主内部 SKU 的相似分低于 0.90，且任何候选都不会被自动确认（仍需采购人工核对）。

| 查询 | Top-1 SKU（分数） | 自身 SKU 是否 Top-1 | 主 SKU 排名/分数 | 主 SKU 可靠性 | 整体状态 | 结果 |
| --- | --- | --- | --- | --- | --- | --- |
| `neg-969623261577` | SKU-0022 (1.0000) | 是 | 2 / 0.8399 | false | RELIABLE_MATCH | PASS |
| `neg-840996147511` | SKU-0025 (1.0000) | 是 | 2 / 0.7982 | false | RELIABLE_MATCH | PASS |
| `neg-1055616237628` | SKU-0035 (1.0000) | 是 | 3 / 0.7681 | false | RELIABLE_MATCH | PASS |
| `neg-979920145151` | SKU-0047 (1.0000) | 是 | 2 / 0.8822 | false | RELIABLE_MATCH | PASS |

## 5. 分布外探针（必须未可靠匹配）

| 查询 | Top-1 SKU（分数） | 整体状态 | reliableMatch | 结果 |
| --- | --- | --- | --- | --- |
| `ood-noise-gray` | SKU-0095 (0.7104) | NO_RELIABLE_MATCH | false | PASS |

## 6. 性能与内存

- 本次评测期间索引已就绪（无新建索引）；服务端记录的索引构建耗时 14179 ms。
- 预热后（`index.cacheHit=true` 的 10 次查询）服务端耗时：mean 309.1 ms、median 312 ms、p95 352 ms、max 352 ms（目标 < 5000 ms）。
- 同一批查询端到端（含 Node fetch 与 multipart 上传）：mean 339.3 ms、median 329 ms、p95 458 ms、max 458 ms。
- 内存：JVM 堆使用 88.4 MB → 178.8 MB（最大堆 4056.0 MB）；进程工作集 793.1 MB → 839.6 MB。

## 7. 逐查询 Top-3 与证据

### `pos-original` · positive · PASS

- 说明：主杯子主图原图（仓库内缓存的真实货源图，未修改）
- 查询图：`backend/src/main/resources/static/images/1688/962583634459.jpg` · 228370 字节 · SHA-256 `bb116f645439dcf57a80e69eb5016a37cbcdd588cd478641530f5313e3c646ba` · 1920×1920 JPEG · pHash `991b4c57b09366d5`
- Top-3 内部 SKU：`SKU-0001` (1.0000，可靠) > `SKU-0040` (0.8839，未可靠) > `SKU-0047` (0.8822，未可靠)
- Top-3 1688 货源：`962583634459` (1.0000，可靠) > `1055156460227` (0.9156，可靠) > `1080236710938` (0.8897，未可靠)
- 主内部 SKU SKU-0001：排名 1 · 分数 1.0000 · reliable=true
- 主货源 962583634459：排名 1 · 分数 1.0000 · reliable=true
- Top-1 货源证据：余弦 1.0000（阈值 0.9000）· pHash `991b4c57b09366d5` · Hamming 距离 0 · 近重复阈值 ≤10 → 近重复信号（仅辅助证据）
- Top-1 货源真实字段：标题「316不锈钢浮球吸管保温杯女高颜值便携提绳卡通可爱便携水杯定制」· 列表价 13.80 CNY · 起订量 50个起订 · 供应商 永康市璟航工贸有限公司 · 来源 https://detail.1688.com/offer/962583634459.html
- 耗时与索引：服务端 latencyMs=352、端到端 458 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `pos-crop` · positive · PASS

- 说明：由主图派生：中心 70% 方形裁剪（box 288,288–1632,1632；JPEG q95）
- 查询图：`data/ai-eval/queries/pos-crop.jpg` · 215391 字节 · SHA-256 `75395f4ce277fb019a94b2db3d9885272b05d68c07d87a4137ed41a6ec762397` · 1344×1344 JPEG · pHash `0e1ce486131befe5`
- Top-3 内部 SKU：`SKU-0001` (0.9641，可靠) > `SKU-0040` (0.8795，未可靠) > `SKU-0047` (0.8719，未可靠)
- Top-3 1688 货源：`962583634459` (0.9641，可靠) > `1055156460227` (0.9130，可靠) > `1080236710938` (0.8892，未可靠)
- 主内部 SKU SKU-0001：排名 1 · 分数 0.9641 · reliable=true
- 主货源 962583634459：排名 1 · 分数 0.9641 · reliable=true
- Top-1 货源证据：余弦 0.9641（阈值 0.9000）· pHash `991b4c57b09366d5` · Hamming 距离 26 · 近重复阈值 ≤10 → 非近重复（仅辅助证据）
- Top-1 货源真实字段：标题「316不锈钢浮球吸管保温杯女高颜值便携提绳卡通可爱便携水杯定制」· 列表价 13.80 CNY · 起订量 50个起订 · 供应商 永康市璟航工贸有限公司 · 来源 https://detail.1688.com/offer/962583634459.html
- 耗时与索引：服务端 latencyMs=313、端到端 335 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `pos-compress` · positive · PASS

- 说明：由主图派生：保持 1920×1920，JPEG 重编码 q30
- 查询图：`data/ai-eval/queries/pos-compress.jpg` · 87585 字节 · SHA-256 `607db17ae9b03f782728b06781bb47670feb135c857a9251f8955dec02cc5370` · 1920×1920 JPEG · pHash `991b4c57b09366d5`
- Top-3 内部 SKU：`SKU-0001` (0.9667，可靠) > `SKU-0040` (0.8731，未可靠) > `SKU-0047` (0.8511，未可靠)
- Top-3 1688 货源：`962583634459` (0.9667，可靠) > `1055156460227` (0.9027，可靠) > `1080236710938` (0.8797，未可靠)
- 主内部 SKU SKU-0001：排名 1 · 分数 0.9667 · reliable=true
- 主货源 962583634459：排名 1 · 分数 0.9667 · reliable=true
- Top-1 货源证据：余弦 0.9667（阈值 0.9000）· pHash `991b4c57b09366d5` · Hamming 距离 0 · 近重复阈值 ≤10 → 近重复信号（仅辅助证据）
- Top-1 货源真实字段：标题「316不锈钢浮球吸管保温杯女高颜值便携提绳卡通可爱便携水杯定制」· 列表价 13.80 CNY · 起订量 50个起订 · 供应商 永康市璟航工贸有限公司 · 来源 https://detail.1688.com/offer/962583634459.html
- 耗时与索引：服务端 latencyMs=312、端到端 329 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `pos-rotate` · positive · PASS

- 说明：由主图派生：逆时针 +8° bicubic、expand，JPEG q92
- 查询图：`data/ai-eval/queries/pos-rotate.jpg` · 433252 字节 · SHA-256 `2775d1bd915f5eed9b075dd04162472b3e4905b2b5b1189aa4a7590c69908f26` · 2170×2170 JPEG · pHash `b38c0f64f89356a5`
- Top-3 内部 SKU：`SKU-0001` (0.9617，可靠) > `SKU-0040` (0.8844，未可靠) > `SKU-0047` (0.8666，未可靠)
- Top-3 1688 货源：`962583634459` (0.9617，可靠) > `1055156460227` (0.9023，可靠) > `1077884493434` (0.8844，未可靠)
- 主内部 SKU SKU-0001：排名 1 · 分数 0.9617 · reliable=true
- 主货源 962583634459：排名 1 · 分数 0.9617 · reliable=true
- Top-1 货源证据：余弦 0.9617（阈值 0.9000）· pHash `991b4c57b09366d5` · Hamming 距离 22 · 近重复阈值 ≤10 → 非近重复（仅辅助证据）
- Top-1 货源真实字段：标题「316不锈钢浮球吸管保温杯女高颜值便携提绳卡通可爱便携水杯定制」· 列表价 13.80 CNY · 起订量 50个起订 · 供应商 永康市璟航工贸有限公司 · 来源 https://detail.1688.com/offer/962583634459.html
- 耗时与索引：服务端 latencyMs=339、端到端 390 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `pos-bright` · positive · PASS

- 说明：由主图派生：亮度 ×1.25，JPEG q92
- 查询图：`data/ai-eval/queries/pos-bright.jpg` · 286471 字节 · SHA-256 `11d114a6e2b5e942ece2f303091643c72529abb2969563788887e71ad3226f6d` · 1920×1920 JPEG · pHash `991b4c53b0936ed5`
- Top-3 内部 SKU：`SKU-0001` (0.9741，可靠) > `SKU-0047` (0.8862，未可靠) > `SKU-0040` (0.8715，未可靠)
- Top-3 1688 货源：`962583634459` (0.9741，可靠) > `1055156460227` (0.9053，可靠) > `1080236710938` (0.8868，未可靠)
- 主内部 SKU SKU-0001：排名 1 · 分数 0.9741 · reliable=true
- 主货源 962583634459：排名 1 · 分数 0.9741 · reliable=true
- Top-1 货源证据：余弦 0.9741（阈值 0.9000）· pHash `991b4c57b09366d5` · Hamming 距离 2 · 近重复阈值 ≤10 → 近重复信号（仅辅助证据）
- Top-1 货源真实字段：标题「316不锈钢浮球吸管保温杯女高颜值便携提绳卡通可爱便携水杯定制」· 列表价 13.80 CNY · 起订量 50个起订 · 供应商 永康市璟航工贸有限公司 · 来源 https://detail.1688.com/offer/962583634459.html
- 耗时与索引：服务端 latencyMs=332、端到端 359 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `neg-969623261577` · negative · PASS

- 说明：困难负例：真实 1688 卡通吸管保温杯，外形/颜色与主杯子相近
- 查询图：`backend/src/main/resources/static/images/1688/969623261577.jpg` · 170449 字节 · SHA-256 `73763d8ba8cfc98f034a3a03666a3564845b6a50fd00a96c1856c66ea00cc813` · 800×800 JPEG · pHash `264fb20766b912f3`
- Top-3 内部 SKU：`SKU-0022` (1.0000，可靠) > `SKU-0001` (0.8399，未可靠) > `SKU-0016` (0.8123，未可靠)
- Top-3 1688 货源：`969623261577` (1.0000，可靠) > `962583634459` (0.8399，未可靠) > `1055156460227` (0.8389，未可靠)
- 主内部 SKU SKU-0001：排名 2 · 分数 0.8399 · reliable=false
- 主货源 962583634459：排名 2 · 分数 0.8399 · reliable=false
- Top-1 货源证据：余弦 1.0000（阈值 0.9000）· pHash `264fb20766b912f3` · Hamming 距离 0 · 近重复阈值 ≤10 → 近重复信号（仅辅助证据）
- Top-1 货源真实字段：标题「正版巨无霸吸管杯卡通防摔保温杯蜡笔小新可爱高颜值大容量冰霸杯」· 列表价 45.90 CNY · 起订量 1个起订 · 供应商 长沙上云科技有限公司 · 来源 https://detail.1688.com/offer/969623261577.html
- 耗时与索引：服务端 latencyMs=290、端到端 307 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `neg-840996147511` · negative · PASS

- 说明：困难负例：真实 1688 联名保温杯，外形/颜色与主杯子相近
- 查询图：`backend/src/main/resources/static/images/1688/840996147511.jpg` · 120395 字节 · SHA-256 `710ce2f3a1beb17bd2806c97276e1fe1cbab66f1e54f232279a627445ee7b50a` · 800×800 JPEG · pHash `865329c7b2ad4d53`
- Top-3 内部 SKU：`SKU-0025` (1.0000，可靠) > `SKU-0001` (0.7982，未可靠) > `SKU-0016` (0.7655，未可靠)
- Top-3 1688 货源：`840996147511` (1.0000，可靠) > `962583634459` (0.7982，未可靠) > `1014650839827` (0.7655，未可靠)
- 主内部 SKU SKU-0001：排名 2 · 分数 0.7982 · reliable=false
- 主货源 962583634459：排名 2 · 分数 0.7982 · reliable=false
- Top-1 货源证据：余弦 1.0000（阈值 0.9000）· pHash `865329c7b2ad4d53` · Hamming 距离 0 · 近重复阈值 ≤10 → 近重复信号（仅辅助证据）
- Top-1 货源真实字段：标题「hellokitty联名保温杯女咖啡杯高颜值生日礼物大容量吸管水杯夏天」· 列表价 69.00 CNY · 起订量 1件起订 · 供应商 永康市云兮电子商务商行 · 来源 https://detail.1688.com/offer/840996147511.html
- 耗时与索引：服务端 latencyMs=280、端到端 297 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `neg-1055616237628` · negative · PASS

- 说明：困难负例：真实 1688 儿童保温吸管杯，外形/颜色与主杯子相近
- 查询图：`backend/src/main/resources/static/images/1688/1055616237628.jpg` · 135399 字节 · SHA-256 `6a113e420e8da1dd938f8e8007961469137e0a7a66df43ebbd09aa756757dcc0` · 800×800 JPEG · pHash `56a8d3b47902d5ab`
- Top-3 内部 SKU：`SKU-0035` (1.0000，可靠) > `SKU-0092` (0.7783，未可靠) > `SKU-0001` (0.7681，未可靠)
- Top-3 1688 货源：`1055616237628` (1.0000，可靠) > `1051434884141` (0.7783，未可靠) > `962583634459` (0.7681，未可靠)
- 主内部 SKU SKU-0001：排名 3 · 分数 0.7681 · reliable=false
- 主货源 962583634459：排名 3 · 分数 0.7681 · reliable=false
- Top-1 货源证据：余弦 1.0000（阈值 0.9000）· pHash `56a8d3b47902d5ab` · Hamming 距离 0 · 近重复阈值 ≤10 → 近重复信号（仅辅助证据）
- Top-1 货源真实字段：标题「保温杯女2026新款高颜值食品级316儿童水杯上学专用学生可爱杯子」· 列表价 26.80 CNY · 起订量 1个起订 · 供应商 义乌市岸安家居用品有限公司 · 来源 https://detail.1688.com/offer/1055616237628.html
- 耗时与索引：服务端 latencyMs=283、端到端 299 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `neg-979920145151` · negative · PASS

- 说明：困难负例：真实 1688 斜挎保温吸管杯，对主 SKU 相似分最高的干扰项
- 查询图：`backend/src/main/resources/static/images/1688/979920145151.jpg` · 151521 字节 · SHA-256 `984ee5333c88831de69cc7d46d5522fdd1ca6cfbfe0795a4ad6ccad6e8f762cd` · 800×800 JPEG · pHash `ad5646332d9e85a9`
- Top-3 内部 SKU：`SKU-0047` (1.0000，可靠) > `SKU-0001` (0.8822，未可靠) > `SKU-0015` (0.8470，未可靠)
- Top-3 1688 货源：`979920145151` (1.0000，可靠) > `962583634459` (0.8822，未可靠) > `894410653100` (0.8470，未可靠)
- 主内部 SKU SKU-0001：排名 2 · 分数 0.8822 · reliable=false
- 主货源 962583634459：排名 2 · 分数 0.8822 · reliable=false
- Top-1 货源证据：余弦 1.0000（阈值 0.9000）· pHash `ad5646332d9e85a9` · Hamming 距离 0 · 近重复阈值 ≤10 → 近重复信号（仅辅助证据）
- Top-1 货源真实字段：标题「FAKKAN 吸管斜挎保温杯 卡通简约 轻氧学训保温杯 316不锈钢480ml」· 列表价 26.99 CNY · 起订量 2个起订 · 供应商 新能供应链(海口)有限公司 · 来源 https://detail.1688.com/offer/979920145151.html
- 耗时与索引：服务端 latencyMs=303、端到端 318 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

### `ood-noise-gray` · ood · PASS

- 说明：分布外探针：合成 512×512 中性噪声，非商品图，应显示未可靠匹配
- 查询图：`data/ai-eval/queries/ood-noise-gray.jpg` · 58602 字节 · SHA-256 `128d337824abbf4945834aef7543abdebcb9cf4c52aa92d28becd36732237488` · 512×512 JPEG · pHash `ce7e0496fa05461f`
- Top-3 内部 SKU：`SKU-0095` (0.7104，未可靠) > `SKU-0097` (0.6900，未可靠) > `SKU-0096` (0.6605，未可靠)
- Top-3 1688 货源：`991507583919` (0.7104，未可靠) > `978186184166` (0.6900，未可靠) > `962554411075` (0.6605，未可靠)
- 主内部 SKU SKU-0001：未进入 Top-5（分数低于 Top-5 门槛）
- 主货源 962583634459：未进入 Top-5
- Top-1 货源证据：余弦 0.7104（阈值 0.9000）· pHash `5958e6934e09b1e7` · Hamming 距离 32 · 近重复阈值 ≤10 → 非近重复（仅辅助证据）
- Top-1 货源真实字段：标题「跨境新款10mm双面四叶草项链  女简约18K金百搭手饰设计高级」· 列表价 7.00 CNY · 起订量 1PCS起订 · 供应商 东莞市丽升五金饰品有限公司 · 来源 https://detail.1688.com/offer/991507583919.html
- 耗时与索引：服务端 latencyMs=287、端到端 301 ms；`index.cacheHit=true`、本次构建 14179 ms；模型 Xenova/chinese-clip-vit-base-patch16 (onnx/model_quantized.onnx) @ `f26904860903e70e050b8f48255e5f48401816e9`
- 失败原因：无

## 8. 失败样例

无。所有正向查询、困难负例、分布外探针与运行门槛均通过。

## 9. 风险与限制

- 阈值 0.90 只在主杯子 + 少量相近杯子困难负例 + 一个分布外噪声探针上校准；未覆盖服装、灯具、饰品等全部 117 个内部 SKU，其他品类的漏报/误报率需要在真实业务样本上重新评估。
- 困难负例命中自身内部 SKU 属于正确识别；本报告的门槛只要求它们不被自动认定为主内部 SKU `SKU-0001`，不要求所有候选都低于阈值，也不自动确认任何候选（所有候选仍需采购人工确认）。
- 真实源图 `1043822428588` 在 CDN 返回 404，未缓存、未使用替代图；索引明确为 119/120，该货源不会出现在候选中。
- pHash 是近重复辅助证据，不替代余弦相似度阈值；裁剪/压缩等派生图的 pHash 距离可能较大（本报告逐条记录）。
- 模型权重不随仓库分发；Chinese-CLIP 上游代码为 MIT，但 HF 权重卡与 Xenova 转换卡未显式声明权重许可证，对外分发/再分发前需与上游确认。
- 业务 API 与浏览器测试使用确定性 AI 替身（固定向量），只验证接口契约、权限、审计与 UI，不代表真实模型质量；真实质量以本报告为准。
- ONNX Runtime 固定 1.20.0；本机测试过 1.21–1.32 原生加载失败/崩溃，升级前须在目标机重新做最小 smoke test。

## 10. 复现命令

以下命令在仓库根目录执行（Windows PowerShell；其他平台把环境变量改为 shell 语法即可）：

```powershell
# 1) 首次准备模型：从固定 Hugging Face revision 下载到 ./models 并逐个校验 SHA-256
npm run prepare:ai-model
# 也可以直接使用已校验的本地缓存：
$env:MABANG_AI_MODEL_DIR = 'D:\mabang-model-cache\chinese-clip-vit-base-patch16'

# 2) 构建前端与后端（生成 backend/target/mabang-backend.jar）
npm run build

# 3) 以真实模型启动本地服务（使用内存 H2，不触碰演示库与外部网络）
$env:MABANG_AI_PROVIDER = 'chinese-clip'
$env:SERVER_PORT = '18090'
java -jar backend/target/mabang-backend.jar '--spring.datasource.url=jdbc:h2:mem:mabang-ai-eval;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE'
# 记下该 java 进程 PID（或者用 --server-pid 省略进程工作集采样）

# 4) 另开一个终端运行同一 HTTP 检索接口的质量评测并生成本报告
node scripts/ai-quality-eval.mjs --base-url http://127.0.0.1:18090 --server-pid <JAVA_PID> --report docs/evaluation/T2-ai-image-search-quality.md
```

说明：应用启动（准备/起始流程）时预热会顺序推理 119 张已缓存真实货源图并写入索引缓存（目标机约 12 秒），用户首个查询应为已预热缓存（目标 < 5 秒）；脚本退出码 0 仅表示所有门槛通过，任何失败都会覆盖本报告为明确 FAIL。

