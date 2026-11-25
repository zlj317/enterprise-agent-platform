package com.railway.agent.service;

import com.railway.agent.security.AuthUser;

import java.util.List;
import java.util.Map;

/** 离线评测的跨部署稳定契约；具体 SQL 和运行时调用由各部署版本实现。 */
public interface EvaluationOperations {
    /** 评测创建参数。 */
    record StartRequest(String name, long appId, List<Long> caseIds, String datasetName,
                        Long promptVersionId, String modelCode, Long baselineRunId) {}

    /** 创建评测运行并立即返回持久化进度。 */
    Map<String, Object> start(AuthUser user, StartRequest request);

    /** 返回评测运行、逐 case 结果和基线差值。 */
    Map<String, Object> detail(AuthUser user, long evalRunId);

    /** 列出评测结果。 */
    List<Map<String, Object>> results(AuthUser user, long evalRunId);

    /** 保存人工标签和备注。 */
    void label(AuthUser user, long resultId, String label, String comment);
}
