package com.mabang.ai;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * AI 嵌入索引缓存的数据访问。只读写 ai_index_state / ai_offer_embeddings，不触碰业务表。
 */
@Repository
public class AiRepository {

    public record StateRow(
            String fingerprint,
            String provider,
            String modelId,
            String modelRevision,
            String preprocessVersion,
            int dimension,
            int indexedOffers,
            int totalOffers,
            String skippedOffersJson,
            long buildMs,
            OffsetDateTime builtAt) {
    }

    public record VectorRow(String offerId, float[] vector, String imageSha256, String phash) {
    }

    public record BindingRow(String skuCode, String offerId, boolean primary) {
    }

    private final JdbcTemplate jdbc;

    public AiRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<BindingRow> findBindings() {
        return jdbc.query(
                "SELECT sku_code, offer_id, is_primary FROM sku_offer_bindings ORDER BY sku_code ASC, offer_id ASC",
                (rs, rowNum) -> new BindingRow(
                        rs.getString("sku_code"), rs.getString("offer_id"), rs.getBoolean("is_primary")));
    }

    public StateRow findState(String fingerprint) {
        List<StateRow> rows = jdbc.query(
                """
                SELECT fingerprint, provider, model_id, model_revision, preprocess_version, dimension,
                       indexed_offers, total_offers, skipped_offers_json, build_ms, built_at
                FROM ai_index_state WHERE fingerprint = ?
                """,
                (rs, rowNum) -> mapState(rs), fingerprint);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public StateRow findLatestState() {
        List<StateRow> rows = jdbc.query(
                """
                SELECT fingerprint, provider, model_id, model_revision, preprocess_version, dimension,
                       indexed_offers, total_offers, skipped_offers_json, build_ms, built_at
                FROM ai_index_state ORDER BY built_at DESC LIMIT 1
                """,
                (rs, rowNum) -> mapState(rs));
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<VectorRow> findVectors(String fingerprint) {
        return jdbc.query(
                "SELECT offer_id, vector, dimension, image_sha256, phash FROM ai_offer_embeddings "
                        + "WHERE fingerprint = ? ORDER BY offer_id ASC",
                (rs, rowNum) -> {
                    byte[] blob = rs.getBytes("vector");
                    int dimension = rs.getInt("dimension");
                    float[] vector = VectorMath.fromBytes(blob);
                    if (vector.length != dimension) {
                        throw new IllegalStateException("嵌入向量维度与记录不一致：offer="
                                + rs.getString("offer_id"));
                    }
                    return new VectorRow(rs.getString("offer_id"), vector,
                            rs.getString("image_sha256"), rs.getString("phash"));
                }, fingerprint);
    }

    /**
     * 原子替换索引：新的向量已全部在内存中算好后才进入此事务；任何失败回滚，保留旧索引。
     */
    @Transactional
    public void replaceIndex(StateRow state, List<VectorRow> rows) {
        jdbc.update("DELETE FROM ai_offer_embeddings");
        jdbc.update("DELETE FROM ai_index_state");
        jdbc.update(
                """
                INSERT INTO ai_index_state
                  (fingerprint, provider, model_id, model_revision, preprocess_version, dimension,
                   indexed_offers, total_offers, skipped_offers_json, build_ms, built_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                state.fingerprint(), state.provider(), state.modelId(), state.modelRevision(),
                state.preprocessVersion(), state.dimension(), state.indexedOffers(), state.totalOffers(),
                state.skippedOffersJson(), state.buildMs(), state.builtAt());
        List<Object[]> args = new ArrayList<>();
        for (VectorRow row : rows) {
            args.add(new Object[]{
                    state.fingerprint(), row.offerId(), row.vector().length,
                    VectorMath.toBytes(row.vector()), row.imageSha256(), row.phash()});
        }
        jdbc.batchUpdate(
                "INSERT INTO ai_offer_embeddings (fingerprint, offer_id, dimension, vector, image_sha256, phash) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                args);
    }

    /** 使本地 AI 索引失效：下次检索按当前货源集合与图片重新计算；不触碰任何业务表。 */
    public void deleteAllIndex() {
        jdbc.update("DELETE FROM ai_index_state");
    }

    private static StateRow mapState(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new StateRow(
                rs.getString("fingerprint"),
                rs.getString("provider"),
                rs.getString("model_id"),
                rs.getString("model_revision"),
                rs.getString("preprocess_version"),
                rs.getInt("dimension"),
                rs.getInt("indexed_offers"),
                rs.getInt("total_offers"),
                rs.getString("skipped_offers_json"),
                rs.getLong("build_ms"),
                rs.getObject("built_at", OffsetDateTime.class));
    }
}
