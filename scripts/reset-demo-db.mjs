#!/usr/bin/env node
/**
 * 重置本地演示数据库：删除 H2 文件库文件，下次启动时由 Flyway 重新执行迁移与初始种子。
 * 仅删除仓库数据目录下明确匹配的演示库文件（data/mabang-demo*.db），不碰其它文件。
 * 若后端正在运行，请先停止，否则文件被占用无法删除。
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const dataDir = path.join(root, 'data');
const candidates = fs.readdirSync(dataDir)
  .filter((name) => /^mabang-demo(\.|$)/.test(name) && (name.endsWith('.mv.db') || name.endsWith('.trace.db')));

if (candidates.length === 0) {
  console.log('[reset-demo-db] 未找到本地演示库文件，无需删除；下次启动会自动迁移并导入种子。');
  process.exit(0);
}

for (const name of candidates) {
  const target = path.resolve(dataDir, name);
  if (path.dirname(target) !== dataDir) {
    throw new Error(`拒绝删除数据目录以外的文件：${target}`);
  }
  fs.rmSync(target);
  console.log(`[reset-demo-db] 已删除 ${path.relative(root, target)}`);
}
console.log('[reset-demo-db] 完成。重启后端将得到同一份初始演示数据。');
