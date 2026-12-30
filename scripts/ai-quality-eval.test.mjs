#!/usr/bin/env node
/**
 * scripts/ai-quality-eval.mjs 的回归测试（只用本地假 HTTP 服务，不加载真实模型、不访问外网）。
 *
 * 覆盖：服务不可用、模型不可用、provider 非真实模型、阈值/Top-K 不一致、OOD 为空不得真空通过、
 * 困难负例被误判为主 SKU 时失败、以及完整 PASS 路径写入可读报告。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const SCRIPT = path.join(ROOT, 'scripts', 'ai-quality-eval.mjs');
const CASE_IMAGE = 'data/ai-eval/queries/pos-crop.jpg';

function statusBody(overrides = {}) {
  const modelOverrides = overrides.model || {};
  const rest = { ...overrides };
  delete rest.model;
  return {
    available: true,
    provider: 'CHINESE_CLIP',
    threshold: 0.90,
    topK: 5,
    model: {
      provider: 'CHINESE_CLIP',
      providerLabel: 'Chinese-CLIP ViT-B/16（本地 ONNX CPU）',
      modelId: 'chinese-clip-vit-base-patch16',
      modelRevision: 'f26904860903e70e050b8f48255e5f48401816e9',
      modelSha256: 'a'.repeat(64),
      license: 'MIT（代码）+ 权重卡未显式声明',
      runtime: 'onnxruntime',
      runtimeVersion: '1.20.0',
      dimension: 512,
      preprocessVersion: 'chinese-clip-v1-direct224-rgb-white-bicubic-clip-mean-std',
      weightsInRepo: false,
      ...modelOverrides,
    },
    index: {
      state: 'READY',
      cacheHit: true,
      totalOffers: 120,
      indexedOffers: 119,
      skippedOffers: [{ offerId: '1043822428588', reason: 'IMAGE_NOT_CACHED' }],
      buildMs: 12000,
      builtAt: '2026-12-30T10:00:00+08:00',
      fingerprint: 'fake-index-fingerprint',
    },
    memory: {
      usedHeapBytes: 1024 * 1024,
      maxHeapBytes: 512 * 1024 * 1024,
      javaVersion: '21.0.5',
      javaVendor: 'Test',
      availableProcessors: 4,
    },
    ...rest,
  };
}

function searchResponse(kind, overrides = {}) {
  const base = {
    threshold: 0.90,
    topK: 5,
    latencyMs: 150,
    format: 'JPEG',
    query: { width: 224, height: 224, format: 'JPEG', phash: '0011223344556677' },
    index: {
      state: 'READY',
      cacheHit: true,
      totalOffers: 120,
      indexedOffers: 119,
      skippedOffers: [{ offerId: '1043822428588', reason: 'IMAGE_NOT_CACHED' }],
      buildMs: 12000,
      fingerprint: 'fake-index-fingerprint',
    },
    model: { modelId: 'chinese-clip-vit-base-patch16', modelRevision: 'f26904860903e70e050b8f48255e5f48401816e9' },
  };
  const mainOffer = {
    rank: 1,
    score: 0.96,
    reliable: true,
    offer: {
      offerId: '962583634459',
      title: 'main cup',
      listPrice: '13.80',
      currency: 'CNY',
      moqLabel: '2个',
      supplier: { name: 'supplier' },
      url: 'https://detail.1688.com/offer/962583634459.html',
    },
    evidence: { cosineSimilarity: 0.96, threshold: 0.90, phash: '0011223344556677', phashDistance: 0, nearDuplicateThreshold: 10, nearDuplicate: true },
  };
  if (kind === 'positive') {
    return {
      ...base,
      status: 'RELIABLE_MATCH',
      statusLabel: '已可靠匹配',
      reliableMatch: true,
      skus: [
        { rank: 1, skuCode: 'SKU-0001', score: 0.97, reliable: true },
        { rank: 2, skuCode: 'SKU-0002', score: 0.55, reliable: false },
      ],
      offers: [mainOffer],
      ...overrides,
    };
  }
  if (kind === 'negative') {
    // 目录内真实相近杯子：正确识别为自身 SKU（reliable=true）是允许的，不得被误判为主 SKU。
    return {
      ...base,
      status: 'RELIABLE_MATCH',
      statusLabel: '已可靠匹配',
      reliableMatch: true,
      skus: [
        { rank: 1, skuCode: 'SKU-0002', score: 0.98, reliable: true },
        { rank: 2, skuCode: 'SKU-0003', score: 0.92, reliable: true },
      ],
      offers: [mainOffer],
      ...overrides,
    };
  }
  return {
    ...base,
    status: 'NO_RELIABLE_MATCH',
    statusLabel: '未可靠匹配',
    reliableMatch: false,
    skus: [{ rank: 1, skuCode: 'SKU-0002', score: 0.51, reliable: false }],
    offers: [{ ...mainOffer, rank: 1, score: 0.49, reliable: false, evidence: { ...mainOffer.evidence, cosineSimilarity: 0.49 } }],
    ...overrides,
  };
}

function manifestFor(kinds) {
  return {
    name: 'script regression test',
    mainSkuCode: 'SKU-0001',
    mainOfferId: '962583634459',
    threshold: 0.90,
    topK: 5,
    expectedIndexedOffers: 119,
    expectedTotalOffers: 120,
    expectedSkippedOfferIds: ['1043822428588'],
    cases: kinds.map((kind, index) => ({
      key: `${kind}-${index + 1}`,
      kind,
      image: CASE_IMAGE,
      ownSkuCode: kind === 'negative' ? 'SKU-0002' : undefined,
      note: `fake ${kind} case`,
    })),
  };
}

async function startFakeServer({ status = statusBody(), kinds = [], onSearch } = {}) {
  let searchCount = 0;
  let serverStatus = status;
  const server = createServer((req, res) => {
    const respond = (code, body) => {
      res.writeHead(code, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify(body));
    };
    if (req.method === 'GET' && req.url === '/api/ai/status') {
      respond(200, serverStatus);
      return;
    }
    if (req.method === 'POST' && req.url === '/api/ai/image-search') {
      req.resume();
      req.on('end', () => {
        const kind = kinds[searchCount] || 'ood';
        searchCount += 1;
        const body = onSearch ? onSearch(kind, searchCount - 1) : searchResponse(kind);
        respond(200, body);
      });
      return;
    }
    respond(404, { error: 'not found' });
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  return {
    url: `http://127.0.0.1:${port}`,
    close: () => new Promise((resolve) => server.close(resolve)),
    setStatus(next) {
      serverStatus = next;
    },
  };
}

function runEval({ baseUrl, caseFile, reportFile }) {
  return new Promise((resolve) => {
    const child = spawn(process.execPath, [
      SCRIPT,
      '--base-url', baseUrl,
      '--case-file', caseFile,
      '--report', reportFile,
    ], { cwd: ROOT, stdio: ['ignore', 'pipe', 'pipe'] });
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (chunk) => { stdout += chunk.toString(); });
    child.stderr.on('data', (chunk) => { stderr += chunk.toString(); });
    child.on('close', (code) => resolve({ code, stdout, stderr }));
  });
}

function tempFiles(kinds) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mabang-ai-eval-'));
  const caseFile = path.join(dir, 'cases.json');
  const reportFile = path.join(dir, 'report.md');
  fs.writeFileSync(caseFile, JSON.stringify(manifestFor(kinds), null, 2), 'utf8');
  return { dir, caseFile, reportFile };
}

const PASSING_KINDS = ['positive', 'positive', 'positive', 'positive', 'positive',
  'negative', 'negative', 'negative', 'ood'];

test('完整真实模型评测路径通过并生成可读 PASS 报告', async () => {
  const { dir, caseFile, reportFile } = tempFiles(PASSING_KINDS);
  const fake = await startFakeServer({ kinds: PASSING_KINDS });
  try {
    const result = await runEval({ baseUrl: fake.url, caseFile, reportFile });
    assert.equal(result.code, 0, `${result.stdout}\n${result.stderr}`);
    const report = fs.readFileSync(reportFile, 'utf8');
    assert.match(report, /总体结论：PASS/);
    assert.match(report, /困难负例不被自动匹配为主内部 SKU（3\/3，至少 3 个） \| PASS/);
    assert.match(report, /分布外探针明确显示未可靠匹配（1\/1，至少 1 个） \| PASS/);
    assert.match(report, /索引在首个用户查询前已由准备\/启动预热构建并缓存（无懒建索引） \| PASS/);
    assert.match(report, /自身 SKU 是否 Top-1/);
  } finally {
    await fake.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('服务不可用时写入明确 FAIL 报告并以非零退出', async () => {
  const { dir, caseFile, reportFile } = tempFiles(PASSING_KINDS);
  // 先占用并释放一个端口，保证后续连接被拒绝。
  const probe = await startFakeServer({ kinds: [] });
  await probe.close();
  try {
    const result = await runEval({ baseUrl: probe.url, caseFile, reportFile });
    assert.notEqual(result.code, 0);
    const report = fs.readFileSync(reportFile, 'utf8');
    assert.match(report, /总体结论：FAIL/);
    assert.match(report, /失败原因：.*无法连接本地服务/);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('模型不可用（缺失或完整性校验失败）时写入 FAIL 报告并退出非零', async () => {
  const { dir, caseFile, reportFile } = tempFiles(PASSING_KINDS);
  const fake = await startFakeServer({
    kinds: [],
    status: statusBody({
      available: false,
      unavailableCode: 'AI_MODEL_INTEGRITY_FAILED',
      unavailableMessage: '模型文件 SHA-256 校验失败',
    }),
  });
  try {
    const result = await runEval({ baseUrl: fake.url, caseFile, reportFile });
    assert.notEqual(result.code, 0);
    const report = fs.readFileSync(reportFile, 'utf8');
    assert.match(report, /总体结论：FAIL/);
    assert.match(report, /AI_MODEL_INTEGRITY_FAILED/);
    assert.match(report, /模型文件 SHA-256 校验失败/);
  } finally {
    await fake.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('provider 不是真实 Chinese-CLIP 时拒绝把替身当真实质量并写 FAIL 报告', async () => {
  const { dir, caseFile, reportFile } = tempFiles(PASSING_KINDS);
  const fake = await startFakeServer({
    kinds: [],
    status: statusBody({ model: { provider: 'DETERMINISTIC_STANDIN' } }),
  });
  try {
    const result = await runEval({ baseUrl: fake.url, caseFile, reportFile });
    assert.notEqual(result.code, 0);
    const report = fs.readFileSync(reportFile, 'utf8');
    assert.match(report, /总体结论：FAIL/);
    assert.match(report, /CHINESE_CLIP/);
    assert.match(report, /DETERMINISTIC_STANDIN/);
  } finally {
    await fake.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('阈值或 Top-K 与固定清单不一致时写入 FAIL 报告并不执行用例', async () => {
  for (const [label, statusOverride, pattern] of [
    ['阈值', { threshold: 0.80 }, /当前阈值 0\.8 与评测清单阈值 0\.9 不一致/],
    ['Top-K', { topK: 4 }, /Top-K/],
  ]) {
    const { dir, caseFile, reportFile } = tempFiles(PASSING_KINDS);
    const fake = await startFakeServer({ kinds: [], status: statusBody(statusOverride) });
    try {
      const result = await runEval({ baseUrl: fake.url, caseFile, reportFile });
      assert.notEqual(result.code, 0, label);
      const report = fs.readFileSync(reportFile, 'utf8');
      assert.match(report, /总体结论：FAIL/);
      assert.match(report, pattern);
    } finally {
      await fake.close();
      fs.rmSync(dir, { recursive: true, force: true });
    }
  }
});

test('OOD 用例为空时不得真空 PASS：仍要求至少 1 个分布外探针', async () => {
  const kinds = ['positive', 'positive', 'positive', 'positive', 'positive', 'negative', 'negative', 'negative'];
  const { dir, caseFile, reportFile } = tempFiles(kinds);
  const fake = await startFakeServer({ kinds });
  try {
    const result = await runEval({ baseUrl: fake.url, caseFile, reportFile });
    assert.notEqual(result.code, 0);
    const report = fs.readFileSync(reportFile, 'utf8');
    assert.match(report, /总体结论：FAIL/);
    assert.match(report, /困难负例不被自动匹配为主内部 SKU（3\/3，至少 3 个） \| PASS/);
    assert.match(report, /分布外探针明确显示未可靠匹配（0\/0，至少 1 个） \| FAIL/);
  } finally {
    await fake.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('困难负例被误判为主内部 SKU 时失败（正确识别自身 SKU 本身不算失败）', async () => {
  const { dir, caseFile, reportFile } = tempFiles(PASSING_KINDS);
  let negativeIndex = 0;
  const fake = await startFakeServer({
    kinds: PASSING_KINDS,
    onSearch(kind) {
      if (kind !== 'negative') return searchResponse(kind);
      negativeIndex += 1;
      if (negativeIndex === 1) {
        return searchResponse(kind, {
          skus: [{ rank: 1, skuCode: 'SKU-0001', score: 0.98, reliable: true }],
        });
      }
      return searchResponse(kind);
    },
  });
  try {
    const result = await runEval({ baseUrl: fake.url, caseFile, reportFile });
    assert.notEqual(result.code, 0);
    const report = fs.readFileSync(reportFile, 'utf8');
    assert.match(report, /总体结论：FAIL/);
    assert.match(report, /困难负例被自动识别为主内部 SKU 的 Top-1/);
    assert.match(report, /困难负例不被自动匹配为主内部 SKU（2\/3，至少 3 个） \| FAIL/);
  } finally {
    await fake.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('检索响应中的 Top-K 与清单不一致时失败', async () => {
  const { dir, caseFile, reportFile } = tempFiles(PASSING_KINDS);
  const fake = await startFakeServer({
    kinds: PASSING_KINDS,
    onSearch(kind, index) {
      return searchResponse(kind, index === 0 ? { topK: 4 } : {});
    },
  });
  try {
    const result = await runEval({ baseUrl: fake.url, caseFile, reportFile });
    assert.notEqual(result.code, 0);
    const report = fs.readFileSync(reportFile, 'utf8');
    assert.match(report, /总体结论：FAIL/);
    assert.match(report, /每次检索响应的可靠阈值与 Top-K 与清单一致（0\.90 \/ 5） \| FAIL/);
  } finally {
    await fake.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('首个查询发生懒建索引（cacheHit=false）时失败，要求准备阶段预热', async () => {
  const { dir, caseFile, reportFile } = tempFiles(PASSING_KINDS);
  const fake = await startFakeServer({
    kinds: PASSING_KINDS,
    onSearch(kind, index) {
      if (index === 0) {
        return searchResponse(kind, {
          index: { ...searchResponse(kind).index, cacheHit: false },
        });
      }
      return searchResponse(kind);
    },
  });
  try {
    const result = await runEval({ baseUrl: fake.url, caseFile, reportFile });
    assert.notEqual(result.code, 0);
    const report = fs.readFileSync(reportFile, 'utf8');
    assert.match(report, /总体结论：FAIL/);
    assert.match(report, /索引在首个用户查询前已由准备\/启动预热构建并缓存（无懒建索引） \| FAIL/);
    assert.match(report, /评测期间发生懒建索引/);
  } finally {
    await fake.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
