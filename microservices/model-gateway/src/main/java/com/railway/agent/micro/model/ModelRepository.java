package com.railway.agent.micro.model;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

/** 模型成本计算所需的配置查询。 */
@Repository
public class ModelRepository {
    /** 模型配置查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public ModelRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 按模型编码读取租户内有效配置。 */
    public Map<String, Object> findByCode(long tenantId, String modelCode) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM agt_model_config WHERE model_code=? AND tenant_id=? AND del_flag=0",
                modelCode, tenantId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
