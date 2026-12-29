package com.mabang.identity;

/**
 * 固定演示操作人；角色由服务端按操作人记录得出，不接受客户端声明的角色。
 */
public record DemoOperator(String id, String name, Role role, String jobTitle) {

    public boolean readOnly() {
        return role.isReadOnly();
    }
}
