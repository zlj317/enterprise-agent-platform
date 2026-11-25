package com.railway.agent.common.resource;

/**
 * 公开资源键到数据库和权限契约的不可变映射。
 *
 * <p>只有服务端注册表能提供该对象，客户端不能指定表名或权限码。</p>
 */
public record ResourceSpec(String table, String idColumn, String readPermission, String writePermission) {
    /** 拒绝空表名、非法列名和空权限，配置错误在启动阶段暴露。 */
    public ResourceSpec {
        if (table == null || !table.matches("[a-z][a-z0-9_]*")) {
            throw new IllegalArgumentException("Resource table must be a safe SQL identifier");
        }
        if (idColumn == null || !idColumn.matches("[a-z][a-z0-9_]*")) {
            throw new IllegalArgumentException("Resource ID column must be a safe SQL identifier");
        }
        if (readPermission == null || readPermission.isBlank() || writePermission == null || writePermission.isBlank()) {
            throw new IllegalArgumentException("Resource permissions are required");
        }
    }
}
