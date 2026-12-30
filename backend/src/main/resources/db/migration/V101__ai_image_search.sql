-- T2：本地 AI 以图找货的嵌入索引缓存。
-- 只缓存真实货源图片的嵌入向量与辅助感知哈希；不包含任何内部 SKU、采购单、库存或财务业务写入。
-- 版本范围 V101–V119 由 ticket #3（T2）独占。

CREATE TABLE ai_index_state (
    fingerprint           VARCHAR(80)  PRIMARY KEY,
    provider              VARCHAR(40)  NOT NULL,
    model_id              VARCHAR(120) NOT NULL,
    model_revision        VARCHAR(80)  NOT NULL,
    preprocess_version    VARCHAR(60)  NOT NULL,
    dimension             INT          NOT NULL,
    indexed_offers        INT          NOT NULL,
    total_offers          INT          NOT NULL,
    skipped_offers_json   CLOB         NOT NULL,
    build_ms              BIGINT       NOT NULL,
    built_at              TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE ai_offer_embeddings (
    fingerprint   VARCHAR(80) NOT NULL,
    offer_id      VARCHAR(30) NOT NULL,
    dimension     INT         NOT NULL,
    vector        BLOB        NOT NULL,
    image_sha256  VARCHAR(64) NOT NULL,
    phash         VARCHAR(16) NOT NULL,
    CONSTRAINT pk_ai_offer_embeddings PRIMARY KEY (fingerprint, offer_id),
    CONSTRAINT fk_ai_embedding_state FOREIGN KEY (fingerprint)
        REFERENCES ai_index_state (fingerprint) ON DELETE CASCADE,
    CONSTRAINT fk_ai_embedding_offer FOREIGN KEY (offer_id)
        REFERENCES offers (offer_id)
);
