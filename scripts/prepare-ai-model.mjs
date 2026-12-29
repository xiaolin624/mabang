#!/usr/bin/env node
/**
 * T2 本地 AI 模型准备脚本。
 *
 * 从 manifest 固定的 Hugging Face revision 下载 Chinese-CLIP ViT-B/16 量化 ONNX 文件到本地缓存，
 * 并逐个校验字节数与 SHA-256。模型权重不进入仓库；运行时不访问网络。
 *
 * 用法：
 *   node scripts/prepare-ai-model.mjs [--target models/chinese-clip-vit-base-patch16]
 *                                     [--manifest backend/src/main/resources/ai/chinese-clip-vit-base-patch16.manifest.json]
 *                                     [--verify-only]
 */
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, renameSync, statSync, unlinkSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i];
    if (!token.startsWith('--')) continue;
    const key = token.slice(2);
    if (key === 'help' || key === 'verify-only') {
      args[key] = true;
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
  console.log('用法: node scripts/prepare-ai-model.mjs [--target <模型缓存目录>] '
    + '[--manifest <清单路径>] [--verify-only]');
  process.exit(0);
}

const manifestPath = path.resolve(
  ROOT,
  String(args.manifest || 'backend/src/main/resources/ai/chinese-clip-vit-base-patch16.manifest.json'),
);
const targetDir = path.resolve(ROOT, String(args.target || 'models/chinese-clip-vit-base-patch16'));
const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
const files = manifest.files || [];
if (!files.length) {
  console.error('模型清单没有文件列表。');
  process.exit(1);
}

function sha256(bytes) {
  return createHash('sha256').update(bytes).digest('hex');
}

function verifyFile(filePath, expectedBytes, expectedSha) {
  if (!existsSync(filePath) || !statSync(filePath).isFile()) {
    return { status: 'MISSING' };
  }
  const bytes = statSync(filePath).size;
  if (bytes !== expectedBytes) {
    return { status: 'SIZE_MISMATCH', bytes };
  }
  const actualSha = sha256(readFileSync(filePath));
  if (actualSha.toLowerCase() !== String(expectedSha).toLowerCase()) {
    return { status: 'SHA_MISMATCH', bytes, actualSha };
  }
  return { status: 'OK', bytes };
}

function downloadUrl(sourcePath) {
  return `${manifest.sourceRepository}/resolve/${manifest.sourceRevision}/${sourcePath}`;
}

async function downloadFile(file) {
  const url = downloadUrl(file.sourcePath || file.path);
  console.log(`  GET ${url}`);
  const response = await fetch(url, { redirect: 'follow' });
  if (!response.ok) {
    throw new Error(`下载失败 HTTP ${response.status}：${url}`);
  }
  const bytes = Buffer.from(await response.arrayBuffer());
  if (bytes.length !== file.bytes) {
    throw new Error(`下载大小不符：${file.path} 期望 ${file.bytes} 字节，实际 ${bytes.length} 字节`);
  }
  const actualSha = sha256(bytes);
  if (actualSha.toLowerCase() !== file.sha256.toLowerCase()) {
    throw new Error(`下载 SHA-256 不符：${file.path} 期望 ${file.sha256}，实际 ${actualSha}`);
  }
  return bytes;
}

async function main() {
  console.log(`模型：${manifest.providerLabel || manifest.modelId}`);
  console.log(`来源：${manifest.sourceRepository} @ ${manifest.sourceRevision}`);
  console.log(`许可证：${manifest.license}`);
  console.log(`许可证说明：${manifest.licenseNote}`);
  console.log(`目标目录：${targetDir}${args['verify-only'] ? '（仅校验，不下载）' : ''}`);

  if (!args['verify-only']) {
    mkdirSync(targetDir, { recursive: true });
  }

  let downloaded = 0;
  let verified = 0;
  for (const file of files) {
    const target = path.resolve(targetDir, file.path);
    if (!target.startsWith(targetDir + path.sep)) {
      throw new Error(`清单包含非法文件路径：${file.path}`);
    }
    const existing = verifyFile(target, file.bytes, file.sha256);
    if (existing.status === 'OK') {
      console.log(`  VERIFIED ${file.path} (${file.bytes} bytes)`);
      verified += 1;
      continue;
    }
    if (args['verify-only']) {
      throw new Error(`校验失败：${file.path} 状态=${existing.status}（期望 ${file.bytes} 字节，SHA-256 ${file.sha256}）`);
    }
    console.log(`  ${existing.status === 'MISSING' ? 'MISSING' : `${existing.status}，重新下载`} ${file.path}`);
    const bytes = await downloadFile(file);
    const temp = `${target}.download-${process.pid}`;
    try {
      writeFileSync(temp, bytes);
      renameSync(temp, target);
    } catch (error) {
      if (existsSync(temp)) {
        try {
          unlinkSync(temp);
        } catch {
          // 忽略清理失败
        }
      }
      throw error;
    }
    const check = verifyFile(target, file.bytes, file.sha256);
    if (check.status !== 'OK') {
      throw new Error(`落盘后校验失败：${file.path}`);
    }
    console.log(`  DOWNLOADED + VERIFIED ${file.path} (${file.bytes} bytes)`);
    downloaded += 1;
  }
  console.log('');
  console.log(`完成：${verified} 个文件已验证，${downloaded} 个文件已下载并校验。`);
  console.log('设置 MABANG_AI_MODEL_DIR 指向该目录（或使用默认 ./models/chinese-clip-vit-base-patch16）后启动服务；');
  console.log('模型权重不随仓库分发，运行时不访问网络；应用启动时会再次校验全部文件的大小与 SHA-256。');
}

main().catch((error) => {
  console.error(`模型准备失败：${error.message}`);
  process.exitCode = 1;
});
