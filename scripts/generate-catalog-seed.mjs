#!/usr/bin/env node
/**
 * 从真实 1688 快照生成确定性目录种子 SQL（V3__seed_catalog.sql）。
 *
 * 规则（来自规格）：
 * - 120 条真实货源 -> 117 个内部 SKU：
 *   - 4 个杯子货源归入主内部 SKU「客户定制款 316 不锈钢卡通吸管保温杯」，主货源 962583634459；
 *   - 其余 116 条货源各形成一个内部 SKU。
 * - 供应商名称取自快照；平台年限缺失保持 NULL，不推断。
 * - 起订量缺失保持 NULL 与原始文案，不推断；分类是本系统内部整理的字段，不冒充 1688 分类。
 *
 * 用法：node scripts/generate-catalog-seed.mjs
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const snapshotFile = path.join(root, 'data', 'snapshots', '1688-offers.json');
const outFile = path.join(root, 'backend', 'src', 'main', 'resources', 'db', 'migration', 'V3__seed_catalog.sql');

const snapshot = JSON.parse(fs.readFileSync(snapshotFile, 'utf8'));
const offers = snapshot.offers;

const MAIN_OFFER_IDS = ['962583634459', '1055156460227', '1080236710938', '1091495901844'];
const MAIN_SKU_CODE = 'SKU-0001';
const MAIN_SKU_NAME = '客户定制款 316 不锈钢卡通吸管保温杯';
const MAIN_CATEGORY = '杯壶水具';

/** 本系统内部整理的分类规则；不是 1688 分类。 */
function classify(title) {
  if (/灯|照明/.test(title)) return '灯具照明';
  if (/炉|煎锅|生煎/.test(title)) return '厨房电器';
  if (/杯|壶/.test(title)) return '杯壶水具';
  if (/鞋/.test(title)) return '鞋履';
  if (/帽/.test(title)) return '帽饰';
  if (/袜|内裤|内衣|文胸|家居服|睡衣|情趣/.test(title)) return '内衣家居';
  if (/项链|吊坠|首饰|链|饰品|挂件|手饰/.test(title)) return '首饰配件';
  if (/裙|裤|T恤|t恤|衬衫|毛衣|上衣|针织|打底|衫/.test(title)) return '女装';
  return '其他';
}

function q(value) {
  if (value === null || value === undefined) return 'NULL';
  if (typeof value === 'number') return Number.isFinite(value) ? String(value) : 'NULL';
  if (typeof value === 'boolean') return value ? 'TRUE' : 'FALSE';
  return `'${String(value).replaceAll("'", "''")}'`;
}

function row(values) {
  return `(${values.map(q).join(', ')})`;
}

function insert(table, columns, rows) {
  if (rows.length === 0) return '';
  return `INSERT INTO ${table} (${columns.join(', ')}) VALUES\n${rows.map(row).join(',\n')};\n`;
}

if (!Array.isArray(offers) || offers.length !== 120) {
  throw new Error(`期望 120 条真实货源，实际 ${offers?.length ?? 0}`);
}
if (new Set(offers.map((offer) => offer.offerId)).size !== offers.length) {
  throw new Error('快照中存在重复的平台商品标识');
}
const byId = new Map(offers.map((offer) => [offer.offerId, offer]));
for (const id of MAIN_OFFER_IDS) {
  if (!byId.has(id)) throw new Error(`主内部 SKU 的货源不存在：${id}`);
}
const missingMoq = offers.filter((offer) => offer.moqQuantity === null);
if (missingMoq.length !== 10) {
  throw new Error(`期望 10 条缺失起订量的货源，实际 ${missingMoq.length}`);
}

// 供应商：按首次出现顺序稳定编号。
const supplierNames = [];
for (const offer of offers) {
  if (!supplierNames.includes(offer.supplier.name)) supplierNames.push(offer.supplier.name);
}
const supplierIdByName = new Map(supplierNames.map((name, index) => [name, `SUP-${String(index + 1).padStart(4, '0')}`]));

// 内部 SKU：主内部 SKU 为 SKU-0001；其余 116 条货源按快照顺序为 SKU-0002..SKU-0117。
const skuPlans = [
  {
    skuCode: MAIN_SKU_CODE,
    name: MAIN_SKU_NAME,
    category: MAIN_CATEGORY,
    isMain: true,
    offers: MAIN_OFFER_IDS,
    primaryOfferId: MAIN_OFFER_IDS[0],
  },
];
let nextSkuNumber = 2;
for (const offer of offers) {
  if (MAIN_OFFER_IDS.includes(offer.offerId)) continue;
  skuPlans.push({
    skuCode: `SKU-${String(nextSkuNumber).padStart(4, '0')}`,
    name: offer.title,
    category: classify(offer.title),
    isMain: false,
    offers: [offer.offerId],
    primaryOfferId: offer.offerId,
  });
  nextSkuNumber += 1;
}
if (skuPlans.length !== 117) throw new Error(`期望 117 个内部 SKU，实际 ${skuPlans.length}`);
const boundOffers = skuPlans.reduce((sum, sku) => sum + sku.offers.length, 0);
if (boundOffers !== 120) throw new Error(`期望 120 条货源绑定，实际 ${boundOffers}`);

const lines = [];
lines.push('-- 本文件由 scripts/generate-catalog-seed.mjs 从 data/snapshots/1688-offers.json 生成。');
lines.push(`-- 快照 ID：${snapshot.snapshotId}；采集时间：${snapshot.capturedAt}；货源：${offers.length} 条。`);
lines.push('-- 请勿手工修改；快照或种子规则变化后重新运行生成脚本。');
lines.push('-- 数据口径：价格与起订量为 1688 列表展示口径；起订量缺失保持 NULL 与原始文案。');
lines.push('');

lines.push(
  insert(
    'snapshots',
    ['snapshot_id', 'platform', 'source_kind', 'captured_at', 'offer_count', 'caveats_json', 'data_source'],
    [
      [
        snapshot.snapshotId,
        snapshot.platform,
        snapshot.sourceKind,
        snapshot.capturedAt,
        snapshot.offerCount,
        JSON.stringify(snapshot.caveats),
        'REAL_1688_SNAPSHOT',
      ],
    ],
  ),
);

lines.push(
  insert(
    'snapshot_sources',
    [
      'snapshot_id',
      'source_file',
      'sha256',
      'channel_keyword',
      'channel_url',
      'captured_at',
      'card_count',
      'parsed_count',
      'duplicate_count',
      'note',
    ],
    snapshot.sourceSummaries.map((source) => [
      snapshot.snapshotId,
      source.file,
      source.sha256,
      source.channelKeyword,
      source.channelUrl,
      source.capturedAt,
      source.cardCount,
      source.parsedCount,
      source.duplicateCount,
      source.note ?? null,
    ]),
  ),
);

lines.push(
  insert(
    'suppliers',
    ['supplier_id', 'name', 'data_source'],
    supplierNames.map((name) => [supplierIdByName.get(name), name, 'REAL_1688_SNAPSHOT']),
  ),
);

lines.push(
  insert(
    'internal_skus',
    ['sku_code', 'name', 'category', 'category_source', 'is_main_sku', 'data_source', 'display_order'],
    skuPlans.map((sku, index) => [
      sku.skuCode,
      sku.name,
      sku.category,
      'INTERNAL_CATALOG',
      sku.isMain,
      'INTERNAL_CATALOG',
      index + 1,
    ]),
  ),
);

lines.push(
  insert(
    'offers',
    [
      'offer_id',
      'snapshot_id',
      'platform',
      'title',
      'source_url',
      'image_url',
      'list_price',
      'currency',
      'moq_text',
      'moq_quantity',
      'moq_unit',
      'supplier_id',
      'supplier_years_on_platform',
      'service_tags_json',
      'channel_keyword',
      'channel_url',
      'captured_at',
      'raw_file',
      'raw_sha256',
      'extraction',
      'data_source',
      'active_for_new_purchase',
      'display_order',
    ],
    offers.map((offer, index) => [
      offer.offerId,
      snapshot.snapshotId,
      offer.platform,
      offer.title,
      offer.url,
      offer.imageUrl,
      offer.listPrice,
      offer.currency,
      offer.moqText ?? null,
      offer.moqQuantity,
      offer.moqUnit,
      supplierIdByName.get(offer.supplier.name),
      offer.supplier.yearsOnPlatform,
      JSON.stringify(offer.serviceTags ?? []),
      offer.channel.keyword,
      offer.channel.url,
      offer.provenance.capturedAt,
      offer.provenance.rawFile,
      offer.provenance.rawSha256,
      offer.provenance.extraction,
      'REAL_1688_SNAPSHOT',
      true,
      index + 1,
    ]),
  ),
);

const bindingRows = [];
for (const sku of skuPlans) {
  for (const offerId of sku.offers) {
    bindingRows.push([sku.skuCode, offerId, offerId === sku.primaryOfferId]);
  }
}
lines.push(insert('sku_offer_bindings', ['sku_code', 'offer_id', 'is_primary'], bindingRows));

fs.mkdirSync(path.dirname(outFile), { recursive: true });
fs.writeFileSync(outFile, `${lines.join('\n')}\n`, 'utf8');

const categoryCounts = {};
for (const sku of skuPlans) categoryCounts[sku.category] = (categoryCounts[sku.category] ?? 0) + 1;
console.log(
  JSON.stringify(
    {
      output: path.relative(root, outFile).replaceAll('\\', '/'),
      offers: offers.length,
      internalSkus: skuPlans.length,
      mainSkuOffers: MAIN_OFFER_IDS.length,
      suppliers: supplierNames.length,
      missingMoq: missingMoq.length,
      missingYears: offers.filter((offer) => offer.supplier.yearsOnPlatform === null).length,
      categories: categoryCounts,
    },
    null,
    2,
  ),
);
