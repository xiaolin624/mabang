#!/usr/bin/env node
/**
 * T2/T15 可复现验证：干净演示库 + 真实模型，在第一个用户以图找货之前 AI 索引已由启动预热构建并缓存。
 *
 * 验证步骤：
 *   1. 用已打包 jar 与独立的临时文件型 H2 启动（不触碰 data/ 演示库），默认 provider=chinese-clip；
 *   2. 轮询 GET /api/ai/status，确认模型为真实 Chinese-CLIP 且 index.state=READY、119/120 条货源已缓存
 *      （该检查发生在任何图片检索之前）；
 *   3. 发起第一次 POST /api/ai/image-search（真实派生查询图），断言 index.cacheHit=true 且服务端 latencyMs < 5000；
 *      不把模型下载/进程冷启动计入查询耗时，也不使用确定性替身。
 *
 * 前置：已构建 backend/target/mabang-backend.jar；真实模型缓存已按 docs/ai/model-provenance.md 校验，
 * 可通过 MABANG_AI_MODEL_DIR 指向本机缓存（默认 ./models/chinese-clip-vit-base-patch16）。不需要外网。
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const jar = path.join(ROOT, 'backend', 'target', 'mabang-backend.jar');
const queryImage = path.join(ROOT, 'data', 'ai-eval', 'queries', 'pos-crop.jpg');
const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'mabang-ai-warm-'));
const dbBase = path.join(tempRoot, 'mabang-demo');
let server = null;
let serverLog = '';

function assert(condition, message) {
  if (!condition) {
    throw new Error(message);
  }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function freePort() {
  return new Promise((resolve, reject) => {
    const probe = net.createServer();
    probe.once('error', reject);
    probe.listen(0, '127.0.0.1', () => {
      const { port } = probe.address();
      probe.close(() => resolve(port));
    });
  });
}

function startServer(port) {
  serverLog = '';
  const child = spawn('java', ['-jar', jar], {
    cwd: ROOT,
    stdio: ['ignore', 'pipe', 'pipe'],
    env: {
      ...process.env,
      MABANG_AI_PROVIDER: 'chinese-clip',
      MABANG_DB_FILE: dbBase,
      SERVER_PORT: String(port),
    },
  });
  child.stdout.on('data', (chunk) => {
    serverLog = (serverLog + chunk.toString()).slice(-16000);
  });
  child.stderr.on('data', (chunk) => {
    serverLog = (serverLog + chunk.toString()).slice(-16000);
  });
  return child;
}

async function waitForHealth(port, child) {
  const deadline = Date.now() + 120_000;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) {
      throw new Error(`后端提前退出（退出码 ${child.exitCode}）：\n${serverLog.slice(-4000)}`);
    }
    try {
      const response = await fetch(`http://127.0.0.1:${port}/api/health`);
      if (response.ok) {
        return;
      }
    } catch {
      // 启动中，继续轮询
    }
    await sleep(500);
  }
  throw new Error(`等待 /api/health 超时（120 秒）：\n${serverLog.slice(-4000)}`);
}

async function getJson(port, pathname) {
  const response = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    headers: { 'X-Demo-Operator': 'op-owner', Accept: 'application/json' },
  });
  assert(response.ok, `GET ${pathname} 返回 HTTP ${response.status}`);
  return response.json();
}

async function waitForWarmIndex(port, child) {
  const deadline = Date.now() + 240_000;
  let status = null;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) {
      throw new Error(`后端提前退出（退出码 ${child.exitCode}）：\n${serverLog.slice(-4000)}`);
    }
    status = await getJson(port, '/api/ai/status');
    if (!status.available) {
      throw new Error(`真实模型不可用：${status.unavailableCode} — ${status.unavailableMessage}。`
        + ' 请先按 README 准备/校验模型缓存并设置 MABANG_AI_MODEL_DIR；不会使用假模型或确定性替身。');
    }
    assert(status.model?.provider === 'CHINESE_CLIP',
      `验证要求真实 Chinese-CLIP 模型，当前 provider=${status.model?.provider}`);
    if (status.index?.state === 'READY') {
      return status;
    }
    await sleep(500);
  }
  throw new Error(`等待启动预热索引就绪超时（240 秒）；index.state=${status?.index?.state}：\n${serverLog.slice(-4000)}`);
}

async function stopServer(child) {
  if (!child || child.exitCode !== null) {
    return;
  }
  await new Promise((resolve) => {
    let finished = false;
    const done = () => {
      if (!finished) {
        finished = true;
        resolve();
      }
    };
    child.once('exit', done);
    child.kill();
    setTimeout(() => {
      if (child.exitCode === null) {
        child.kill('SIGKILL');
      }
      setTimeout(done, 2000);
    }, 10_000).unref();
  });
  await sleep(300);
}

async function firstSearch(port) {
  const bytes = fs.readFileSync(queryImage);
  const form = new FormData();
  form.append('image', new Blob([bytes], { type: 'image/jpeg' }), path.basename(queryImage));
  const started = performance.now();
  const response = await fetch(`http://127.0.0.1:${port}/api/ai/image-search`, {
    method: 'POST',
    headers: { 'X-Demo-Operator': 'op-purchaser', Accept: 'application/json' },
    body: form,
  });
  const wallMs = Math.round(performance.now() - started);
  const text = await response.text();
  let body = null;
  try {
    body = JSON.parse(text);
  } catch {
    body = null;
  }
  return { status: response.status, body, text, wallMs };
}

async function main() {
  if (!fs.existsSync(jar)) {
    throw new Error('缺少 backend/target/mabang-backend.jar；请先执行 npm run demo:prepare 或 npm run build:backend。');
  }
  if (!fs.existsSync(queryImage)) {
    throw new Error(`缺少真实派生查询图：${queryImage}`);
  }
  const port = await freePort();
  try {
    console.log(`[ai-warm] 启动临时演示库 ${dbBase}（端口 ${port}，真实 Chinese-CLIP）…`);
    server = startServer(port);
    await waitForHealth(port, server);
    const statusBefore = await waitForWarmIndex(port, server);
    console.log(`[ai-warm] 首个用户查询前索引已预热：state=${statusBefore.index.state}，`
      + `indexedOffers=${statusBefore.index.indexedOffers}/${statusBefore.index.totalOffers}，`
      + `buildMs=${statusBefore.index.buildMs}`);
    assert(statusBefore.index.indexedOffers === 119 && statusBefore.index.totalOffers === 120,
      `预热索引应覆盖 119/120 条真实货源，实际 ${statusBefore.index.indexedOffers}/${statusBefore.index.totalOffers}`);
    const skipped = (statusBefore.index.skippedOffers || []).map((item) => item.offerId);
    assert(skipped.includes('1043822428588'),
      `预热索引应明确跳过缺失源图 1043822428588，实际 skipped=${skipped.join(',') || '无'}`);

    const first = await firstSearch(port);
    assert(first.status === 200 && first.body,
      `首次真实模型检索应返回 200 JSON，实际 HTTP ${first.status}：${first.text.slice(0, 400)}`);
    assert(first.body.index?.state === 'READY', `首次检索 index.state 应为 READY，实际 ${first.body.index?.state}`);
    assert(first.body.index?.cacheHit === true,
      '首次用户查询必须命中启动预热缓存（index.cacheHit=true），不得再懒建索引');
    assert(first.body.index?.indexedOffers === 119 && first.body.index?.totalOffers === 120,
      `首次检索索引覆盖应为 119/120，实际 ${first.body.index?.indexedOffers}/${first.body.index?.totalOffers}`);
    assert(typeof first.body.latencyMs === 'number' && first.body.latencyMs < 5000,
      `首次用户查询服务端耗时 ${first.body.latencyMs} ms，应 < 5000 ms（不含模型下载/进程冷启动）`);
    assert(first.body.status === 'RELIABLE_MATCH',
      `真实主杯派生查询应可靠匹配，实际 ${first.body.status}`);
    console.log(`[ai-warm] PASS：首次真实模型查询 index.cacheHit=true，服务端 ${first.body.latencyMs} ms、`
      + `端到端 ${first.wallMs} ms（目标 < 5000 ms，不含模型下载/进程冷启动）；索引 ${first.body.index.indexedOffers}/120。`);
  } finally {
    if (server) {
      await stopServer(server);
    }
    for (let attempt = 0; attempt < 5; attempt += 1) {
      try {
        fs.rmSync(tempRoot, { recursive: true, force: true });
        break;
      } catch {
        await sleep(300);
      }
    }
  }
}

main().catch((error) => {
  console.error(`[ai-warm] FAIL：${error.message}`);
  process.exitCode = 1;
});
