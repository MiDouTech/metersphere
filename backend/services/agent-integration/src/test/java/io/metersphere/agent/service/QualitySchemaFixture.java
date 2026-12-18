package io.metersphere.agent.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.jdbc.core.JdbcTemplate;

final class QualitySchemaFixture {
    private QualitySchemaFixture() {}

    static void addDataReferences(JdbcTemplate jdbc) throws IOException {
        addTable(jdbc, "V3.7.2_191__business_instance_reservation.sql", "agent_business_reservation");
        addTable(jdbc, "V3.7.2_192__case_import_data_requirement.sql", "functional_case_data_requirement");
        jdbc.execute("CREATE TABLE functional_case(id VARCHAR(64) PRIMARY KEY, project_id VARCHAR(64), "
                + "deleted BOOLEAN, update_time BIGINT)");
    }

    static void addTable(JdbcTemplate jdbc, String migration, String table) throws IOException {
        Path root = Path.of("").toAbsolutePath();
        Path ddl = Path.of("backend/framework/domain/src/main/resources/migration/3.7.2/ddl");
        while (root != null && !Files.isDirectory(root.resolve(ddl))) root = root.getParent();
        if (root == null) throw new IOException("Migration directory missing");
        String sql = Files.readString(root.resolve(ddl).resolve(migration));
        int start = sql.indexOf("CREATE TABLE " + table + " (");
        int end = sql.indexOf(';', start);
        if (start < 0 || end < 0) throw new IOException("Missing schema for " + table);
        jdbc.execute(sql.substring(start, end));
    }
}
