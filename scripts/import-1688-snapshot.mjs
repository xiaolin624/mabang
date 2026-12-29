#!/usr/bin/env node
/**
 * T14 演示/运维快照导入 CLI：把一份符合结构的本地 1688 快照 JSON 提交给运行中的本地服务。
 *
 * 用法：
 *   node scripts/import-1688-snapshot.mjs <snapshot.json> [--base-url http://127.0.0.1:8080]
 *
 * 说明：
 * - 只访问本地服务（默认 http://127.0.0.1:8080）的受控运维入口 POST /ops/snapshots/import；
 *   不访问 1688、不登录、不抓取、不绕过验证码。
 * - 需要运维令牌：环境变量 MABANG_OPS_TOKEN（默认 local-demo-ops-token，仅本地演示）。
 * - 导入按平台商品标识幂等新增/更新货源；新快照缺失的货源标记不可用于新采购但不删除；
 *   不修改已有采购单冻结值。失败时服务端整体回滚并返回具体错误，本脚本以非零退出码结束。
 */
import fs from 'node:fs';
import path from 'node:path';

const args = process.argv.slice(2);
let baseUrl = process.env.MABANG_BASE_URL ?? 'http://127.0.0.1:8080';
const files = [];
for (let index = 0; index < args.length; index += 1) {
  const arg = args[index];
  if (arg === '--base-url') {
    baseUrl = args[index + 1] ?? baseUrl;
    index += 1;
  } else if (arg === '--help' || arg === '-h') {
    console.log('用法：node scripts/import-1688-snapshot.mjs <snapshot.json> [--base-url http://127.0.0.1:8080]');
    process.exit(0);
  } else {
    files.push(arg);
  }
}
if (files.length !== 1) {
  console.error('用法：node scripts/import-1688-snapshot.mjs <snapshot.json> [--base-url http://127.0.0.1:8080]');
  process.exit(2);
}

const snapshotPath = path.resolve(files[0]);
if (!fs.existsSync(snapshotPath)) {
  console.error(`找不到快照文件：${snapshotPath}`);
  process.exit(2);
}
const body = fs.readFileSync(snapshotPath, 'utf8');
const token = process.env.MABANG_OPS_TOKEN ?? 'local-demo-ops-token';
const sourceName = path.relative(process.cwd(), snapshotPath).replaceAll('\\', '/') || path.basename(snapshotPath);
const target = `${baseUrl.replace(/\/$/, '')}/ops/snapshots/import`;

try {
  const response = await fetch(target, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'X-Ops-Token': token,
      'X-Ops-Source': sourceName,
    },
    body,
  });
  const text = await response.text();
  let payload = null;
  try {
    payload = text ? JSON.parse(text) : null;
  } catch {
    payload = null;
  }
  if (!response.ok) {
    console.error(`导入失败（HTTP ${response.status}）${payload?.code ?? ''}：${payload?.message ?? text}`);
    if (payload?.details) {
      console.error(JSON.stringify(payload.details, null, 2));
    }
    process.exit(1);
  }
  console.log(JSON.stringify(payload, null, 2));
  if (payload?.status === 'IDEMPOTENT_REPLAY') {
    console.error('提示：该快照版本已导入且内容一致，已幂等返回既有导入记录，未重复变更。');
  }
} catch (error) {
  console.error(`无法连接本地服务 ${baseUrl}：${error?.message ?? error}。请先启动本地服务（npm run start）。`);
  process.exit(1);
}
