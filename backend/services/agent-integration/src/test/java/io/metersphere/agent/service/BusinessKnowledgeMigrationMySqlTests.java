package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Actual MySQL DDL/storage guarantees; direct SQL fixtures are not execution evidence. */
@EnabledIfSystemProperty(named="quality.mysql",matches="true")
class BusinessKnowledgeMigrationMySqlTests {
 @Test void actualDdlPreservesLegacyAndPinsTwoIndependentRecordReferences() throws Exception {
  var ds=new SingleConnectionDataSource("jdbc:mysql://127.0.0.1:13326/quality_verify?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only",true);
  var jdbc=new JdbcTemplate(ds);String schema="knowledge_"+UUID.randomUUID().toString().replace("-","");
  try {
   jdbc.execute("CREATE DATABASE `"+schema+"` CHARACTER SET utf8mb4");jdbc.execute("USE `"+schema+"`");
   Path root=Path.of("").toAbsolutePath();while(!Files.exists(root.resolve("backend/framework/domain")))root=root.getParent();var ddl=root.resolve("backend/framework/domain/src/main/resources/migration/3.7.2/ddl");
   execute(jdbc,Files.readString(ddl.resolve("V3.7.2_150__business_understanding_assets.sql")).split("-- Independent")[0]);
   jdbc.execute("CREATE TABLE organization(id VARCHAR(64) PRIMARY KEY)");jdbc.update("INSERT INTO organization VALUES('org')");
   jdbc.execute("ALTER TABLE business_asset ADD COLUMN organization_id VARCHAR(64) NOT NULL DEFAULT 'org'");
   jdbc.update("INSERT INTO business_asset VALUES('asset','p','identity','v1',1,FALSE,1,1,'org')");
   version(jdbc,"v1",1,"LEGACY_ORIGINAL_MARKER");
   execute(jdbc,Files.readString(ddl.resolve("V3.7.2_169__business_knowledge_separation.sql")));execute(jdbc,Files.readString(ddl.resolve("V3.7.2_170__business_reuse_records.sql")));
   assertEquals("LEGACY_ORIGINAL_MARKER",jdbc.queryForObject("SELECT snapshot_json FROM business_asset_version WHERE id='v1'",String.class));
   assertEquals("1.0",jdbc.queryForObject("SELECT schema_version FROM business_asset_version WHERE id='v1'",String.class));assertEquals("LEGACY",jdbc.queryForObject("SELECT publication_state FROM business_asset_version WHERE id='v1'",String.class));
   assertFalse(jdbc.queryForList("SHOW INDEX FROM business_asset_version WHERE Key_name='idx_business_knowledge_publication'").isEmpty());assertFalse(jdbc.queryForList("SHOW INDEX FROM business_reuse_knowledge_ref WHERE Key_name='reuse_asset'").isEmpty());
   jdbc.update("INSERT INTO business_knowledge_operation VALUES('org','actor','PUBLISH','request','hash','{}',1)");assertThrows(org.springframework.dao.DuplicateKeyException.class,()->jdbc.update("INSERT INTO business_knowledge_operation VALUES('org','actor','PUBLISH','request','other','{}',2)"));
   var transaction=new TransactionTemplate(new DataSourceTransactionManager(ds));
   assertThrows(IllegalStateException.class,()->transaction.execute(status->{assertEquals(1,jdbc.update("UPDATE business_asset SET current_version_id='v2',revision=revision+1 WHERE id='asset' AND revision=1"));jdbc.update("INSERT INTO business_knowledge_draft VALUES('rollback','org','actor','p','asset','2.0',1,'DRAFT','{}',NULL,1,1)");throw new IllegalStateException("fault injection");}));
   assertEquals("v1",jdbc.queryForObject("SELECT current_version_id FROM business_asset WHERE id='asset'",String.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM business_knowledge_draft WHERE id='rollback'",Integer.class));assertEquals(0,jdbc.update("UPDATE business_asset SET revision=99 WHERE id='asset' AND revision=0"));
   for(String record:List.of("round-one","round-two")) {jdbc.update("INSERT INTO business_reuse_record VALUES(?,'org','p','LEGACY_UNATTRIBUTED',NULL,'LEGACY_UNATTRIBUTED',1,'{}',NULL,'actor',1,1)",record);jdbc.update("INSERT INTO business_reuse_knowledge_ref VALUES(?,'asset','v1','create')",record);}
   version(jdbc,"v2",2,"NEW_KNOWLEDGE");jdbc.update("UPDATE business_asset SET current_version_id='v2',revision=2 WHERE id='asset' AND revision=1");
   assertEquals(List.of("v1","v1"),jdbc.queryForList("SELECT version_id FROM business_reuse_knowledge_ref ORDER BY record_id",String.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM business_reuse_record WHERE source_id IS NULL AND source_type='LEGACY_UNATTRIBUTED'",Integer.class));assertEquals("LEGACY_ORIGINAL_MARKER",jdbc.queryForObject("SELECT snapshot_json FROM business_asset_version WHERE id='v1'",String.class));
  } finally {jdbc.execute("USE quality_verify");jdbc.execute("DROP DATABASE IF EXISTS `"+schema+"`");ds.destroy();}
 }
 private static void version(JdbcTemplate jdbc,String id,int n,String snapshot){jdbc.update("INSERT INTO business_asset_version(id,asset_id,project_id,version_no,base_version,title,system_key,module_key,flow_key,page_keys_json,snapshot_json,content_hash,branch_count,status,actor_id,create_time) VALUES(?,'asset','p',?,?,'title','system','module','flow','[]',?,'hash',1,'CURRENT','actor',1)",id,n,n-1,snapshot);}
 private static void execute(JdbcTemplate jdbc,String sql){for(String statement:sql.split(";"))if(!statement.isBlank())jdbc.execute(statement);}
}
