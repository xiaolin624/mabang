package com.mabang.ops;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 演示/运维能力配置。导入快照不属于五个业务角色的流程动作，只接受受控的运维令牌。
 * 默认令牌仅用于本地演示；可通过 MABANG_OPS_TOKEN 覆盖，不是生产级认证边界。
 */
@Component
@ConfigurationProperties(prefix = "mabang.ops")
public class OpsProperties {

    private String importToken = "local-demo-ops-token";

    public String getImportToken() {
        return importToken;
    }

    public void setImportToken(String importToken) {
        this.importToken = importToken;
    }
}
