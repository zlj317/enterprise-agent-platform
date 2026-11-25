package com.railway.agent.common.resource;

import java.util.Map;

/**
 * 领域资源注册端口。
 *
 * <p>单体注册全部平台资源；每个微服务只注册自己拥有的资源，从而在进入 Service 之前
 * 就拒绝跨边界资源键。重复注册会在应用启动时失败，避免路由到错误的数据所有者。</p>
 */
public interface ResourceRegistry {
    /** 返回当前部署单元名称，便于日志定位资源所属边界。 */
    String serviceName();

    /** 返回当前部署单元拥有的资源定义。 */
    Map<String, ResourceSpec> resources();
}
