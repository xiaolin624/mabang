#!/usr/bin/env node
/**
 * T15 一键准备并启动演示系统。
 *
 *   node scripts/demo.mjs                准备依赖/构建/校验模型 → 启动后端（同源提供页面、API、图片）
 *   node scripts/demo.mjs --offline      不发起任何下载；要求依赖、构建产物与模型缓存已准备并通过校验
 *   node scripts/demo.mjs --reset        先删除本地演示库，再由 Flyway 重新迁移并导入初始种子后启动
 *   node scripts/demo.mjs --skip-build   跳过 npm/mvn 构建，仅校验缓存并启动已有 jar（演示日快速重启）
 *   node scripts/demo.mjs --prepare-only 准备与校验完成后退出，不启动服务
 *
 * 首次准备可以联网：npm ci、Maven 依赖、首次模型下载。已有的依赖、前端产物、jar、模型缓存与商品图
 * 都会幂等复用并校验；缺失或哈希不符时明确失败，不静默使用替代数据。
 */
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const rawArgs = process.argv.slice(2);
const flags = new Set(rawArgs.filter((arg) => arg.startsWith('--')));
const offline = flags.has('--offline') || process.env.MABANG_OFFLINE === '1';
const reset = flags.has('--reset');
const prepareOnly = flags.has('--prepare-only');
const skipBuild = flags.has('--skip-build');
const self = process.execPath;

function help() {
  console.log([
    '用法：node scripts/demo.mjs [--offline] [--reset] [--skip-build] [--prepare-only]',
    '',
    '  --offline       禁止网络下载：依赖/构建产物/模型缓存必须已准备好并通过校验',
    '  --reset         启动前删除本地演示数据库（先停止正在运行的后端），重新迁移并导入初始种子',
    '  --skip-build    不执行 npm ci / 前端构建 / Maven 打包，只校验 jar、图片与模型后启动',
    '  --prepare-only  只执行准备与校验，不启动服务',
    '',
    '环境变量：MABANG_AI_MODEL_DIR 可指向已校验的模型缓存目录（默认 ./models/chinese-clip-vit-base-patch16）；',
    '          SERVER_PORT 覆盖端口（默认 8080）；MABANG_DB_FILE 覆盖演示数据库路径。',
  ].join('\n'));
}

if (flags.has('--help') || rawArgs.includes('-h')) {
  help();
  process.exit(0);
}

function log(message) {
  console.log(`[demo] ${message}`);
}

function sha256(bytes) {
  return createHash('sha256').update(bytes).digest('hex');
}

function capture(command, args) {
  const useShell = process.platform === 'win32' && ['npm', 'mvn'].includes(command);
  const invocation = useShell
    ? [command, ...args].map((part) => (/[\s"]/.test(part) ? `"${part.replaceAll('"', '\\"')}"` : part)).join(' ')
    : command;
  return spawnSync(invocation, useShell ? [] : args, {
    cwd: ROOT,
    encoding: 'utf8',
    shell: useShell,
    env: process.env,
  });
}

function run(command, args) {
  const useShell = process.platform === 'win32' && ['npm', 'mvn'].includes(command);
  const invocation = useShell
    ? [command, ...args].map((part) => (/[\s"]/.test(part) ? `"${part.replaceAll('"', '\\"')}"` : part)).join(' ')
    : command;
  log(`$ ${command} ${args.join(' ')}`);
  const result = spawnSync(invocation, useShell ? [] : args, {
    cwd: ROOT,
    stdio: 'inherit',
    shell: useShell,
    env: process.env,
  });
  if (result.error) {
    throw new Error(`无法执行 ${command}：${result.error.message}`);
  }
  if (result.status !== 0) {
    throw new Error(`${command} 失败（退出码 ${result.status}）`);
  }
}

function verifyToolVersions() {
  const nodeMajor = Number(process.versions.node.split('.')[0]);
  if (nodeMajor < 20) {
    throw new Error(`需要 Node.js 20+，当前为 ${process.versions.node}`);
  }
  const java = capture('java', ['-version']);
  const javaText = `${java.stdout ?? ''}${java.stderr ?? ''}`;
  const javaVersion = javaText.match(/version "(\d+)/);
  if (!javaVersion) {
    throw new Error('未找到可用的 Java 21（请检查 PATH）。');
  }
  if (Number(javaVersion[1]) < 21) {
    throw new Error(`需要 Java 21，当前为 ${javaVersion[1]}。`);
  }
  if (skipBuild) {
    log(`运行环境：Node ${process.versions.node}、Java ${javaVersion[1]}`);
    return;
  }
  const mvn = capture('mvn', ['-version']);
  const mvnText = `${mvn.stdout ?? ''}${mvn.stderr ?? ''}`;
  const mvnVersion = mvnText.match(/Apache Maven (\d+)\.(\d+)/);
  if (!mvnVersion) {
    throw new Error('未找到可用的 Maven 3.9+（请检查 PATH）。');
  }
  const major = Number(mvnVersion[1]);
  const minor = Number(mvnVersion[2]);
  if (major < 3 || (major === 3 && minor < 9)) {
    throw new Error(`需要 Maven 3.9+，当前为 ${mvnVersion[1]}.${mvnVersion[2]}`);
  }
  log(`运行环境：Node ${process.versions.node}、Java ${javaVersion[1]}、Maven ${mvnVersion[1]}.${mvnVersion[2]}`);
}

function prepareFrontendDependencies() {
  const lockPath = path.join(ROOT, 'frontend', 'package-lock.json');
  if (!fs.existsSync(lockPath)) {
    throw new Error('缺少 frontend/package-lock.json，无法按锁文件准备前端依赖。');
  }
  const lockSha = sha256(fs.readFileSync(lockPath));
  const nodeModules = path.join(ROOT, 'frontend', 'node_modules');
  const markerPath = path.join(nodeModules, '.mabang-demo-install.json');
  let ready = false;
  try {
    const marker = JSON.parse(fs.readFileSync(markerPath, 'utf8'));
    ready = marker.lockSha256 === lockSha && fs.existsSync(nodeModules);
  } catch {
    ready = false;
  }
  if (ready) {
    log('前端依赖已按 package-lock.json 准备，跳过 npm ci。');
    return;
  }
  if (offline) {
    throw new Error('离线模式：前端依赖未准备或 package-lock.json 已变化。请先联网执行 npm run demo（或 npm --prefix frontend ci）。');
  }
  run('npm', ['--prefix', 'frontend', 'ci']);
  fs.mkdirSync(nodeModules, { recursive: true });
  fs.writeFileSync(markerPath, `${JSON.stringify({
    lockSha256: lockSha,
    preparedAt: new Date().toISOString(),
  }, null, 2)}\n`, 'utf8');
  log('前端依赖已安装并记录 package-lock.json 校验值。');
}

function build() {
  prepareFrontendDependencies();
  log('构建前端（tsc --noEmit && vite build）…');
  run('npm', ['--prefix', 'frontend', 'run', 'build']);
  const mavenArgs = ['-B'];
  if (offline) {
    mavenArgs.push('-o');
  }
  mavenArgs.push('-f', 'backend/pom.xml', '-DskipTests', 'package');
  log(offline ? '离线构建后端（mvn -o，必须已缓存 Maven 依赖）…' : '构建后端（Maven package，将前端、快照与原始证据打入 jar）…');
  try {
    run('mvn', mavenArgs);
  } catch (error) {
    if (offline) {
      throw new Error(`离线后端构建失败：Maven 本地仓库可能缺少依赖。请先联网执行 npm run demo 准备依赖。原始错误：${error.message}`);
    }
    throw error;
  }
}

function verifyBuildArtifacts() {
  const jar = path.join(ROOT, 'backend', 'target', 'mabang-backend.jar');
  if (!fs.existsSync(jar)) {
    throw new Error(offline
      ? '离线模式：未找到 backend/target/mabang-backend.jar。请先联网执行 npm run demo 完成构建。'
      : '未找到 backend/target/mabang-backend.jar，后端打包未完成。');
  }
  log(`已找到打包后端 ${path.relative(ROOT, jar)}（${fs.statSync(jar).size} 字节）。`);
}

function prepareModel() {
  const modelDir = process.env.MABANG_AI_MODEL_DIR || 'models/chinese-clip-vit-base-patch16';
  const modelArgs = ['scripts/prepare-ai-model.mjs', '--target', modelDir];
  if (offline) {
    modelArgs.push('--verify-only');
  }
  log(offline
    ? `离线校验本地 AI 模型缓存：${modelDir}（不下载）…`
    : `准备/校验本地 AI 模型缓存：${modelDir}（已有文件幂等复用，缺失时首次下载）…`);
  try {
    run(self, modelArgs);
  } catch (error) {
    throw new Error(offline
      ? `离线模型缓存校验失败：${modelDir}。不会下载或使用假模型；请先联网执行 npm run prepare:ai-model，或设置 MABANG_AI_MODEL_DIR 指向已校验缓存。原始错误：${error.message}`
      : `模型准备失败：${error.message}`);
  }
}

function verifyAssets() {
  log('校验真实快照、商品图缓存清单、依赖清单与模型文件…');
  try {
    run(self, ['scripts/verify-demo-assets.mjs']);
  } catch (error) {
    throw new Error(`离线资产校验失败：${error.message}。商品图缺失可联网执行 npm run prepare:images；模型缺失/损坏可执行 npm run prepare:ai-model；不会使用替代图或假模型。`);
  }
}

function resetDemoDatabase() {
  log('重置本地演示数据库（删除 data/mabang-demo*.db；如被占用请先停止正在运行的后端）…');
  run(self, ['scripts/reset-demo-db.mjs']);
}

function startServer() {
  const jar = path.join(ROOT, 'backend', 'target', 'mabang-backend.jar');
  const port = process.env.SERVER_PORT || '8080';
  log(`启动后端：http://localhost:${port} （同源提供 API、页面与本地商品图）`);
  log('首次启动会自动执行 Flyway 迁移与演示种子，并在启动完成时预热 AI 索引（首个以图找货查询前已缓存）；服务运行中按 Ctrl+C 停止。');
  const child = spawn('java', ['-jar', jar], {
    cwd: ROOT,
    stdio: 'inherit',
    env: process.env,
  });
  const forward = (signal) => {
    if (!child.killed) {
      child.kill(signal);
    }
  };
  process.on('SIGINT', () => forward('SIGINT'));
  process.on('SIGTERM', () => forward('SIGTERM'));
  child.on('error', (error) => {
    console.error(`[demo] 启动后端失败：${error.message}`);
    process.exitCode = 1;
  });
  child.on('exit', (code, signal) => {
    if (signal) {
      log(`后端已停止（信号 ${signal}）。`);
      process.exitCode = 0;
    } else {
      process.exitCode = code ?? 1;
    }
  });
}

async function main() {
  log(`演示准备${offline ? '（离线模式，禁止下载）' : ''}；工作目录 ${ROOT}`);
  verifyToolVersions();
  if (!skipBuild) {
    build();
  } else {
    log('已按 --skip-build 跳过依赖安装与构建。');
  }
  verifyBuildArtifacts();
  prepareModel();
  verifyAssets();
  if (prepareOnly) {
    log('准备与校验完成（--prepare-only，不启动服务）。');
    return;
  }
  if (reset) {
    resetDemoDatabase();
  }
  startServer();
}

main().catch((error) => {
  console.error(`[demo] 失败：${error.message}`);
  process.exitCode = 1;
});
