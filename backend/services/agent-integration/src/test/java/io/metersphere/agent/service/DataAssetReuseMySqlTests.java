package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfSystemProperty(named="quality.mysql",matches="true")
class DataAssetReuseMySqlTests {
  private static DriverManagerDataSource source(String database) {
    return new DriverManagerDataSource("jdbc:mysql://127.0.0.1:13326/"+database+"?useSSL=false&allowPublicKeyRetrieval=true","root","quality-test-only");
  }
  @Test void qualificationFilteringAndConsumptionUseRealVersionedMetadata() throws Exception {
    var admin=new JdbcTemplate(source("quality_verify"));
    assertEquals(Path.of(System.getProperty("quality.mysql.datadir")).toRealPath(),Path.of(admin.queryForObject("SELECT @@datadir",String.class)).toRealPath());
    String database="reuse_quality_"+UUID.randomUUID().toString().replace("-","");
    admin.execute("CREATE DATABASE "+database+" CHARACTER SET utf8mb4");
    try {
      var jdbc=new JdbcTemplate(source(database));
      var root=Path.of("").toAbsolutePath();while(!Files.exists(root.resolve("backend/framework/domain")))root=root.getParent();
      for(String file:List.of("160__data_assets","167__data_asset_record_usage"))
        for(String sql:Files.readString(root.resolve("backend/framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_"+file+".sql")).split(";"))if(!sql.isBlank())jdbc.execute(sql);
      jdbc.execute("CREATE TABLE data_asset_source_quarantine(asset_id varchar(64),restored boolean)");
      jdbc.execute("CREATE TABLE project(id varchar(64),name varchar(64),organization_id varchar(64),deleted boolean,enable boolean)");
      jdbc.execute("CREATE TABLE test_asset_relation(source_asset_id varchar(64),target_asset_id varchar(64),project_id varchar(64))");
      jdbc.update("INSERT INTO project VALUES('p','测试项目','org',0,1)");
      var access=mock(GlobalAssetAccess.class);when(access.authorize(any(),anyString())).thenReturn(new GlobalAssetAccess.Scope("org","actor"));
      var service=new DataAssetService(jdbc,access);
      var projectAccess=mock(AgentBusinessAccess.class);when(projectAccess.userHasPermission(anyString(),anyString(),anyString())).thenReturn(true);
      ReflectionTestUtils.setField(service,"projectAccess",projectAccess);
      var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
      var reuse=Map.<String,Object>of("purpose","验证活动查询","usageInstructions","使用前只读确认活动存在","environmentRef","test-env","reuseConditions","只允许测试环境只读操作","cleanupStatus","RETAINED");
      var ready=tx.execute(status->service.save(null,Map.of("name","活动查询样本","content",List.of(Map.of("activityId","1")),"reuse",reuse)));
      var pending=tx.execute(status->service.save(null,Map.of("name","待确认的活动数据","content",List.of(Map.of("activityId","2")))));
      var expired=new HashMap<String,Object>(reuse);expired.put("validUntil","2000-01-01T00:00:00Z");
      tx.execute(status->service.save(null,Map.of("name","历史过期活动样本","content",List.of(Map.of("activityId","3")),"reuse",expired)));
      var stopped=new HashMap<String,Object>(reuse);stopped.put("status","DISABLED");
      tx.execute(status->service.save(null,Map.of("name","停用活动样本","content",List.of(Map.of("activityId","4")),"reuse",stopped)));
      for(String state:List.of("REUSABLE","PENDING_CONFIRMATION","UNAVAILABLE","EXPIRED"))
        assertEquals(1L,((Number)service.list(null,"","",1,20,state).get("total")).longValue(),state);
      assertThrows(io.metersphere.sdk.exception.MSException.class,()->tx.execute(status->service.resolveForProject("p",pending.get("id").toString(),null)));
      String id=ready.get("id").toString(),version=ready.get("currentVersionId").toString();
      assertEquals(version,tx.execute(status->service.resolveForProject("p",id,null)).get("versionId"));
      tx.execute(status->service.save(id,Map.of("expectedRevision",1,"reuse",stopped)));
      assertThrows(io.metersphere.sdk.exception.MSException.class,()->tx.execute(status->service.resolveForProject("p",id,version)));
      assertEquals(reuse,((Map<?,?>)service.content(id,version).get("metadata")).get("reuse"));
      var concurrent=tx.execute(status->service.save(null,Map.of("name","并发停用测试数据","content",List.of(Map.of("activityId","5")),"reuse",reuse)));
      String concurrentId=concurrent.get("id").toString();
      var records=new DataAssetRecordService(jdbc,service,access);
      String recordKey=((List<Map<String,Object>>)records.page(null,concurrentId,null,1,100).get("items")).getFirst().get("recordKey").toString();
      var otherSource=source(database);var otherService=new DataAssetService(new JdbcTemplate(otherSource),access);
      var otherTx=new TransactionTemplate(new DataSourceTransactionManager(otherSource));
      var snapshotTx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
      snapshotTx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
      snapshotTx.execute(status->{
        assertEquals("REUSABLE",service.detail(concurrentId).get("admissionStatus"));
        otherTx.execute(other->otherService.save(concurrentId,Map.of("expectedRevision",1,"reuse",stopped)));
        assertEquals("REUSABLE",service.detail(concurrentId).get("admissionStatus"),"the transaction deliberately retains a stale read view");
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->records.copy(null,concurrentId,null,List.of(recordKey)));
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->service.resolveForProject("p",concurrentId,null));
        return null;
      });
      assertEquals(0L,((Number)service.list(null,"","",1,20,"REUSABLE").get("total")).longValue());
    } finally {admin.execute("DROP DATABASE "+database);}
  }
}
