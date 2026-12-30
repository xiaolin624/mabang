#!/usr/bin/env node
/**
 * T15 启动与重置验收（使用已打包的 jar 与独立的临时文件型 H2，不触碰演示库）：
 *
 *   1. 启动后端 → 页面与健康检查可访问 → 初始店铺断货 2 天、可卖 0、补货建议 100、无采购单/审计；
 *   2. 通过公开 HTTP 写入一次补货覆盖（120）证明状态发生变化；
 *   3. 停止后端 → 执行 scripts/reset-demo-db.mjs（MABANG_DB_FILE 指向临时库）；
 *   4. 再次启动 → 同一初始状态（可卖 0 / 断货 2 天 / 建议 100 / 无审计），主线可从同一起点重复。
 *
 * 前置：已执行 npm run demo（或 npm run demo:prepare）生成 backend/target/mabang-backend.jar。
 * 无外部密钥要求；如设置 MABANG_AI_MODEL_DIR 且模型已准备，后端会按默认 provider 加载真实模型。
 */
import { spawn, spawnSync } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const self = process.execPath;
const jar = path.join(ROOT, 'backend', 'target', 'mabang-backend.jar');
const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'mabang-lifecycle-'));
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
    env: { ...process.env, MABANG_DB_FILE: dbBase, SERVER_PORT: String(port) },
  });
  child.stdout.on('data', (chunk) => {
    serverLog = (serverLog + chunk.toString()).slice(-12000);
  });
  child.stderr.on('data', (chunk) => {
    serverLog = (serverLog + chunk.toString()).slice(-12000);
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
        const body = await response.json();
        assert(body.service === 'mabang' || body.name === 'mabang' || body.version, '健康检查响应缺少服务信息');
        return body;
      }
    } catch {
      // 启动中，继续轮询
    }
    await sleep(500);
  }
  throw new Error(`等待 /api/health 超时（120 秒）：\n${serverLog.slice(-4000)}`);
}

/**
 * T2/T15：真实模型下准备/启动流程应在第一个用户查询前预热 AI 索引。
 * 确定性替身或模型不可用时跳过（离线/无模型缓存的生命周期验证仍可运行）；
 * 真实模型可用时轮询状态接口直到索引 READY，不发起任何以图找货请求。
 */
async function assertWarmAiIndexWhenRealModel(port, label) {
  const status = await getJson(port, '/api/ai/status', 'op-owner');
  if (!status.available || status.model?.provider !== 'CHINESE_CLIP') {
    console.log(`[lifecycle] ${label}：未启用真实 Chinese-CLIP 模型（provider=${status.model?.provider}），跳过启动预热索引检查。`);
    return;
  }
  const deadline = Date.now() + 240_000;
  let current = status;
  while (Date.now() < deadline && current.index?.state !== 'READY') {
    await sleep(500);
    current = await getJson(port, '/api/ai/status', 'op-owner');
  }
  assert(current.index?.state === 'READY',
    `${label}：真实模型下启动预热应在首个用户查询前完成，实际索引状态 ${current.index?.state}`);
  assert(current.index?.indexedOffers === 119 && current.index?.totalOffers === 120,
    `${label}：预热索引应覆盖 119/120 条真实货源，实际 ${current.index?.indexedOffers}/${current.index?.totalOffers}`);
  console.log(`[lifecycle] ${label}：真实模型 AI 索引已在首次查询前预热（${current.index.indexedOffers}/${current.index.totalOffers}，buildMs=${current.index.buildMs}）。`);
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

function requestHeaders(operator) {
  const headers = {};
  if (operator) {
    headers['X-Demo-Operator'] = operator;
  }
  return headers;
}

async function getJson(port, pathname, operator) {
  const response = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    headers: requestHeaders(operator),
  });
  assert(response.ok, `GET ${pathname} 返回 HTTP ${response.status}`);
  return response.json();
}

async function getPage(port, pathname) {
  const response = await fetch(`http://127.0.0.1:${port}${pathname}`);
  const text = await response.text();
  assert(response.ok, `GET ${pathname} 返回 HTTP ${response.status}`);
  assert(text.includes('<div id="root">'), `GET ${pathname} 未返回前端页面壳`);
  assert (!text.includes('Webpack') && !text.includes('Vite dev'), '页面不像是构建后的生产前端');
  return text;
}

async function assertInitialState(port, label) {
  await getPage(port, '/');
  await getPage(port, '/store');
  const store = await getJson(port, '/api/store/overview', 'op-store');
  assert(store.inventory?.sellableStock === 0, `${label}：初始可卖库存应为 0，实际 ${store.inventory?.sellableStock}`);
  assert(store.inventory?.status === 'OUT_OF_STOCK', `${label}：初始店铺状态应为 OUT_OF_STOCK`);
  assert(store.inventory?.outOfStockDays === 2, `${label}：初始断货天数应为 2`);
  assert((store.recoveryEvents ?? []).length === 0, `${label}：初始不应有店铺恢复事件`);
  const summary = await getJson(port, '/api/catalog/summary', 'op-owner');
  assert(summary.counts?.offers === 120, `${label}：真实货源应保持 120 条`);
  assert(summary.counts?.internalSkus === 117, `${label}：内部 SKU 应保持 117 个`);
  const suggestion = await getJson(port, '/api/replenishment/suggestions/SKU-0001', 'op-purchaser');
  assert(suggestion.effectiveQuantity === 100, `${label}：初始补货建议应为 100，实际 ${suggestion.effectiveQuantity}`);
  const orders = await getJson(port, '/api/purchase-orders', 'op-owner');
  assert(orders.total === 0, `${label}：初始不应有采购单`);
  const audit = await getJson(port, '/api/audit-events?size=1', 'op-owner');
  assert(audit.total === 0, `${label}：初始不应有审计事件`);
  return { store, summary, suggestion, orders, audit };
}

async function runOnce(port, label, mutate) {
  const child = startServer(port);
  server = child;
  try {
    await waitForHealth(port, child);
    const before = await assertInitialState(port, label);
    await assertWarmAiIndexWhenRealModel(port, label);
    if (mutate) {
      const response = await fetch(
        `http://127.0.0.1:${port}/api/replenishment/suggestions/SKU-0001/override`,
        {
          method: 'POST',
          headers: { ...requestHeaders('op-purchaser'), 'Content-Type': 'application/json' },
          body: JSON.stringify({ quantity: 120, reason: 'T15 生命周期验证（重置后应消失）' }),
        },
      );
      assert(response.ok, `${label}：补货覆盖写入失败 HTTP ${response.status}`);
      const changed = await getJson(port, '/api/replenishment/suggestions/SKU-0001', 'op-purchaser');
      assert(changed.effectiveQuantity === 120, `${label}：覆盖后生效数量应为 120`);
      const auditAfter = await getJson(port, '/api/audit-events?size=1', 'op-owner');
      assert(auditAfter.total === 1, `${label}：覆盖后应有 1 条审计事件`);
    }
    return before;
  } finally {
    await stopServer(child);
    server = null;
  }
}

function resetDatabase() {
  const result = spawnSync(self, ['scripts/reset-demo-db.mjs'], {
    cwd: ROOT,
    encoding: 'utf8',
    env: { ...process.env, MABANG_DB_FILE: dbBase },
  });
  if (result.status !== 0) {
    throw new Error(`reset-demo-db.mjs 失败（退出码 ${result.status}）：\n${result.stdout}\n${result.stderr}`);
  }
  const output = `${result.stdout}${result.stderr}`;
  assert(output.includes('已删除'), '重置脚本未报告删除演示库文件');
  assert(!fs.existsSync(`${dbBase}.mv.db`), '重置后演示库文件仍然存在');
  console.log('[lifecycle] 已通过 scripts/reset-demo-db.mjs 删除临时演示库文件。');
}

async function main() {
  if (!fs.existsSync(jar)) {
    throw new Error('缺少 backend/target/mabang-backend.jar；请先执行 npm run demo 或 npm run demo:prepare。');
  }
  const port = await freePort();
  try {
    console.log(`[lifecycle] 临时演示库：${dbBase}（端口 ${port}）`);
    console.log('[lifecycle] 第 1 次启动：校验初始种子与页面可访问…');
    const first = await runOnce(port, '第 1 次启动', true);
    assert(fs.existsSync(`${dbBase}.mv.db`), '首次启动后应生成文件型 H2 演示库');
    resetDatabase();

    console.log('[lifecycle] 第 2 次启动：重置后应回到同一初始状态…');
    const second = await runOnce(port, '第 2 次启动', false);
    assert(JSON.stringify(first.store) === JSON.stringify(second.store), '重置后店铺初始状态应与首次启动完全一致');
    assert(JSON.stringify(first.summary) === JSON.stringify(second.summary), '重置后目录摘要应与首次启动完全一致');
    assert(JSON.stringify(first.suggestion) === JSON.stringify(second.suggestion), '重置后补货建议应与首次启动完全一致');
    assert(JSON.stringify(first.orders) === JSON.stringify(second.orders), '重置后采购单列表应与首次启动完全一致');
    assert(JSON.stringify(first.audit) === JSON.stringify(second.audit), '重置后审计列表应与首次启动完全一致');
    console.log('[lifecycle] PASS：启动、页面可访问、初始断货 2 天/可卖 0，重置后回到同一初始状态。');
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
  console.error(`[lifecycle] FAIL：${error.message}`);
  process.exitCode = 1;
});
