#!/usr/bin/env node
/**
 * T15 离线演示资产校验：在启动演示或断网演示前核对仓库内的真实资产与固定清单。
 *
 * 校验内容：
 *   - data/snapshots/1688-offers.json：120 条真实货源、2 个原始采集页与 SHA-256；
 *   - data/images/1688-manifest.json：119 张已缓存真实商品图的字节数与 SHA-256，
 *     唯一允许的失败项是源 CDN 404 的 1043822428588（明确缺失、不使用替代图）；
 *   - 本地 AI 模型缓存：按固定清单逐个校验 9 个文件的大小与 SHA-256（可用 --no-model 跳过）；
 *   - 依赖与固定版本清单存在（frontend/package-lock.json、ONNX Runtime 1.20.0）。
 *
 * 用法：node scripts/verify-demo-assets.mjs [--no-model] [--model-dir <目录>]
 */
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const args = process.argv.slice(2);
const noModel = args.includes('--no-model');
const modelDirArgIndex = args.indexOf('--model-dir');
const modelDirArg = modelDirArgIndex >= 0 ? args[modelDirArgIndex + 1] : null;

function resolveFromRoot(value) {
  return path.resolve(ROOT, value);
}

function sha256(bytes) {
  return createHash('sha256').update(bytes).digest('hex');
}

function sha256File(file) {
  return sha256(fs.readFileSync(file));
}

const errors = [];
const summary = [];

function fail(message) {
  errors.push(message);
}

function relative(file) {
  return path.relative(ROOT, file).replaceAll('\\', '/');
}

function verifySnapshot() {
  const snapshotPath = path.join(ROOT, 'data', 'snapshots', '1688-offers.json');
  if (!fs.existsSync(snapshotPath)) {
    fail(`缺少真实快照：${relative(snapshotPath)}`);
    return;
  }
  let snapshot;
  try {
    snapshot = JSON.parse(fs.readFileSync(snapshotPath, 'utf8'));
  } catch (error) {
    fail(`真实快照不是合法 JSON：${error.message}`);
    return;
  }
  if (snapshot.platform !== '1688') {
    fail('真实快照 platform 必须为 1688');
  }
  if (!Array.isArray(snapshot.offers) || snapshot.offers.length !== 120) {
    fail(`真实快照应包含 120 条货源，实际为 ${Array.isArray(snapshot.offers) ? snapshot.offers.length : '未知'}`);
  }
  if (snapshot.offerCount !== snapshot.offers?.length) {
    fail(`真实快照 offerCount=${snapshot.offerCount} 与 offers 数量 ${snapshot.offers?.length} 不一致`);
  }
  const sources = Array.isArray(snapshot.sourceSummaries) ? snapshot.sourceSummaries : [];
  if (sources.length !== 2) {
    fail(`真实快照应包含 2 个原始采集页，实际为 ${sources.length}`);
  }
  let parsedCards = 0;
  for (const source of sources) {
    if (!source.file || !source.sha256) {
      fail('真实快照的原始采集页缺少 file 或 sha256');
      continue;
    }
    const file = resolveFromRoot(source.file);
    if (!fs.existsSync(file)) {
      fail(`缺少原始采集证据：${source.file}`);
      continue;
    }
    const actual = sha256File(file);
    if (actual !== String(source.sha256).toLowerCase()) {
      fail(`原始采集证据 SHA-256 不符：${source.file}（期望 ${source.sha256}，实际 ${actual}）`);
    }
    parsedCards += Number(source.parsedCount ?? 0);
  }
  if (parsedCards !== 120) {
    fail(`原始采集页 parsedCount 合计应为 120，实际为 ${parsedCards}`);
  }
  summary.push(`真实快照 ${snapshot.snapshotId}：120 条货源、2 个原始采集页（SHA-256 全部一致）`);
}

function verifyImages() {
  const manifestPath = path.join(ROOT, 'data', 'images', '1688-manifest.json');
  if (!fs.existsSync(manifestPath)) {
    fail(`缺少商品图缓存清单：${relative(manifestPath)}`);
    return;
  }
  let manifest;
  try {
    manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  } catch (error) {
    fail(`商品图缓存清单不是合法 JSON：${error.message}`);
    return;
  }
  const items = Array.isArray(manifest.items) ? manifest.items : [];
  if (items.length !== 120) {
    fail(`商品图缓存清单应覆盖 120 条货源，实际为 ${items.length}`);
  }
  const cached = items.filter((item) => item.status === 'CACHED');
  const failed = items.filter((item) => item.status !== 'CACHED');
  if (cached.length !== 119 || manifest.cachedCount !== 119) {
    fail(`已缓存真实商品图应为 119 张，清单计数 cached=${manifest.cachedCount}，实际 CACHED=${cached.length}`);
  }
  if (failed.length !== 1 || manifest.failedCount !== 1) {
    fail(`应仅有 1 张有记录的缺失图片（1043822428588），实际失败项 ${failed.length} 个`);
  }
  const cachedOffers = new Set();
  for (const item of cached) {
    cachedOffers.add(item.offerId);
    const file = resolveFromRoot(item.localPath);
    if (!file.startsWith(path.join(ROOT, 'backend', 'src', 'main', 'resources', 'static', 'images', '1688') + path.sep)) {
      fail(`商品图清单包含非预期本地路径：${item.localPath}`);
      continue;
    }
    if (!fs.existsSync(file)) {
      fail(`已缓存商品图缺失：${item.localPath}（${item.offerId}）`);
      continue;
    }
    const bytes = fs.readFileSync(file);
    if (bytes.length !== item.bytes) {
      fail(`商品图大小不符：${item.localPath}（期望 ${item.bytes}，实际 ${bytes.length}）`);
    }
    const actual = sha256(bytes);
    if (actual !== String(item.sha256).toLowerCase()) {
      fail(`商品图 SHA-256 不符：${item.localPath}（期望 ${item.sha256}，实际 ${actual}）`);
    }
  }
  for (const item of failed) {
    if (item.offerId !== '1043822428588' || item.status !== 'FAILED') {
      fail(`存在未记录的图片失败项：${item.offerId} status=${item.status}`);
    }
    const file = item.localPath ? resolveFromRoot(item.localPath) : null;
    if (file && fs.existsSync(file)) {
      fail(`源图 404 的货源 1043822428588 不应存在本地替代图：${item.localPath}`);
    }
  }
  if (!cachedOffers.has('962583634459')) {
    fail('主货源 962583634459 的真实商品图未缓存');
  }
  summary.push('商品图缓存：119 张真实商品图字节数与 SHA-256 一致；1 张源 CDN 404 明确缺失（1043822428588，无替代图）');
}

function verifyModel() {
  if (noModel) {
    summary.push('模型缓存：已按参数跳过（--no-model）');
    return;
  }
  const manifestPath = path.join(
    ROOT, 'backend', 'src', 'main', 'resources', 'ai', 'chinese-clip-vit-base-patch16.manifest.json');
  if (!fs.existsSync(manifestPath)) {
    fail(`缺少模型固定清单：${relative(manifestPath)}`);
    return;
  }
  let manifest;
  try {
    manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  } catch (error) {
    fail(`模型固定清单不是合法 JSON：${error.message}`);
    return;
  }
  const files = Array.isArray(manifest.files) ? manifest.files : [];
  if (files.length !== 9) {
    fail(`模型固定清单应有 9 个文件，实际为 ${files.length}`);
  }
  const modelDir = resolveFromRoot(
    modelDirArg || process.env.MABANG_AI_MODEL_DIR || 'models/chinese-clip-vit-base-patch16');
  let verified = 0;
  for (const file of files) {
    if (!file.path || !file.sha256 || !Number.isInteger(file.bytes)) {
      fail(`模型清单条目字段不完整：${file.path ?? '(unknown)'}`);
      continue;
    }
    const target = path.resolve(modelDir, file.path);
    if (!target.startsWith(modelDir + path.sep)) {
      fail(`模型清单包含非法文件路径：${file.path}`);
      continue;
    }
    if (!fs.existsSync(target) || !fs.statSync(target).isFile()) {
      fail(`模型文件缺失：${target}（${file.path}）。请运行 npm run prepare:ai-model，或设置 MABANG_AI_MODEL_DIR 指向已校验缓存。`);
      continue;
    }
    const actualBytes = fs.statSync(target).size;
    if (actualBytes !== file.bytes) {
      fail(`模型文件大小不符：${target}（期望 ${file.bytes}，实际 ${actualBytes}）`);
      continue;
    }
    const actual = sha256File(target);
    if (actual.toLowerCase() !== String(file.sha256).toLowerCase()) {
      fail(`模型文件 SHA-256 不符：${target}（期望 ${file.sha256}，实际 ${actual}）`);
      continue;
    }
    verified += 1;
  }
  if (verified === files.length) {
    summary.push(`模型缓存 ${modelDir}：9 个文件字节数与 SHA-256 一致（${manifest.modelId} @ ${manifest.sourceRevision}）`);
  }
}

function verifyDependencyManifests() {
  const lockPath = path.join(ROOT, 'frontend', 'package-lock.json');
  const pomPath = path.join(ROOT, 'backend', 'pom.xml');
  if (!fs.existsSync(lockPath)) {
    fail('缺少 frontend/package-lock.json（前端依赖校验和清单）');
  } else {
    try {
      const lock = JSON.parse(fs.readFileSync(lockPath, 'utf8'));
      if (!lock.lockfileVersion) {
        fail('frontend/package-lock.json 缺少 lockfileVersion');
      }
    } catch (error) {
      fail(`frontend/package-lock.json 不是合法 JSON：${error.message}`);
    }
  }
  if (!fs.existsSync(pomPath)) {
    fail('缺少 backend/pom.xml（后端依赖与固定版本清单）');
  } else {
    const pom = fs.readFileSync(pomPath, 'utf8');
    const block = pom.match(/<artifactId>onnxruntime<\/artifactId>[\s\S]*?<version>([^<]+)<\/version>/);
    if (!block || block[1] !== '1.20.0') {
      fail('backend/pom.xml 中 ONNX Runtime 版本必须固定为 1.20.0');
    }
  }
  summary.push('依赖清单：frontend/package-lock.json 存在；ONNX Runtime 固定 1.20.0');
}

verifySnapshot();
verifyImages();
verifyModel();
verifyDependencyManifests();

for (const line of summary) {
  console.log(`[verify-demo-assets] ${line}`);
}
if (errors.length > 0) {
  console.error('[verify-demo-assets] 校验失败：');
  for (const error of errors) {
    console.error(`  - ${error}`);
  }
  console.error('[verify-demo-assets] 不会使用替代图或假模型；商品图缺失可联网执行 npm run prepare:images，'
    + '模型缺失/损坏可联网执行 npm run prepare:ai-model（或设置 MABANG_AI_MODEL_DIR）。');
  process.exitCode = 1;
} else {
  console.log('[verify-demo-assets] 全部离线资产校验通过。');
}
