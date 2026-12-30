-- T14 修复（code review finding）：同一 snapshotId 的快照版本在后续更高版本已更新 offers.snapshot_id 后，
-- 再次提交语义等价（仅 JSON 排版/字段顺序变化）的旧快照仍应幂等成功，而不是 SNAPSHOT_VERSION_CONFLICT。
-- 在导入记录中保存“规范化语义哈希”（忽略 JSON 排版、字段顺序、空白与 number/price 表示差异），
-- 幂等重放时与导入时保存的语义哈希比较；相同 snapshotId 但业务内容不同仍返回 409。
-- 仅新增可空列；既有基线/历史导入记录保持 NULL，兼容旧的语义比较回退。不修改任何业务表。
ALTER TABLE snapshot_imports ADD COLUMN semantic_sha256 VARCHAR(64);
