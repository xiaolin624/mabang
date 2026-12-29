#!/usr/bin/env node
/**
 * T1 准备步骤：把 1688 快照里的真实商品图缓存到本地。
 *
 * - 只下载 data/snapshots/1688-offers.json 中记录的 CDN 图片 URL，不重新抓取 1688 页面。
 * - 低频、串行/低并发、失败重试并记录报告；不绕过登录、验证码或风控。
 * - 只接受真实图片字节（JPEG/PNG/WebP 魔数校验），绝不使用替代图冒充真实图片。
 * - 已校验通过的本地图片在重复执行时跳过。
 *
 * 用法：node scripts/fetch-1688-images.mjs [--delay=350] [--concurrency=2] [--retries=4]
 */
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const snapshotFile = path.join(root, 'data', 'snapshots', '1688-offers.json');
const outDir = path.join(root, 'backend', 'src', 'main', 'resources', 'static', 'images', '1688');
const manifestFile = path.join(root, 'data', 'images', '1688-manifest.json');

function arg(name, fallback) {
  const hit = process.argv.find((value) => value.startsWith(`--${name}=`));
  return hit ? Number.parseInt(hit.split('=')[1], 10) : fallback;
}

const DELAY_MS = arg('delay', 350);
const CONCURRENCY = Math.max(1, Math.min(4, arg('concurrency', 2)));
const MAX_ATTEMPTS = Math.max(1, arg('retries', 4));
const TIMEOUT_MS = 30_000;

const snapshot = JSON.parse(fs.readFileSync(snapshotFile, 'utf8'));
const offers = snapshot.offers;
if (!Array.isArray(offers) || offers.length === 0) {
  throw new Error('1688 snapshot has no offers; refusing to download.');
}

fs.mkdirSync(outDir, { recursive: true });
fs.mkdirSync(path.dirname(manifestFile), { recursive: true });

const previous = fs.existsSync(manifestFile)
  ? JSON.parse(fs.readFileSync(manifestFile, 'utf8'))
  : { items: [] };
const previousById = new Map((previous.items ?? []).map((item) => [item.offerId, item]));

function sniffImage(buffer) {
  if (buffer.length < 12) return null;
  if (buffer[0] === 0xff && buffer[1] === 0xd8 && buffer[2] === 0xff) return 'image/jpeg';
  if (
    buffer[0] === 0x89 &&
    buffer[1] === 0x50 &&
    buffer[2] === 0x4e &&
    buffer[3] === 0x47
  ) {
    return 'image/png';
  }
  if (
    buffer.subarray(0, 4).toString('ascii') === 'RIFF' &&
    buffer.subarray(8, 12).toString('ascii') === 'WEBP'
  ) {
    return 'image/webp';
  }
  if (buffer.subarray(0, 4).toString('ascii') === 'GIF8') return 'image/gif';
  return null;
}

function targetPath(offer) {
  const urlPath = new URL(offer.imageUrl).pathname;
  const ext = path.extname(urlPath).toLowerCase();
  const safeExt = ['.jpg', '.jpeg', '.png', '.webp', '.gif'].includes(ext) ? ext : '.jpg';
  return { file: path.join(outDir, `${offer.offerId}${safeExt}`), ext: safeExt };
}

function localPathForManifest(file) {
  return path.relative(root, file).replaceAll('\\', '/');
}

function validateExisting(offer) {
  const prior = previousById.get(offer.offerId);
  if (!prior || prior.status !== 'CACHED') return null;
  const file = path.join(root, prior.localPath);
  if (!fs.existsSync(file)) return null;
  const buffer = fs.readFileSync(file);
  const mime = sniffImage(buffer);
  const sha = crypto.createHash('sha256').update(buffer).digest('hex');
  if (!mime || buffer.length < 1000 || sha !== prior.sha256) return null;
  return { file, buffer, mime, sha, prior };
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function download(offer) {
  const { file, ext } = targetPath(offer);
  const existing = validateExisting(offer);
  if (existing) {
    return {
      item: {
        ...existing.prior,
        localPath: localPathForManifest(existing.file),
        sourceUrl: offer.imageUrl,
        status: 'CACHED',
        bytes: existing.buffer.length,
        sha256: existing.sha,
        contentType: existing.mime,
        reused: true,
      },
      skipped: true,
    };
  }

  let lastError = null;
  let attempts = 0;
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt += 1) {
    attempts = attempt;
    if (attempt > 1) {
      await sleep(1200 * 2 ** (attempt - 2));
    }
    try {
      const response = await fetch(offer.imageUrl, {
        headers: {
          'User-Agent':
            'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36',
          Accept: 'image/avif,image/webp,image/apng,image/*,*/*;q=0.8',
          'Accept-Language': 'zh-CN,zh;q=0.9',
          Referer: 'https://www.1688.com/',
        },
        redirect: 'follow',
        signal: AbortSignal.timeout(TIMEOUT_MS),
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      const contentType = (response.headers.get('content-type') ?? '').split(';')[0].trim();
      const buffer = Buffer.from(await response.arrayBuffer());
      const mime = sniffImage(buffer);
      if (!mime) {
        throw new Error(
          `response is not an image (content-type=${contentType || 'unknown'}, ${buffer.length} bytes)`,
        );
      }
      if (buffer.length < 1000) {
        throw new Error(`image too small (${buffer.length} bytes)`);
      }
      const tempFile = `${file}.${process.pid}.part`;
      fs.writeFileSync(tempFile, buffer);
      fs.renameSync(tempFile, file);
      return {
        item: {
          offerId: offer.offerId,
          sourceUrl: offer.imageUrl,
          localPath: localPathForManifest(file),
          status: 'CACHED',
          bytes: buffer.length,
          sha256: crypto.createHash('sha256').update(buffer).digest('hex'),
          contentType: mime,
          detectedContentType: contentType || null,
          attempts,
          downloadedAt: new Date().toISOString(),
          error: null,
        },
        skipped: false,
      };
    } catch (error) {
      lastError = error;
    }
  }
  return {
    item: {
      offerId: offer.offerId,
      sourceUrl: offer.imageUrl,
      localPath: localPathForManifest(file),
      status: 'FAILED',
      bytes: null,
      sha256: null,
      contentType: null,
      attempts,
      downloadedAt: null,
      error: lastError instanceof Error ? lastError.message : String(lastError),
    },
    skipped: false,
  };
}

const results = [];
let cursor = 0;
let completed = 0;

async function worker() {
  while (cursor < offers.length) {
    const index = cursor;
    cursor += 1;
    const offer = offers[index];
    const result = await download(offer);
    results[index] = result;
    completed += 1;
    if (completed % 10 === 0 || completed === offers.length) {
      const cached = results.filter((entry) => entry?.item.status === 'CACHED').length;
      console.log(`[fetch-1688-images] ${completed}/${offers.length} done (${cached} cached)`);
    }
    await sleep(DELAY_MS);
  }
}

console.log(
  `[fetch-1688-images] offers=${offers.length} concurrency=${CONCURRENCY} delay=${DELAY_MS}ms retries=${MAX_ATTEMPTS}`,
);
await Promise.all(Array.from({ length: CONCURRENCY }, () => worker()));

const items = results.map((entry) => entry.item).sort((a, b) => a.offerId.localeCompare(b.offerId));
const failed = items.filter((item) => item.status !== 'CACHED');
const manifest = {
  manifestVersion: 1,
  generatedAt: new Date().toISOString(),
  sourceSnapshot: 'data/snapshots/1688-offers.json',
  snapshotId: snapshot.snapshotId,
  offerCount: offers.length,
  cachedCount: items.length - failed.length,
  failedCount: failed.length,
  note:
    '真实商品图缓存清单。图片来自 1688 快照记录的商品 CDN 图片 URL，未使用任何替代图。' +
    '本地路径相对仓库根目录；运行页面时由后端从 /images/1688/<offerId>.<ext> 提供。',
  items,
};
fs.writeFileSync(manifestFile, `${JSON.stringify(manifest, null, 2)}\n`, 'utf8');

console.log(
  JSON.stringify(
    {
      manifest: path.relative(root, manifestFile).replaceAll('\\', '/'),
      offerCount: offers.length,
      cachedCount: manifest.cachedCount,
      failedCount: manifest.failedCount,
      failed: failed.map((item) => ({
        offerId: item.offerId,
        attempts: item.attempts,
        error: item.error,
      })),
      totalBytes: items.reduce((sum, item) => sum + (item.bytes ?? 0), 0),
    },
    null,
    2,
  ),
);
if (failed.length > 0) {
  console.error('[fetch-1688-images] 有图片下载失败；不存在替代图，请在报告中如实说明并重跑。');
  process.exitCode = 1;
}
