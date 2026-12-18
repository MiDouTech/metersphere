package io.metersphere.agent.service;

import io.metersphere.agent.service.WhiteboxAnalyzer.*;
import java.nio.file.*;
import io.metersphere.agent.controller.WhiteboxController;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WhiteboxServiceTest {
    private static final String BASE = "a".repeat(40), HEAD = "b".repeat(40);
    private static final String XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">
        <report name="module"><sessioninfo id="agent" start="100" dump="105"/>
        <package name="app"><sourcefile name="A.java">
        <line nr="2" mi="1" ci="2" mb="1" cb="1"/>
        <line nr="3" mi="1" ci="0" mb="2" cb="0"/>
        <line nr="4" mi="0" ci="2" mb="0" cb="0"/>
        <counter type="BRANCH" missed="3" covered="1"/>
        </sourcefile></package></report>
        """;
    private static final List<Change> CHANGES = List.of(change(2),change(3),change(5),
        new Change("app/B.java",3,null,null,null));

    private static Change change(int nr) {
        return new Change("app/A.java",nr,null,null,null);
    }

    private Request request(String xml, List<Change> changes) {
        return new Request("project","id",BASE,HEAD,"build",
            new Manifest(BASE,HEAD,"build",true,xml == null ? null : WhiteboxAnalyzer.digest(xml),changes,
                Map.of("app/B.java","app/B*"),10,2),xml);
    }

    @Test void changedLinesOnly() {
        Report report = WhiteboxAnalyzer.analyze(request(XML,CHANGES));
        assertEquals("MEASURED", report.status());
        assertEquals(2,report.lines());
        assertEquals(1,report.coveredLines());
        assertEquals(1,report.coveredBranches());
        assertEquals(3,report.missedBranches());
        assertEquals(List.of("COVERED","MISSED","NON_EXECUTABLE","EXCLUDED"),
            report.details().stream().map(Detail::state).toList());
        assertEquals("NOT_APPLICABLE", WhiteboxAnalyzer.analyze(request(XML,List.of(change(5)))).status());
    }

    @Test void incompleteCollection() {
        assertEquals("MISSING",WhiteboxAnalyzer.analyze(request(null,CHANGES)).status());
        assertEquals("COLLECTION_FAILED",WhiteboxAnalyzer.analyze(request(XML.replace("sessioninfo","absent"),CHANGES)).status());
        assertEquals("UNMAPPED",WhiteboxAnalyzer.analyze(request(XML.replace("A.java","Other.java"),CHANGES)).status());
        assertEquals("UNMAPPED",WhiteboxAnalyzer.analyze(request(XML.replace("missed=\"3\"","missed=\"4\""),CHANGES)).status());
        assertThrows(BusinessGovernanceException.class,()->WhiteboxAnalyzer.analyze(request(XML,List.of(change(2),change(2)))));
        var error = assertThrows(BusinessGovernanceException.class,()->WhiteboxAnalyzer.analyze(request("<report>PRIVATE",CHANGES)));
        assertFalse(error.getMessage().contains("PRIVATE"));
    }

    @Test void mismatchedEvidence() {
        Manifest m = request(XML,CHANGES).manifest();
        for (var q : List.of(new Request("p","a",BASE,"c".repeat(40),"build",m,XML),
                new Request("p","a",BASE,HEAD,"other",m,XML),
                new Request("p","a",BASE,HEAD,"build",m,XML+" ")))
            assertThrows(BusinessGovernanceException.class,()->WhiteboxAnalyzer.analyze(q));
    }

    @Test void migrateStoreReplayAndIsolate() throws Exception {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1"));
        jdbc.execute(Files.readString(Path.of("../../framework/domain/src/main/resources/migration/3.7.2/ddl/V3.7.2_189__whitebox_report.sql")));
        var access = mock(AgentExecutionReuseAccess.class);
        var service = new WhiteboxService(jdbc,access);
        when(access.authorize("project",true,"AI_EXECUTION:RUN",null)).thenReturn("operator");
        var mvc = MockMvcBuilders.standaloneSetup(new WhiteboxController(service))
            .setControllerAdvice(new io.metersphere.system.controller.handler.ResultResponseBodyAdvice()).build();
        String body = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(request(XML,CHANGES));
        mvc.perform(post("/ai/whitebox").contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.missedBranches").value(3));
        mvc.perform(get("/api/ai/whitebox/id").param("projectId","project"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.coveredLines").value(1));
        mvc.perform(get("/ai/whitebox/id").param("projectId","other"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.traceId").isNotEmpty());
        mvc.perform(post("/ai/whitebox").contentType("application/json").content(body.replaceFirst(HEAD,"c".repeat(40))))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WHITEBOX_BUILD_CONFLICT"));
        var first = service.receive(request(XML,CHANGES));
        assertEquals(first, service.receive(request(XML,CHANGES)));
        assertEquals(1, service.history("project",1).size());
        assertEquals(first, service.detail("project","id"));
        assertThrows(BusinessGovernanceException.class,()->service.detail("other","id"));
        assertThrows(BusinessGovernanceException.class,()->service.receive(request(XML,List.of(change(4)))));
        when(access.authorize("project",true,"AI_EXECUTION:RUN",null)).thenThrow(AgentBusinessAccess.denied());
        assertThrows(io.metersphere.sdk.exception.MSException.class,()->service.receive(request(XML,CHANGES)));
        verify(access,atLeastOnce()).authorize("project",false,"AI_EXECUTION:READ",null);
    }
}
