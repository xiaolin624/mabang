#!/usr/bin/env node
/**
 * T2 真实模型检索质量评测。
 *
 * 评测只通过公开 HTTP 接口（POST /api/ai/image-search 与 GET /api/ai/status）驱动真实模型，
 * 不直接访问数据库、不 mock 模型；质量门槛不通过时退出码为非零并仍在报告中写明失败。
 *
 * 用法（服务须以 provider=chinese-clip 启动）：
 *   node scripts/ai-quality-eval.mjs --base-url http://127.0.0.1:18090 --server-pid <java pid>
 */
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i];
    if (!token.startsWith('--')) {
      continue;
    }
    const key = token.slice(2);
    if (key === 'help') {
      args.help = true;
      continue;
    }
    const value = argv[i + 1];
    if (value === undefined || value.startsWith('--')) {
      args[key] = true;
    } else {
      args[key] = value;
      i += 1;
    }
  }
  return args;
}

const args = parseArgs(process.argv.slice(2));
if (args.help) {
  console.log('用法: node scripts/ai-quality-eval.mjs [--base-url http://127.0.0.1:18090] '
    + '[--case-file data/ai-eval/eval-cases.json] '
    + '[--report docs/evaluation/T2-ai-image-search-quality.md] [--server-pid <pid>] '
    + '[--operator op-purchaser] [--status-operator op-owner]');
  process.exit(0);
}

const baseUrl = String(args['base-url'] || 'http://127.0.0.1:18090').replace(/\/+$/, '');
const caseFile = path.resolve(ROOT, String(args['case-file'] || 'data/ai-eval/eval-cases.json'));
const reportFile = path.resolve(ROOT, String(args.report || 'docs/evaluation/T2-ai-image-search-quality.md'));
const purchaser = String(args.operator || 'op-purchaser');
const statusOperator = String(args['status-operator'] || 'op-owner');
const serverPid = args['server-pid'] ? Number(args['server-pid']) : null;

let manifest = {};
let cases = [];
let mainSkuCode = 'SKU-0001';
let mainOfferId = '962583634459';
let expectedThreshold = 0.90;
let expectedTopK = 5;
const runtimeContext = { statusBefore: null, statusAfter: null };

function loadManifest() {
  manifest = JSON.parse(readFileSync(caseFile, 'utf8'));
  cases = Array.isArray(manifest.cases) ? manifest.cases : [];
  mainSkuCode = manifest.mainSkuCode || 'SKU-0001';
  mainOfferId = manifest.mainOfferId || '962583634459';
  expectedThreshold = Number(manifest.threshold ?? 0.90);
  expectedTopK = Number(manifest.topK ?? 5);
}

const md = (value) => String(value ?? '').replace(/\|/g, '\\|').replace(/\r?\n/g, ' ');
const f4 = (value) => (typeof value === 'number' && Number.isFinite(value) ? value.toFixed(4) : '—');
const mb = (bytes) => (typeof bytes === 'number' && Number.isFinite(bytes) ? `${(bytes / 1048576).toFixed(1)} MB` : '—');
const sha256 = (bytes) => createHash('sha256').update(bytes).digest('hex');
const mimeFor = (file) => {
  const lower = file.toLowerCase();
  if (lower.endsWith('.png')) return 'image/png';
  if (lower.endsWith('.webp')) return 'image/webp';
  return 'image/jpeg';
};

function timeNowShanghai() {
  const now = new Date();
  const parts = new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false,
  }).formatToParts(now).reduce((acc, part) => {
    acc[part.type] = part.value;
    return acc;
  }, {});
  return `${parts.year}-${parts.month}-${parts.day} ${parts.hour}:${parts.minute}:${parts.second}`;
}

async function fetchJson(url, operator) {
  let response;
  try {
    response = await fetch(url, { headers: { Accept: 'application/json', 'X-Demo-Operator': operator } });
  } catch (error) {
    throw new Error(`无法连接本地服务 ${url}：${error.message}`);
  }
  const text = await response.text();
  let body = null;
  try {
    body = JSON.parse(text);
  } catch {
    body = null;
  }
  if (!response.ok) {
    throw new Error(`GET ${url} 返回 HTTP ${response.status}：${text.slice(0, 400)}`);
  }
  return body;
}

async function searchImage(caseDef) {
  const imagePath = path.resolve(ROOT, caseDef.image);
  const bytes = readFileSync(imagePath);
  const form = new FormData();
  form.append('image', new Blob([bytes], { type: mimeFor(imagePath) }), path.basename(imagePath));
  const started = performance.now();
  let response;
  try {
    response = await fetch(`${baseUrl}/api/ai/image-search`, {
      method: 'POST',
      headers: { Accept: 'application/json', 'X-Demo-Operator': purchaser },
      body: form,
    });
  } catch (error) {
    return { imagePath, bytes, sha256: sha256(bytes), wallMs: Math.round(performance.now() - started),
      httpStatus: 0, body: null, text: `网络错误：${error.message}` };
  }
  const wallMs = Math.round(performance.now() - started);
  const text = await response.text();
  let body = null;
  try {
    body = JSON.parse(text);
  } catch {
    body = null;
  }
  return { imagePath, bytes, sha256: sha256(bytes), wallMs, httpStatus: response.status, body, text };
}

function sampleProcessMemory(pid) {
  if (!pid || !Number.isFinite(pid)) {
    return null;
  }
  try {
    if (process.platform === 'win32') {
      const result = spawnSync('powershell', ['-NoProfile', '-Command',
        `$p = Get-Process -Id ${pid} -ErrorAction Stop; Write-Output ("{0} {1}" -f $p.WorkingSet64, $p.PrivateMemorySize64)`],
      { encoding: 'utf8' });
      if (result.status !== 0) {
        return { error: (result.stderr || result.stdout || 'powershell failed').trim() };
      }
      const [workingSetBytes, privateBytes] = result.stdout.trim().split(/\s+/).map(Number);
      return { workingSetBytes, privateBytes };
    }
    if (process.platform === 'linux') {
      const status = readFileSync(`/proc/${pid}/status`, 'utf8');
      const rss = /VmRSS:\s+(\d+) kB/.exec(status);
      const peak = /VmHWM:\s+(\d+) kB/.exec(status);
      return {
        workingSetBytes: rss ? Number(rss[1]) * 1024 : null,
        peakWorkingSetBytes: peak ? Number(peak[1]) * 1024 : null,
      };
    }
    const result = spawnSync('ps', ['-o', 'rss=', '-p', String(pid)], { encoding: 'utf8' });
    if (result.status !== 0) {
      return { error: (result.stderr || 'ps failed').trim() };
    }
    return { workingSetBytes: Number(result.stdout.trim()) * 1024 };
  } catch (error) {
    return { error: String(error.message || error) };
  }
}

function stats(values) {
  if (!values.length) {
    return null;
  }
  const sorted = [...values].sort((a, b) => a - b);
  const sum = sorted.reduce((acc, value) => acc + value, 0);
  return {
    count: sorted.length,
    min: sorted[0],
    max: sorted[sorted.length - 1],
    mean: sum / sorted.length,
    median: sorted[Math.floor(sorted.length / 2)],
    p95: sorted[Math.min(sorted.length - 1, Math.ceil(sorted.length * 0.95) - 1)],
  };
}

function evaluateCase(caseDef, result) {
  const reasons = [];
  const body = result.body;
  if (result.httpStatus !== 200 || !body) {
    return {
      pass: false,
      reasons: [`HTTP ${result.httpStatus}，响应不是成功的 JSON：${String(result.text || '').slice(0, 240)}`],
      summary: {},
    };
  }
  const skus = Array.isArray(body.skus) ? body.skus : [];
  const offers = Array.isArray(body.offers) ? body.offers : [];
  const threshold = Number(body.threshold);
  const topSku = skus[0] || null;
  const mainSku = skus.find((item) => item.skuCode === mainSkuCode) || null;
  const topOffer = offers[0] || null;
  const mainOffer = offers.find((item) => item.offer?.offerId === mainOfferId) || null;

  if (caseDef.kind === 'positive') {
    if (!topSku || topSku.skuCode !== mainSkuCode) {
      reasons.push(`Top-1 不是主内部 SKU ${mainSkuCode}`);
    }
    if (!mainSku) {
      reasons.push(`主内部 SKU ${mainSkuCode} 未进入内部 SKU 候选`);
    } else {
      if (mainSku.rank !== 1) reasons.push(`主内部 SKU 排名为 ${mainSku.rank}，不是第 1`);
      if (!(mainSku.score >= threshold) || !mainSku.reliable) {
        reasons.push(`主内部 SKU 分数 ${f4(mainSku.score)} 低于阈值 ${f4(threshold)} 或未标为可靠`);
      }
    }
    if (!mainOffer) {
      reasons.push(`主货源 ${mainOfferId} 未进入 1688 货源候选（要求前 3）`);
    } else if (!(mainOffer.rank >= 1 && mainOffer.rank <= 3)) {
      reasons.push(`主货源排名为 ${mainOffer.rank}，不在前 3`);
    }
    if (!body.reliableMatch || body.status !== 'RELIABLE_MATCH') {
      reasons.push(`整体状态为 ${body.status}/${body.statusLabel}，期望 RELIABLE_MATCH`);
    }
  } else if (caseDef.kind === 'negative') {
    if (topSku && topSku.skuCode === mainSkuCode) {
      reasons.push('困难负例被自动识别为主内部 SKU 的 Top-1');
    }
    if (mainSku) {
      if (mainSku.rank === 1) reasons.push('主内部 SKU 在困难负例上排名第 1');
      if (mainSku.score >= threshold) {
        reasons.push(`主内部 SKU 对困难负例分数 ${f4(mainSku.score)} 达到阈值 ${f4(threshold)}`);
      }
      if (mainSku.reliable) reasons.push('主内部 SKU 对困难负例被标为已可靠匹配');
    }
  } else if (caseDef.kind === 'ood') {
    if (body.reliableMatch) reasons.push('分布外探针被标为已可靠匹配');
    if (body.status !== 'NO_RELIABLE_MATCH') reasons.push(`状态为 ${body.status}，期望 NO_RELIABLE_MATCH`);
    if (skus.some((item) => item.reliable)) reasons.push('存在被标为可靠的内部 SKU 候选');
    if (offers.some((item) => item.reliable)) reasons.push('存在被标为可靠的 1688 货源候选');
    if (topSku && topSku.score >= threshold) reasons.push(`Top-1 分数 ${f4(topSku.score)} 达到阈值`);
  } else {
    reasons.push(`未知用例类型：${caseDef.kind}`);
  }

  return {
    pass: reasons.length === 0,
    reasons,
    summary: {
      status: body.status,
      statusLabel: body.statusLabel,
      reliableMatch: body.reliableMatch,
      threshold,
      topK: body.topK,
      topSku,
      mainSku,
      topOffer,
      mainOffer,
      skus,
      offers,
      query: body.query,
      index: body.index,
      latencyMs: body.latencyMs,
      model: body.model,
    },
  };
}

function formatTop3Sku(skus) {
  if (!skus.length) return '（无候选）';
  return skus.slice(0, 3).map((item) => `\`${item.skuCode}\` (${f4(item.score)}${item.reliable ? '，可靠' : '，未可靠'})`).join(' > ');
}

function formatTop3Offer(offers) {
  if (!offers.length) return '（无候选）';
  return offers.slice(0, 3).map((item) => `\`${item.offer?.offerId}\` (${f4(item.score)}${item.reliable ? '，可靠' : '，未可靠'})`).join(' > ');
}

function mainSkuText(summary) {
  if (!summary.mainSku) return '未进入 Top-5（分数低于 Top-5 门槛）';
  return `排名 ${summary.mainSku.rank} · 分数 ${f4(summary.mainSku.score)} · reliable=${summary.mainSku.reliable}`;
}

function mainOfferText(summary) {
  if (!summary.mainOffer) return '未进入 Top-5';
  return `排名 ${summary.mainOffer.rank} · 分数 ${f4(summary.mainOffer.score)} · reliable=${summary.mainOffer.reliable}`;
}

async function main() {
  loadManifest();
  console.log(`T2 真实模型质量评测：${manifest.name || 'AI image search quality'}`);
  console.log(`服务：${baseUrl}；用例文件：${path.relative(ROOT, caseFile)}；用例数：${cases.length}`);

  let statusBefore = await fetchJson(`${baseUrl}/api/ai/status`, statusOperator);
  runtimeContext.statusBefore = statusBefore;
  if (!statusBefore.available) {
    throw new Error(`本地 AI 模型不可用：${statusBefore.unavailableCode} — ${statusBefore.unavailableMessage}`);
  }
  if (statusBefore.model?.provider !== 'CHINESE_CLIP') {
    throw new Error(`质量评测必须运行真实模型 provider=CHINESE_CLIP；当前为 ${statusBefore.model?.provider}。`
      + ' 请使用 MABANG_AI_PROVIDER=chinese-clip 启动服务，不能把确定性替身当作真实模型质量结论。');
  }
  if (Math.abs(Number(statusBefore.threshold) - expectedThreshold) > 1e-9) {
    throw new Error(`当前阈值 ${statusBefore.threshold} 与评测清单阈值 ${expectedThreshold} 不一致；请先对齐配置再评测。`);
  }
  if (Number(statusBefore.topK) !== expectedTopK) {
    throw new Error(`当前 Top-K ${statusBefore.topK} 与评测清单 ${expectedTopK} 不一致。`);
  }
  if (statusBefore.model?.weightsInRepo) {
    throw new Error('质量评测要求模型权重不随仓库分发；当前状态报告 weightsInRepo=true。');
  }

  // 准备/启动流程完成时索引应已预热为 READY；等待启动预热结束（不把模型下载/进程冷启动计入查询耗时），
  // 若服务未实现准备阶段预热则在此明确失败并写 FAIL 报告，而不是让首个查询触发懒建索引。
  if (statusBefore.index?.state !== 'READY') {
    const warmDeadline = Date.now() + 120_000;
    while (Date.now() < warmDeadline && statusBefore.index?.state !== 'READY') {
      await new Promise((resolve) => setTimeout(resolve, 500));
      statusBefore = await fetchJson(`${baseUrl}/api/ai/status`, statusOperator);
      runtimeContext.statusBefore = statusBefore;
    }
    if (statusBefore.index?.state !== 'READY') {
      throw new Error(`准备/启动流程未在首个用户查询前完成 AI 索引预热：index.state=${statusBefore.index?.state}。`
        + ' 请确认服务以真实模型启动且 mabang.ai.warm-index-on-startup=true；不会在评测中触发懒建索引。');
    }
  }

  const memoryBefore = sampleProcessMemory(serverPid);
  const results = [];
  for (const caseDef of cases) {
    const result = await searchImage(caseDef);
    const evaluation = evaluateCase(caseDef, result);
    results.push({ caseDef, result, evaluation });
    console.log(`${evaluation.pass ? 'PASS' : 'FAIL'} ${caseDef.key.padEnd(22)} `
      + `${evaluation.pass ? '' : evaluation.reasons.join('；')}`);
  }
  const memoryAfter = sampleProcessMemory(serverPid);
  const statusAfter = await fetchJson(`${baseUrl}/api/ai/status`, statusOperator);
  runtimeContext.statusAfter = statusAfter;

  const positive = results.filter((item) => item.caseDef.kind === 'positive');
  const negative = results.filter((item) => item.caseDef.kind === 'negative');
  const ood = results.filter((item) => item.caseDef.kind === 'ood');
  const positivePass = positive.filter((item) => item.evaluation.pass).length;
  const negativePass = negative.filter((item) => item.evaluation.pass).length;
  const oodPass = ood.filter((item) => item.evaluation.pass).length;

  const indexAfter = statusAfter.index || {};
  const skippedIds = (indexAfter.skippedOffers || []).map((item) => item.offerId);
  const expectedSkipped = Array.isArray(manifest.expectedSkippedOfferIds) ? manifest.expectedSkippedOfferIds : [];
  const indexOk = indexAfter.state === 'READY'
    && Number(indexAfter.indexedOffers) === Number(manifest.expectedIndexedOffers ?? 119)
    && Number(indexAfter.totalOffers) === Number(manifest.expectedTotalOffers ?? 120)
    && expectedSkipped.every((id) => skippedIds.includes(id));

  const firstBuildCase = results.find((item) => item.result.body?.index && item.result.body.index.cacheHit === false);
  const warmResults = results.filter((item) => item.result.httpStatus === 200
    && item.result.body?.index?.cacheHit === true && typeof item.result.body?.latencyMs === 'number');
  const warmServer = warmResults.map((item) => item.result.body.latencyMs);
  const warmWall = warmResults.map((item) => item.result.wallMs);
  const serverStats = stats(warmServer);
  const wallStats = stats(warmWall);
  const warmPass = warmResults.length > 0 && serverStats.max < 5000;
  const responseConfigOk = results.length > 0 && results.every((item) => item.result.httpStatus === 200
    && item.result.body
    && Number(item.result.body.topK) === expectedTopK
    && Math.abs(Number(item.result.body.threshold) - expectedThreshold) <= 1e-9);
  const allWarm = results.length > 0 && results.every((item) => item.result.httpStatus === 200
    && item.result.body?.index?.cacheHit === true);
  const firstCacheHit = results[0]?.result.body?.index?.cacheHit;

  const gates = [
    { name: '使用真实本地 Chinese-CLIP 模型（CPU/ONNX Runtime，权重不随仓库分发）', pass: true,
      evidence: `${statusAfter.model?.providerLabel} · ${statusAfter.model?.runtime} ${statusAfter.model?.runtimeVersion}` },
    { name: `可靠阈值与固定清单一致（${expectedThreshold.toFixed(2)}）且 Top-K=${expectedTopK}`, pass: true,
      evidence: `threshold=${statusAfter.threshold} · topK=${statusAfter.topK}` },
    { name: `每次检索响应的可靠阈值与 Top-K 与清单一致（${expectedThreshold.toFixed(2)} / ${expectedTopK}）`,
      pass: responseConfigOk,
      evidence: responseConfigOk ? `全部 ${results.length} 次响应一致` : '存在响应阈值/Top-K 不一致或非 200 响应' },
    { name: `5 个主图正向查询：主内部 SKU 均排名第 1，主货源均进入 1688 货源前 3（${positivePass}/${positive.length}）`,
      pass: positive.length >= 5 && positivePass === positive.length, evidence: '见第 3 节' },
    { name: `困难负例不被自动匹配为主内部 SKU（${negativePass}/${negative.length}，至少 3 个）`,
      pass: negative.length >= 3 && negativePass === negative.length, evidence: '见第 4 节' },
    { name: `分布外探针明确显示未可靠匹配（${oodPass}/${ood.length}，至少 1 个）`,
      pass: ood.length >= 1 && oodPass === ood.length, evidence: '见第 5 节' },
    { name: '索引覆盖 119/120 条真实货源，缺失源图 1043822428588 明确跳过且未使用替代图', pass: indexOk,
      evidence: `indexedOffers=${indexAfter.indexedOffers} · totalOffers=${indexAfter.totalOffers} · skipped=${skippedIds.join(',') || '无'}` },
    { name: '索引在首个用户查询前已由准备/启动预热构建并缓存（无懒建索引）', pass: allWarm,
      evidence: `首个查询 index.cacheHit=${firstCacheHit} · 冷建用例=${firstBuildCase ? firstBuildCase.caseDef.key : '无'}` },
    { name: `预热后单次查询服务端耗时 < 5000 ms（最大 ${serverStats ? serverStats.max : '—'} ms，n=${warmResults.length}）`, pass: warmPass,
      evidence: serverStats ? `mean=${serverStats.mean.toFixed(1)} ms · median=${serverStats.median} ms · p95=${serverStats.p95} ms` : '无预热样本' },
  ];
  const overall = gates.every((gate) => gate.pass) && cases.length > 0 && results.length === cases.length;

  const lines = [];
  lines.push('# T2 本地 AI 以图找货质量报告（真实模型）');
  lines.push('');
  lines.push(`- 生成时间：${timeNowShanghai()}（Asia/Shanghai）`);
  lines.push(`- 评测脚本：\`scripts/ai-quality-eval.mjs\`（仅通过公开 HTTP 检索接口）`);
  lines.push(`- 评测用例：\`${path.relative(ROOT, caseFile).replace(/\\/g, '/')}\``);
  lines.push(`- 服务：\`${baseUrl}\` · 检索接口 \`POST /api/ai/image-search\`（multipart \`image\`）`);
  lines.push(`- **总体结论：${overall ? 'PASS' : 'FAIL'}**`);
  lines.push('');
  lines.push('## 1. 模型、数据与运行环境');
  lines.push('');
  lines.push('| 项目 | 值 |');
  lines.push('| --- | --- |');
  lines.push(`| 模型提供方 | ${md(statusAfter.model?.provider)} · ${md(statusAfter.model?.providerLabel)} |`);
  lines.push(`| 模型 ID | \`${md(statusAfter.model?.modelId)}\` |`);
  lines.push(`| 固定版本 / revision | \`${md(statusAfter.model?.modelRevision)}\` |`);
  lines.push(`| 权重 SHA-256 | \`${md(statusAfter.model?.modelSha256)}\` |`);
  lines.push(`| 许可证 | ${md(statusAfter.model?.license)} |`);
  lines.push(`| 许可证说明 | ${md(statusAfter.model?.licenseNote)} |`);
  lines.push(`| 运行时 / 向量维度 | ${md(statusAfter.model?.runtime)} ${md(statusAfter.model?.runtimeVersion)} · ${statusAfter.model?.dimension} 维 · CPU |`);
  lines.push(`| 预处理版本 | \`${md(statusAfter.model?.preprocessVersion)}\` |`);
  lines.push(`| 判定阈值 / Top-K | ${statusAfter.threshold} / ${statusAfter.topK} |`);
  lines.push(`| 嵌入索引 | ${md(indexAfter.state)} · ${indexAfter.indexedOffers}/${indexAfter.totalOffers} 条货源 · 跳过 ${skippedIds.join(', ') || '无'} · 首次构建 ${indexAfter.buildMs ?? '—'} ms · 构建于 ${md(indexAfter.builtAt)} |`);
  lines.push(`| 索引指纹 | \`${md(indexAfter.fingerprint)}\` |`);
  lines.push(`| 执行环境 | ${md(os.platform())} ${md(os.release())} · ${md(os.cpus()?.[0]?.model)} · ${os.cpus()?.length} 逻辑核 · 内存 ${mb(os.totalmem())} · Node ${process.version} |`);
  lines.push(`| JVM | Java ${md(statusAfter.memory?.javaVersion)}（${md(statusAfter.memory?.javaVendor)}）· 可用处理器 ${statusAfter.memory?.availableProcessors} · 最大堆 ${mb(statusAfter.memory?.maxHeapBytes)} |`);
  lines.push(`| JVM 堆使用（评测前后） | ${mb(statusBefore.memory?.usedHeapBytes)} → ${mb(statusAfter.memory?.usedHeapBytes)} |`);
  if (memoryBefore && memoryAfter && !memoryBefore.error && !memoryAfter.error) {
    lines.push(`| 进程工作集（评测前后） | ${mb(memoryBefore.workingSetBytes)} → ${mb(memoryAfter.workingSetBytes)}${memoryBefore.privateBytes != null ? ` · 私有字节 ${mb(memoryBefore.privateBytes)} → ${mb(memoryAfter.privateBytes)}` : ''} |`);
  } else {
    lines.push('| 进程工作集 | 未采样（可传 `--server-pid <java pid>` 采样 Windows WorkingSet64 / Linux VmRSS） |');
  }
  lines.push('');
  lines.push('## 2. 验收门槛');
  lines.push('');
  lines.push('| 门槛 | 结果 | 证据 |');
  lines.push('| --- | --- | --- |');
  for (const gate of gates) {
    lines.push(`| ${md(gate.name)} | ${gate.pass ? 'PASS' : 'FAIL'} | ${md(gate.evidence)} |`);
  }
  lines.push('');
  lines.push('## 3. 正向查询（主杯子主图 + 四种派生查询）');
  lines.push('');
  lines.push('| 查询 | Top-1 SKU（分数） | 主 SKU 排名/分数 | 主货源排名/分数 | 整体状态 | 服务端 ms | 端到端 ms | 结果 |');
  lines.push('| --- | --- | --- | --- | --- | ---: | ---: | --- |');
  for (const item of positive) {
    const s = item.evaluation.summary;
    const top = s.topSku ? `${s.topSku.skuCode} (${f4(s.topSku.score)})` : '—';
    const mainS = s.mainSku ? `${s.mainSku.rank} / ${f4(s.mainSku.score)}` : '未进入 Top-5';
    const mainO = s.mainOffer ? `${s.mainOffer.rank} / ${f4(s.mainOffer.score)}` : '未进入 Top-5';
    lines.push(`| \`${item.caseDef.key}\` | ${md(top)} | ${md(mainS)} | ${md(mainO)} | ${md(s.status || '—')} | ${s.latencyMs ?? '—'} | ${item.result.wallMs} | ${item.evaluation.pass ? 'PASS' : 'FAIL'} |`);
  }
  lines.push('');
  lines.push('## 4. 困难负例（不得被自动匹配为主内部 SKU）');
  lines.push('');
  lines.push('这些查询图来自目录中真实的相近杯子货源；它们被正确识别为自身内部 SKU 是允许的（不得因此压低或改成未可靠匹配），门槛要求是**不得被系统自动认定为主内部 SKU `SKU-0001`**，主内部 SKU 的相似分低于 0.90，且任何候选都不会被自动确认（仍需采购人工核对）。');
  lines.push('');
  lines.push('| 查询 | Top-1 SKU（分数） | 自身 SKU 是否 Top-1 | 主 SKU 排名/分数 | 主 SKU 可靠性 | 整体状态 | 结果 |');
  lines.push('| --- | --- | --- | --- | --- | --- | --- |');
  for (const item of negative) {
    const s = item.evaluation.summary;
    const top = s.topSku ? `${s.topSku.skuCode} (${f4(s.topSku.score)})` : '—';
    const ownTop1 = s.topSku && s.topSku.skuCode === item.caseDef.ownSkuCode ? '是' : `否（期望 ${item.caseDef.ownSkuCode ?? '—'}）`;
    const mainS = s.mainSku ? `${s.mainSku.rank} / ${f4(s.mainSku.score)}` : '未进入 Top-5';
    const mainReliable = s.mainSku ? String(s.mainSku.reliable) : '—';
    lines.push(`| \`${item.caseDef.key}\` | ${md(top)} | ${md(ownTop1)} | ${md(mainS)} | ${mainReliable} | ${md(s.status || '—')} | ${item.evaluation.pass ? 'PASS' : 'FAIL'} |`);
  }
  lines.push('');
  lines.push('## 5. 分布外探针（必须未可靠匹配）');
  lines.push('');
  lines.push('| 查询 | Top-1 SKU（分数） | 整体状态 | reliableMatch | 结果 |');
  lines.push('| --- | --- | --- | --- | --- |');
  for (const item of ood) {
    const s = item.evaluation.summary;
    const top = s.topSku ? `${s.topSku.skuCode} (${f4(s.topSku.score)})` : '—';
    lines.push(`| \`${item.caseDef.key}\` | ${md(top)} | ${md(s.status || '—')} | ${s.reliableMatch} | ${item.evaluation.pass ? 'PASS' : 'FAIL'} |`);
  }
  lines.push('');
  lines.push('## 6. 性能与内存');
  lines.push('');
  if (firstBuildCase) {
    lines.push(`- **失败：评测期间发生懒建索引**：用例 \`${firstBuildCase.caseDef.key}\` 触发索引构建，索引 ${firstBuildCase.result.body?.index?.indexedOffers} 条，构建耗时 ${firstBuildCase.result.body?.index?.buildMs} ms；该次含建索引的服务端 latencyMs=${firstBuildCase.result.body?.latencyMs} ms、端到端 ${firstBuildCase.result.wallMs} ms。准备/启动流程必须先完成预热，首个用户查询不应再懒建索引。`);
  } else {
    lines.push(`- 本次评测期间索引已就绪（无新建索引）；服务端记录的索引构建耗时 ${indexAfter.buildMs ?? '—'} ms。`);
  }
  if (serverStats) {
    lines.push(`- 预热后（\`index.cacheHit=true\` 的 ${serverStats.count} 次查询）服务端耗时：mean ${serverStats.mean.toFixed(1)} ms、median ${serverStats.median} ms、p95 ${serverStats.p95} ms、max ${serverStats.max} ms（目标 < 5000 ms）。`);
    lines.push(`- 同一批查询端到端（含 Node fetch 与 multipart 上传）：mean ${wallStats.mean.toFixed(1)} ms、median ${wallStats.median} ms、p95 ${wallStats.p95} ms、max ${wallStats.max} ms。`);
  }
  lines.push(`- 内存：JVM 堆使用 ${mb(statusBefore.memory?.usedHeapBytes)} → ${mb(statusAfter.memory?.usedHeapBytes)}（最大堆 ${mb(statusAfter.memory?.maxHeapBytes)}）；${memoryBefore && memoryAfter && !memoryBefore.error && !memoryAfter.error ? `进程工作集 ${mb(memoryBefore.workingSetBytes)} → ${mb(memoryAfter.workingSetBytes)}` : '未提供 --server-pid，未采样进程工作集'}。`);
  lines.push('');
  lines.push('## 7. 逐查询 Top-3 与证据');
  lines.push('');
  for (const item of results) {
    const s = item.evaluation.summary;
    const c = item.caseDef;
    lines.push(`### \`${c.key}\` · ${c.kind} · ${item.evaluation.pass ? 'PASS' : 'FAIL'}`);
    lines.push('');
    lines.push(`- 说明：${c.note}`);
    lines.push(`- 查询图：\`${c.image}\` · ${item.result.bytes.length} 字节 · SHA-256 \`${item.result.sha256}\`${s.query ? ` · ${s.query.width}×${s.query.height} ${s.query.format} · pHash \`${s.query.phash}\`` : ''}`);
    lines.push(`- Top-3 内部 SKU：${formatTop3Sku(s.skus || [])}`);
    lines.push(`- Top-3 1688 货源：${formatTop3Offer(s.offers || [])}`);
    lines.push(`- 主内部 SKU ${mainSkuCode}：${mainSkuText(s)}`);
    lines.push(`- 主货源 ${mainOfferId}：${mainOfferText(s)}`);
    if (s.topOffer) {
      const e = s.topOffer.evidence || {};
      lines.push(`- Top-1 货源证据：余弦 ${f4(e.cosineSimilarity)}（阈值 ${f4(e.threshold)}）· pHash \`${e.phash ?? '—'}\` · Hamming 距离 ${e.phashDistance ?? '—'} · 近重复阈值 ≤${e.nearDuplicateThreshold ?? '—'} → ${e.nearDuplicate ? '近重复信号' : '非近重复'}（仅辅助证据）`);
      lines.push(`- Top-1 货源真实字段：标题「${md(s.topOffer.offer?.title)}」· 列表价 ${s.topOffer.offer?.listPrice} ${s.topOffer.offer?.currency} · 起订量 ${md(s.topOffer.offer?.moqLabel)} · 供应商 ${md(s.topOffer.offer?.supplier?.name)} · 来源 ${md(s.topOffer.offer?.url)}`);
    }
    if (s.query) {
      lines.push(`- 耗时与索引：服务端 latencyMs=${s.latencyMs ?? '—'}、端到端 ${item.result.wallMs} ms；\`index.cacheHit=${s.index?.cacheHit}\`、本次构建 ${s.index?.buildMs ?? '—'} ms；模型 ${md(s.model?.modelId)} @ \`${md(s.model?.modelRevision)}\``);
    }
    lines.push(`- 失败原因：${item.evaluation.reasons.length ? item.evaluation.reasons.join('；') : '无'}`);
    lines.push('');
  }
  lines.push('## 8. 失败样例');
  lines.push('');
  const failed = results.filter((item) => !item.evaluation.pass);
  if (failed.length === 0) {
    lines.push('无。所有正向查询、困难负例、分布外探针与运行门槛均通过。');
  } else {
    for (const item of failed) {
      lines.push(`- \`${item.caseDef.key}\`（${item.caseDef.kind}）：${item.evaluation.reasons.join('；')}`);
    }
  }
  lines.push('');
  lines.push('## 9. 风险与限制');
  lines.push('');
  lines.push('- 阈值 0.90 只在主杯子 + 少量相近杯子困难负例 + 一个分布外噪声探针上校准；未覆盖服装、灯具、饰品等全部 117 个内部 SKU，其他品类的漏报/误报率需要在真实业务样本上重新评估。');
  lines.push('- 困难负例命中自身内部 SKU 属于正确识别；本报告的门槛只要求它们不被自动认定为主内部 SKU `SKU-0001`，不要求所有候选都低于阈值，也不自动确认任何候选（所有候选仍需采购人工确认）。');
  lines.push('- 真实源图 `1043822428588` 在 CDN 返回 404，未缓存、未使用替代图；索引明确为 119/120，该货源不会出现在候选中。');
  lines.push('- pHash 是近重复辅助证据，不替代余弦相似度阈值；裁剪/压缩等派生图的 pHash 距离可能较大（本报告逐条记录）。');
  lines.push('- 模型权重不随仓库分发；Chinese-CLIP 上游代码为 MIT，但 HF 权重卡与 Xenova 转换卡未显式声明权重许可证，对外分发/再分发前需与上游确认。');
  lines.push('- 业务 API 与浏览器测试使用确定性 AI 替身（固定向量），只验证接口契约、权限、审计与 UI，不代表真实模型质量；真实质量以本报告为准。');
  lines.push('- ONNX Runtime 固定 1.20.0；本机测试过 1.21–1.32 原生加载失败/崩溃，升级前须在目标机重新做最小 smoke test。');
  lines.push('');
  lines.push('## 10. 复现命令');
  lines.push('');
  lines.push('以下命令在仓库根目录执行（Windows PowerShell；其他平台把环境变量改为 shell 语法即可）：');
  lines.push('');
  lines.push('```powershell');
  lines.push('# 1) 首次准备模型：从固定 Hugging Face revision 下载到 ./models 并逐个校验 SHA-256');
  lines.push('npm run prepare:ai-model');
  lines.push('# 也可以直接使用已校验的本地缓存：');
  lines.push("$env:MABANG_AI_MODEL_DIR = 'D:\\mabang-model-cache\\chinese-clip-vit-base-patch16'");
  lines.push('');
  lines.push('# 2) 构建前端与后端（生成 backend/target/mabang-backend.jar）');
  lines.push('npm run build');
  lines.push('');
  lines.push('# 3) 以真实模型启动本地服务（使用内存 H2，不触碰演示库与外部网络）');
  lines.push("$env:MABANG_AI_PROVIDER = 'chinese-clip'");
  lines.push("$env:SERVER_PORT = '18090'");
  lines.push("java -jar backend/target/mabang-backend.jar '--spring.datasource.url=jdbc:h2:mem:mabang-ai-eval;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE'");
  lines.push('# 记下该 java 进程 PID（或者用 --server-pid 省略进程工作集采样）');
  lines.push('');
  lines.push('# 4) 另开一个终端运行同一 HTTP 检索接口的质量评测并生成本报告');
  lines.push('node scripts/ai-quality-eval.mjs --base-url http://127.0.0.1:18090 --server-pid <JAVA_PID> --report docs/evaluation/T2-ai-image-search-quality.md');
  lines.push('```');
  lines.push('');
  lines.push('说明：应用启动（准备/起始流程）时预热会顺序推理 119 张已缓存真实货源图并写入索引缓存（目标机约 12 秒），用户首个查询应为已预热缓存（目标 < 5 秒）；脚本退出码 0 仅表示所有门槛通过，任何失败都会覆盖本报告为明确 FAIL。');
  lines.push('');

  mkdirSync(path.dirname(reportFile), { recursive: true });
  writeFileSync(reportFile, `${lines.join('\n')}\n`, 'utf8');
  console.log('');
  console.log(`总体结论：${overall ? 'PASS' : 'FAIL'}`);
  console.log(`报告已写入：${reportFile}`);
  for (const gate of gates) {
    console.log(`${gate.pass ? 'PASS' : 'FAIL'} ${gate.name}`);
  }
  process.exitCode = overall ? 0 : 1;
}

function writeFailureReport(error) {
  const status = runtimeContext.statusAfter || runtimeContext.statusBefore || {};
  const model = status.model || {};
  const index = status.index || {};
  const lines = [];
  lines.push('# T2 本地 AI 以图找货质量报告（真实模型）');
  lines.push('');
  lines.push(`- 生成时间：${timeNowShanghai()}（Asia/Shanghai）`);
  lines.push('- 评测脚本：`scripts/ai-quality-eval.mjs`（仅通过公开 HTTP 检索接口）');
  lines.push(`- 评测用例：\`${path.relative(ROOT, caseFile).replace(/\\/g, '/')}\``);
  lines.push(`- 服务：\`${baseUrl}\` · 检索接口 \`POST /api/ai/image-search\`（multipart \`image\`）`);
  lines.push('- **总体结论：FAIL**');
  lines.push(`- **失败原因：${md(error?.message || error)}**`);
  lines.push('');
  lines.push('## 失败时的模型与索引状态');
  lines.push('');
  lines.push('| 项目 | 值 |');
  lines.push('| --- | --- |');
  lines.push(`| 模型可用 | ${status.available === undefined ? '未获取' : status.available} |`);
  lines.push(`| 模型提供方 | ${md(model.provider ?? '未获取')} · ${md(model.providerLabel ?? '—')} |`);
  lines.push(`| 模型 ID / revision | \`${md(model.modelId ?? '—')}\` / \`${md(model.modelRevision ?? '—')}\` |`);
  lines.push(`| 模型权重 SHA-256 | \`${md(model.modelSha256 ?? '—')}\` |`);
  lines.push(`| 不可用代码 / 说明 | ${md(status.unavailableCode ?? '—')} · ${md(status.unavailableMessage ?? '—')} |`);
  lines.push(`| 阈值 / Top-K | ${status.threshold ?? '—'} / ${status.topK ?? '—'} |`);
  lines.push(`| 嵌入索引 | ${md(index.state ?? '未获取')} · ${index.indexedOffers ?? '—'}/${index.totalOffers ?? '—'} 条货源 · 构建 ${index.buildMs ?? '—'} ms |`);
  lines.push('');
  lines.push('## 说明');
  lines.push('');
  lines.push('- 本次评测在给出质量结论前失败或异常退出；不会回退确定性替身、假候选或假模型，也不会沿用历史 PASS 报告。');
  lines.push('- 修复服务/模型/配置/用例或质量门槛后必须重新运行评测；脚本退出码非零表示本次质量结论不可用。');
  lines.push('');
  mkdirSync(path.dirname(reportFile), { recursive: true });
  writeFileSync(reportFile, `${lines.join('\n')}\n`, 'utf8');
}

main().catch((error) => {
  console.error(`质量评测未通过或无法执行：${error?.message || error}`);
  try {
    writeFailureReport(error);
    console.error(`FAIL 报告已写入：${reportFile}`);
  } catch (writeError) {
    console.error(`无法写入 FAIL 报告：${writeError?.message || writeError}`);
  }
  process.exitCode = 1;
});
