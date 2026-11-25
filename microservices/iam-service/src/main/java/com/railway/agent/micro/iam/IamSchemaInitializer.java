package com.railway.agent.micro.iam;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.List;

/** 首次启动本地 H2 时初始化权威结构和演示数据；持久库重启不会重复插入。 */
@Component
@ConditionalOnProperty(name = "app.demo-mode", havingValue = "true")
public class IamSchemaInitializer implements ApplicationRunner {
    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    public IamSchemaInitializer(DataSource dataSource, JdbcTemplate jdbc) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Long tables = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE lower(table_name)='sys_tenant'", Long.class);
        if (tables != null && tables > 0) {
            return;
        }
        try (Connection connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/demo/schema.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/V3__microservice_support.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/demo/data.sql"));
        }
    }
}
