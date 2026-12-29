package com.mabang.identity;

/**
 * 五个固定业务角色。老板与店铺为只读角色，不能执行任何写操作。
 */
public enum Role {
    OWNER("老板", true, "公司负责人，只读查看全部工作台、目录与审计"),
    PURCHASER("采购", false, "采购专员，可维护商品与货源并执行采购动作"),
    WAREHOUSE("仓库", false, "仓库主管，可执行收货、验收与上架动作"),
    FINANCE("财务", false, "财务专员，可查看账务并确认退款到账"),
    STORE("店铺", true, "模拟店铺店长，只读查看店铺与可卖库存");

    private final String label;
    private final boolean readOnly;
    private final String description;

    Role(String label, boolean readOnly, String description) {
        this.label = label;
        this.readOnly = readOnly;
        this.description = description;
    }

    public String getLabel() {
        return label;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    public String getDescription() {
        return description;
    }

    public static Role fromCode(String code) {
        try {
            return Role.valueOf(code);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("未知角色代码：" + code, exception);
        }
    }
}
