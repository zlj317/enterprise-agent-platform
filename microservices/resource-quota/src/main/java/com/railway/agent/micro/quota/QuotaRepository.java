package com.railway.agent.micro.quota;

import com.railway.agent.common.SnowflakeId;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 配额、用量、账单、生命周期、恢复和导出记录的数据访问层。
 *
 * <p>所有业务 SQL 集中在本类，控制器和应用服务不再拼接 SQL；跨领域运行指标仍由内部 API 获取。</p>
 */
@Repository
public class QuotaRepository {
    /** 配额领域查询模板。 */
    private final JdbcTemplate jdbc;

    /** 注入 JDBC 模板。 */
    public QuotaRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 按月份和应用模型汇总可计费 Token 用量。 */
    public List<Map<String, Object>> billGroups(long tenantId, String monthPrefix) {
        return jdbc.queryForList("""
                SELECT app_id,model_code,SUM(prompt_tokens) prompt_tokens,SUM(completion_tokens) completion_tokens,SUM(cost_amount) amount
                FROM agt_token_usage WHERE tenant_id=? AND del_flag=0 AND stat_date LIKE ? GROUP BY app_id,model_code
                """, tenantId, monthPrefix + "%");
    }

    /** 写入一条账单明细。 */
    public void insertBill(long tenantId, long userId, String month, Map<String, Object> group, LocalDateTime now) {
        jdbc.update("INSERT INTO sys_bill(bill_id,tenant_id,app_id,model_code,stat_month,prompt_tokens,completion_tokens,amount,status,create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,?,?,'OPEN',?,?,?,0)",
                SnowflakeId.next(), tenantId, group.get("app_id"), group.get("model_code"), month,
                group.get("prompt_tokens"), group.get("completion_tokens"), group.get("amount"), now, now, userId);
    }

    /** 读取租户内启用的生命周期策略。 */
    public List<Map<String, Object>> activeLifecyclePolicies(long tenantId) {
        return jdbc.queryForList("SELECT * FROM sys_lifecycle_policy WHERE tenant_id=? AND status=1 AND del_flag=0", tenantId);
    }

    /** 更新策略执行次数和下一次计划时间。 */
    public void updateLifecyclePolicy(Object policyId, int affected, LocalDateTime now, LocalDateTime nextRun) {
        jdbc.update("UPDATE sys_lifecycle_policy SET affected_count=affected_count+?,last_run_time=?,next_run_time=?,update_time=? WHERE policy_id=?",
                affected, now, nextRun, now, policyId);
    }

    /** 写入生命周期清理归档记录。 */
    public void insertArchiveLog(long tenantId, long userId, String resourceType, Object resourceId,
                                 String reason, LocalDateTime now) {
        jdbc.update("INSERT INTO kb_archive_log(archive_id,tenant_id,resource_type,resource_id,action,reason,operator_id,create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,'PURGE',?,?,?,?,?,0)",
                SnowflakeId.next(), tenantId, resourceType, resourceId, reason, userId, now, now, userId);
    }

    /** 读取租户拥有的灾备计划。 */
    public Map<String, Object> findDrPlan(long planId, long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sys_dr_plan WHERE plan_id=? AND tenant_id=? AND del_flag=0", planId, tenantId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 标记灾备演练完成并更新健康状态。 */
    public void markDrReady(long planId, LocalDateTime now) {
        jdbc.update("UPDATE sys_dr_plan SET status='READY',last_drill_time=?,drill_result='PASSED',update_time=? WHERE plan_id=?",
                now, now, planId);
    }

    /** 读取租户拥有的 Webhook。 */
    public Map<String, Object> findWebhook(long webhookId, long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sys_webhook WHERE webhook_id=? AND tenant_id=? AND del_flag=0", webhookId, tenantId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 累加 Webhook 成功或失败次数。 */
    public void recordWebhookResult(long webhookId, boolean success, LocalDateTime now) {
        jdbc.update("UPDATE sys_webhook SET success_count=success_count+?,failed_count=failed_count+?,last_delivery_time=?,update_time=? WHERE webhook_id=?",
                success ? 1 : 0, success ? 0 : 1, now, now, webhookId);
    }

    /** 读取租户级配额，缺失时回退到租户主表。 */
    public Map<String, Object> quotaRow(long tenantId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sys_tenant_quota WHERE tenant_id=? AND scope_level='TENANT' AND del_flag=0 ORDER BY quota_id LIMIT 1",
                tenantId);
        return rows.isEmpty()
                ? jdbc.queryForMap("SELECT monthly_token_limit,used_tokens,qps_limit,concurrent_run_limit FROM sys_tenant WHERE tenant_id=?", tenantId)
                : rows.get(0);
    }

    /** 读取租户全部配额策略。 */
    public List<Map<String, Object>> quotaPolicies(long tenantId) {
        return jdbc.queryForList("SELECT * FROM sys_tenant_quota WHERE tenant_id=? AND del_flag=0 ORDER BY scope_level,quota_id", tenantId);
    }

    /** 按日汇总指定日期范围内的 Token 用量。 */
    public List<Map<String, Object>> dailyUsage(long tenantId, String since) {
        return jdbc.queryForList("SELECT stat_date,SUM(prompt_tokens) prompt_tokens,SUM(completion_tokens) completion_tokens,SUM(cost_amount) cost,COUNT(*) runs FROM agt_token_usage WHERE tenant_id=? AND del_flag=0 AND stat_date>=? GROUP BY stat_date ORDER BY stat_date",
                tenantId, since);
    }

    /** 按模型汇总全部有效用量。 */
    public List<Map<String, Object>> usageByModel(long tenantId) {
        return jdbc.queryForList("SELECT model_code,SUM(prompt_tokens+completion_tokens) tokens,SUM(cost_amount) cost,COUNT(*) runs FROM agt_token_usage WHERE tenant_id=? AND del_flag=0 GROUP BY model_code ORDER BY tokens DESC",
                tenantId);
    }

    /** 按应用汇总全部有效用量。 */
    public List<Map<String, Object>> usageByApp(long tenantId) {
        return jdbc.queryForList("SELECT app_id,SUM(prompt_tokens+completion_tokens) tokens,SUM(cost_amount) cost FROM agt_token_usage WHERE tenant_id=? AND del_flag=0 GROUP BY app_id ORDER BY tokens DESC",
                tenantId);
    }

    /** 增加租户主表和租户级配额的已用 Token。 */
    public void addUsedTokens(long tenantId, int tokens) {
        jdbc.update("UPDATE sys_tenant SET used_tokens=used_tokens+? WHERE tenant_id=?", tokens, tenantId);
        jdbc.update("UPDATE sys_tenant_quota SET used_tokens=used_tokens+? WHERE tenant_id=? AND scope_level='TENANT'", tokens, tenantId);
    }

    /** 写入一条可计费 Token 用量明细。 */
    public void insertTokenUsage(long tenantId, long userId, long appId, long runId, String modelCode,
                                 int promptTokens, int completionTokens, double cost, LocalDateTime now) {
        jdbc.update("INSERT INTO agt_token_usage(usage_id,tenant_id,app_id,run_id,user_id,model_code,prompt_tokens,completion_tokens,cost_amount,stat_date,create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                SnowflakeId.next(), tenantId, appId, runId, userId, modelCode, promptTokens, completionTokens,
                cost, LocalDate.now().toString(), now, now, userId);
    }

    /** 读取租户全部灾备计划。 */
    public List<Map<String, Object>> drPlans(long tenantId) {
        return jdbc.queryForList("SELECT * FROM sys_dr_plan WHERE tenant_id=? AND del_flag=0 ORDER BY plan_id", tenantId);
    }

    /** 统计启用的生命周期策略数。 */
    public long activeLifecycleCount(long tenantId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_lifecycle_policy WHERE tenant_id=? AND status=1 AND del_flag=0",
                Long.class, tenantId);
        return count == null ? 0 : count;
    }

    /** 写入数据导出水印记录。 */
    public void insertExportLog(long tenantId, long userId, String resourceType,
                                String watermark, String fileName, LocalDateTime now) {
        jdbc.update("INSERT INTO sys_export_log(log_id,tenant_id,user_id,resource_type,watermark_no,file_name,ip,data_level,create_time,update_time,create_by,del_flag) VALUES(?,?,?,?,?,?,'127.0.0.1','INTERNAL',?,?,?,0)",
                SnowflakeId.next(), tenantId, userId, resourceType, watermark, fileName, now, now, userId);
    }
}
