package com.railway.agent.micro.iam;

import com.railway.agent.common.resource.ResourceRegistry;
import com.railway.agent.common.resource.ResourceSpec;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** IAM 拥有的身份、组织、角色、审批和集成资源。 */
@Component
public class IamResourceRegistry implements ResourceRegistry {
    @Override
    public String serviceName() {
        return "iam-service";
    }

    @Override
    public Map<String, ResourceSpec> resources() {
        Map<String, ResourceSpec> specs = new LinkedHashMap<>();
        specs.put("tenants", new ResourceSpec("sys_tenant", "tenant_id", "sys:tenant:manage", "sys:tenant:manage"));
        specs.put("orgs", new ResourceSpec("sys_org", "org_id", "sys:org:manage", "sys:org:manage"));
        specs.put("depts", new ResourceSpec("sys_dept", "dept_id", "sys:org:manage", "sys:org:manage"));
        specs.put("users", new ResourceSpec("sys_user", "user_id", "sys:user:manage", "sys:user:manage"));
        specs.put("groups", new ResourceSpec("sys_user_group", "group_id", "sys:group:manage", "sys:group:manage"));
        specs.put("roles", new ResourceSpec("sys_role", "role_id", "sys:role:grant", "sys:role:grant"));
        specs.put("data-scopes", new ResourceSpec("sys_data_scope", "scope_id", "sys:role:grant", "sys:role:grant"));
        specs.put("approvals", new ResourceSpec("sys_approval", "approval_id", "approval:view", "sys:approval:handle"));
        specs.put("approval-nodes", new ResourceSpec("sys_approval_node", "node_id", "approval:view", "sys:approval:handle"));
        specs.put("oauth-clients", new ResourceSpec("sys_oauth_client", "client_id", "integration:manage", "integration:manage"));
        specs.put("dicts", new ResourceSpec("sys_dict", "dict_id", "sys:dict:manage", "sys:dict:manage"));
        return specs;
    }
}
