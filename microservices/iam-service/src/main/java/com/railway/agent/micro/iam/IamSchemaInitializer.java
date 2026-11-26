package com.railway.agent.micro.iam;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;

/**
 * 本地演示模式下初始化 IAM 的权威表结构、微服务扩展和演示数据。
 *
 * <p>初始化器只在应用启动阶段运行，通过核心表是否存在判断是否需要装载；已有数据库不会重复插入。
 * 若 SQL 执行中途失败，可能留下部分结构，此时必须显式启用 H2 专用重置开关重新初始化。</p>
 */
@Component
@ConditionalOnProperty(name = "app.demo-mode", havingValue = "true")
public class IamSchemaInitializer implements ApplicationRunner {
    /** 用于读取数据库产品名并在初始化脚本期间复用同一连接。 */
    private final DataSource dataSource;
    /** 执行表存在性检查和可选的演示库重置，不暴露给 Controller 或业务 Service。 */
    private final JdbcTemplate jdbc;
    /** 仅用于本地修复损坏的 H2 演示数据；默认关闭，且执行前再次校验数据库类型。 */
    private final boolean resetDemoData;

    /** 注入初始化依赖；重置参数由部署配置显式提供，避免意外执行破坏性语句。 */
    public IamSchemaInitializer(DataSource dataSource, JdbcTemplate jdbc,
            @Value("${app.demo-reset:false}") boolean resetDemoData) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.resetDemoData = resetDemoData;
    }

    /**
     * 在容器完成启动后执行一次性初始化。
     *
     * <p>这不是业务事务：DDL 和演示数据装载必须直接使用数据库连接。任何初始化异常都会终止应用启动，
     * 防止服务带着不完整身份结构对外提供登录和授权能力。</p>
     */
    @Override
    public void run(ApplicationArguments args) throws Exception {
        // 重置开关只用于本地演示库修复；生产环境必须保持关闭，避免误删既有业务数据。
        if (resetDemoData) {
            // DROP ALL OBJECTS 是 H2 专用破坏性语句，启动前再次校验数据库类型，形成误配置安全边界。
            try (Connection connection = dataSource.getConnection()) {
                if (!"H2".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
                    throw new IllegalStateException("app.demo-reset is only supported for the local H2 demo database");
                }
            }
            jdbc.execute("DROP ALL OBJECTS");
        }
        // 以租户核心表作为初始化标记；查询 information_schema 可在空库上安全执行，并兼容不同数据库大小写策略。
        Long tables = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE lower(table_name)='sys_tenant'", Long.class);
        // 已存在核心表即视为已初始化，避免持久化演示库每次重启都重复写入种子数据。
        if (tables != null && tables > 0) {
            return;
        }
        try (Connection connection = dataSource.getConnection()) {
            // SQL 源文件固定为 UTF-8；显式指定编码，避免 Windows 默认字符集把中文演示数据写入为乱码。
            ScriptUtils.executeSqlScript(connection, encodedScript("db/demo/schema.sql"));
            // 微服务扩展脚本同样按 UTF-8 读取，保证注释、枚举值与结构定义跨平台一致。
            ScriptUtils.executeSqlScript(connection, encodedScript("db/V3__microservice_support.sql"));
            // 演示数据集中包含中文租户、用户和 Prompt；编码错误会直接影响登录身份与 Agent 输出。
            ScriptUtils.executeSqlScript(connection, encodedScript("db/demo/data.sql"));
        }
    }

    /** 将类路径 SQL 包装为显式 UTF-8 资源，隔离 JVM file.encoding 与运行操作系统差异。 */
    private EncodedResource encodedScript(String location) {
        return new EncodedResource(new ClassPathResource(location), StandardCharsets.UTF_8);
    }
}
