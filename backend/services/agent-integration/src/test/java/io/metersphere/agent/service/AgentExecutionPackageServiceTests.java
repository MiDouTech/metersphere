package io.metersphere.agent.service;

import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentExecutionPackageServiceTests {
    JdbcTemplate jdbc;
    AgentExecutionReuseAccess authorization;
    AgentExecutionPackageService service;

    @BeforeEach void setup() throws Exception {
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE project(id VARCHAR(64) PRIMARY KEY)");
        jdbc.update("INSERT INTO project(id) VALUES ('p')");
        String sql=Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_174__execution_reuse_packages.sql"));
        for(String statement:sql.split(";")) if(!statement.isBlank()) jdbc.execute(statement);
        authorization=mock(AgentExecutionReuseAccess.class);
        when(authorization.authorize(anyString(),anyBoolean(),anyString(),anyString())).thenReturn("user");
        service=new AgentExecutionPackageService(jdbc,authorization);
    }

    @Test void candidateIsDurableAndSameRequestReplaysWithoutAnotherVersion() {
        var args=candidate();
        var first=service.saveCandidate(args);
        assertEquals(first,service.saveCandidate(args));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ai_execution_package_version",Integer.class));
        var changed=new LinkedHashMap<>(args);changed.put("name","changed");
        assertThrows(RuntimeException.class,()->service.saveCandidate(changed));
        assertEquals(1,service.search(Map.of("projectId","p")).size());
        var fractional=new LinkedHashMap<>(args);fractional.put("requestId","fractional-revision");fractional.put("packageId",first.get("packageId"));fractional.put("expectedRevision",0.5);
        assertThrows(RuntimeException.class,()->service.saveCandidate(fractional));
    }

    @Test void readsRecheckAuthorizationAndRejectCrossProjectVersion() {
        var created=service.saveCandidate(candidate());
        assertThrows(RuntimeException.class,()->service.getVersion(Map.of("projectId","other","versionId",created.get("versionId"))));
        doThrow(new IllegalStateException("revoked")).when(authorization).authorize(eq("p"),eq(false),anyString(),anyString());
        assertThrows(RuntimeException.class,()->service.getVersion(Map.of("projectId","p","versionId",created.get("versionId"))));
    }

    @Test void uploadRetriesDoNotAppendTwiceAndCompletionChecksManifestEntrypoint() throws Exception {
        var created=service.saveCandidate(candidate());
        var output=new java.io.ByteArrayOutputStream();
        try(var zip=new java.util.zip.ZipOutputStream(output)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("tests/activity.ts"));
            zip.write("export const activity = true;".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
        }
        byte[] bytes=output.toByteArray();String hash=org.apache.commons.codec.digest.DigestUtils.sha256Hex(bytes);
        var prepared=service.prepareUpload(Map.of("projectId","p","versionId",created.get("versionId"),"size",bytes.length,"sha256",hash,"requestId","upload-1"));
        var chunk=Map.<String,Object>of("projectId","p","uploadId",prepared.get("uploadId"),"offset",0,"base64",Base64.getEncoder().encodeToString(bytes),"sha256",hash,"requestId","chunk-1");
        assertEquals(service.uploadChunk(chunk),service.uploadChunk(chunk));
        var completed=service.completeUpload(Map.of("projectId","p","uploadId",prepared.get("uploadId"),"requestId","complete-1"));
        assertEquals(hash,completed.get("sha256"));
        var downloaded=service.download(Map.of("projectId","p","versionId",created.get("versionId"),"offset",0));
        assertArrayEquals(bytes,Base64.getDecoder().decode((String)downloaded.get("base64")));
    }

    @Test void publicationWithoutVerifiedRunIsRejected() {
        var candidate=service.saveCandidate(candidate());
        assertThrows(RuntimeException.class,()->service.publish(Map.of("projectId","p","versionId",candidate.get("versionId"),"requestId","publish-1","expectedRevision",0,"validationSessionId","missing")));
        assertNull(jdbc.queryForObject("SELECT current_version_id FROM ai_execution_package WHERE id=?",String.class,candidate.get("packageId")));
    }

    @Test void compatibleSuccessfulValidationPublishesImmutableVersionAndRequiresPublishRole() {
        var args=candidate();var created=service.saveCandidate(args);String hash="b".repeat(64);
        jdbc.update("UPDATE ai_execution_package_version SET bundle_hash=?,bundle_bytes=? WHERE id=?",hash,new byte[]{1},created.get("versionId"));
        jdbc.execute("CREATE TABLE agent_run_lifecycle(session_id VARCHAR(64) PRIMARY KEY,phase VARCHAR(24),outcome VARCHAR(24))");
        jdbc.update("INSERT INTO agent_run_lifecycle VALUES ('validation','TERMINAL','SUCCESS')");
        var validation=new LinkedHashMap<String,Object>((Map<String,Object>)args.get("manifest"));
        validation.put("versionId",created.get("versionId"));validation.put("sha256",hash);validation.put("passed",true);
        validation.put("caseId","case");validation.put("submissionId","submission");
        jdbc.update("INSERT INTO ai_execution_reuse_progress(id,project_id,source_type,source_id,revision,state_json,actor_id,update_time) VALUES ('progress','p','EXTERNAL_SESSION','validation',1,?,'user',1)",AgentExecutionPackageService.canonical(Map.of("packageValidation",validation)));
        var external=mock(ExternalExecutorService.class);org.springframework.test.util.ReflectionTestUtils.setField(service,"external",external);
        jdbc.execute("CREATE TABLE agent_run_submission(session_id VARCHAR(64),submission_id VARCHAR(64))");jdbc.update("INSERT INTO agent_run_submission VALUES ('validation','submission')");
        var executions=mock(AgentDirectExecutionService.class);
        when(executions.reportForPackage(anyMap())).thenReturn(Map.of("result","SUCCESS","gateStatus","ACCEPTED","contentHash","a".repeat(64),"facts",Map.of(
            "intent",Map.of("packageVersionId",created.get("versionId"),"bundleHash",hash),
            "definition",Map.of("steps",List.of(Map.of("num",1))),
            "assertionResults",List.of(Map.of("assertionId","check","originalStepNums",List.of(1),"status","PASS","actual","verified","evidenceIds",List.of("evidence"))))));
        org.springframework.test.util.ReflectionTestUtils.setField(service,"executions",executions);
        var request=Map.<String,Object>of("projectId","p","versionId",created.get("versionId"),"requestId","publish-ok","expectedRevision",0,"validationSessionId","validation");
        var published=service.publish(request);
        assertEquals(published,service.publish(request));
        assertEquals(created.get("versionId"),jdbc.queryForObject("SELECT current_version_id FROM ai_execution_package WHERE id=?",String.class,created.get("packageId")));
        verify(authorization,atLeastOnce()).authorize("p",true,"AI_EXECUTION:PUBLISH","EXECUTION_WRITE");
        verify(external).requireSessionReference("p","validation");
    }

    static Map<String,Object> candidate() {
        return new LinkedHashMap<>(Map.of("projectId","p","requestId","create-1","name","activity", "manifest",Map.of(
            "schemaVersion","execution-package.v1","engine","PLAYWRIGHT","engineVersion","1.54.2",
            "entrypoint","tests/activity.ts","caseHash","a".repeat(64),"environmentRef","test","role","operator")));
    }
}
