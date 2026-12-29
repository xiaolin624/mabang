import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const rawDir = path.join(root, 'data', 'raw', '1688');
const outFile = path.join(root, 'data', 'snapshots', '1688-offers.json');

const sources = [
  {
    file: 'chanpin-B1A3CEF1B1AD.html',
    channelKeyword: '保务杯',
    channelUrl: 'https://www.1688.com/chanpin/-B1A3CEF1B1AD.html',
    capturedAt: '2026-12-29T18:02:53+08:00',
    note: '抓取时关键词是 GBK 编码笔误“保务杯”；页面商品与卡片数据均为 1688 实际返回。',
  },
  {
    file: 'chanpin-C5AEC5AE.html',
    channelKeyword: '女女',
    channelUrl: 'https://www.1688.com/chanpin/-C5AEC5AE.html',
    capturedAt: '2026-12-29T18:02:55+08:00',
    note: '抓取时关键词是 GBK 编码笔误“女女”；页面商品与卡片数据均为 1688 实际返回。',
  },
];

function decodeHtml(value) {
  return value
    .replace(/&#x([0-9a-f]+);/gi, (_, hex) => String.fromCodePoint(Number.parseInt(hex, 16)))
    .replace(/&#(\d+);/g, (_, dec) => String.fromCodePoint(Number.parseInt(dec, 10)))
    .replace(/&quot;/g, '"')
    .replace(/&#39;|&apos;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&');
}

function parseMoq(text) {
  const normalized = text.trim();
  const match = normalized.match(/^(\d+)\s*(.+?)起订$/);
  if (!match) {
    return { moqQuantity: null, moqUnit: null };
  }
  return {
    moqQuantity: Number.parseInt(match[1], 10),
    moqUnit: match[2],
  };
}

function normalizePrice(whole, fraction) {
  const raw = `${whole}${fraction ?? ''}`.replaceAll(',', '').trim();
  const price = Number(raw);
  return Number.isFinite(price) ? price.toFixed(2) : null;
}

function parseCard(block, source, rawSha256) {
  const linkMatch = block.match(
    /href="(https:\/\/detail\.1688\.com\/offer\/(\d+)\.html)"/,
  );
  if (!linkMatch) {
    return null;
  }

  const titleMatch =
    block.match(/<a[^>]*aria-label="([^"]*)"/) ??
    block.match(/class="pcTitleText--[^"]*"[^>]*title="([^"]*)"/);
  const imageMatch = block.match(/<img class="pcImage--[^"]*" src="([^"]+)"/);
  const supplierMatch = block.match(
    /data-testid="product-supplier" title="([^"]*)"/,
  );
  const moqMatch = block.match(
    /data-testid="product-sales-or-moq">([\s\S]*?)<\/span>/,
  );
  const priceMatch = block.match(
    /<span class="pcPrice--[^"]*"><span>¥<\/span><strong>([^<]+)<\/strong><span>([^<]*)<\/span><\/span>/,
  );

  if (!titleMatch || !imageMatch || !supplierMatch || !priceMatch) {
    return null;
  }

  const moqText = moqMatch ? decodeHtml(moqMatch[1]).trim() : null;
  const { moqQuantity, moqUnit } = moqText
    ? parseMoq(moqText)
    : { moqQuantity: null, moqUnit: null };
  const yearsMatch = block.match(/title="诚信通(\d+)年"/);
  const serviceTags = [
    ...block.matchAll(/<span title="([^"]+)" class="pcServiceTag--/g),
  ].map((match) => decodeHtml(match[1]));

  return {
    platform: '1688',
    offerId: linkMatch[2],
    title: decodeHtml(titleMatch[1]).trim(),
    url: linkMatch[1],
    imageUrl: decodeHtml(imageMatch[1]),
    listPrice: normalizePrice(priceMatch[1], priceMatch[2]),
    currency: 'CNY',
    moqText,
    moqQuantity,
    moqUnit,
    supplier: {
      name: decodeHtml(supplierMatch[1]).trim(),
      yearsOnPlatform: yearsMatch ? Number.parseInt(yearsMatch[1], 10) : null,
    },
    serviceTags,
    channel: {
      keyword: source.channelKeyword,
      url: source.channelUrl,
    },
    provenance: {
      capturedAt: source.capturedAt,
      rawFile: `data/raw/1688/${source.file}`,
      rawSha256,
      extraction: 'JSON-LD/卡片 DOM 交叉结构；价格与起订量为列表展示口径',
    },
  };
}

const offersByPlatformId = new Map();
const sourceSummaries = [];

for (const source of sources) {
  const rawPath = path.join(rawDir, source.file);
  const html = fs.readFileSync(rawPath, 'utf8');
  const rawSha256 = crypto.createHash('sha256').update(html).digest('hex');
  const blocks = [
    ...html.matchAll(
      /<article\b[^>]*class="[^"]*pcCardContainer[^"]*"[^>]*>([\s\S]*?)<\/article>/g,
    ),
  ];

  let parsedCount = 0;
  let duplicateCount = 0;
  for (const [, inner] of blocks) {
    const block = inner ?? '';
    const offer = parseCard(block, source, rawSha256);
    if (!offer) {
      continue;
    }
    parsedCount += 1;
    if (offersByPlatformId.has(offer.offerId)) {
      duplicateCount += 1;
      continue;
    }
    offersByPlatformId.set(offer.offerId, offer);
  }

  sourceSummaries.push({
    file: `data/raw/1688/${source.file}`,
    sha256: rawSha256,
    channelKeyword: source.channelKeyword,
    channelUrl: source.channelUrl,
    capturedAt: source.capturedAt,
    cardCount: blocks.length,
    parsedCount,
    duplicateCount,
    note: source.note,
  });
}

const offers = [...offersByPlatformId.values()];
if (offers.length === 0) {
  throw new Error('No 1688 offers were parsed; inspect the raw pages and parser.');
}

const snapshot = {
  snapshotId: '1688-public-seo-2026-12-29',
  platform: '1688',
  sourceKind: 'public-seo-channel-pages',
  capturedAt: '2026-12-29T18:02:53+08:00',
  offerCount: offers.length,
  sourceSummaries,
  caveats: [
    '仅抓取到两个公开 SEO 频道页，各 60 条，共 120 条；未达到原计划的 200 条。',
    '价格和起订量来自列表展示口径，未进入详情页二次核验；列表价不保证等于详情页阶梯价或成交价。',
    '起订量缺失的记录保留原始文案，数值字段为空；不得用价格替代或推断。',
    '未绕过登录、验证码或风控；详情页与搜索页未登录访问会被跳转或验证码拦截。',
    '这些是商品快照，不表示当前仍有库存、价格未变或供应商可接单。',
  ],
  offers,
};

fs.mkdirSync(path.dirname(outFile), { recursive: true });
fs.writeFileSync(outFile, `${JSON.stringify(snapshot, null, 2)}\n`, 'utf8');

const missingMoq = offers.filter((offer) => offer.moqQuantity === null).length;
const missingPrice = offers.filter((offer) => offer.listPrice === null).length;
console.log(
  JSON.stringify(
    {
      output: path.relative(root, outFile),
      offers: offers.length,
      missingMoq,
      missingPrice,
      sources: sourceSummaries.map((source) => ({
        file: source.file,
        cards: source.cardCount,
        parsed: source.parsedCount,
        duplicates: source.duplicateCount,
      })),
    },
    null,
    2,
  ),
);
