package io.metersphere.agent.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import io.metersphere.agent.service.QualityEvidence.*;

class QualityEvidenceTests {
    @Test void apifoxSeparatesNodeErrorsBusinessFailuresAndAbsentAssertions() {
        String json="""
            {"projectId":"p","scenarioId":"sc","environmentId":"env","reportSha256":"HASH","approvalHash":"HASH",
            "snapshotSha256":"HASH","cliSha256":"HASH","incomplete":false,"engineError":false,
            "nodeFailure":false,"exitCode":0,"failureCount":0,"steps":[{"httpStatus":200,"businessCode":"MISMATCH"}],
            "stats":{"requests":{"total":1,"failed":0},"assertions":{"total":0,"failed":0},"steps":{"total":1,"failed":0}}}
            """.replace("HASH","a".repeat(64));
        java.util.function.Function<String,ApiSummary> analyze=s ->
                (ApiSummary) QualityEvidence.analyze(new Input("p","APIFOX",null,s,null));
        var result=analyze.apply(json);
        assertEquals(1,result.mismatches());
        assertEquals(0,result.httpErrors());
        assertEquals(0,result.assertions());
        assertFalse(result.nodeFailure());
        assertTrue(analyze.apply(json.replace("200","null").replace("MISMATCH","UNKNOWN")).incomplete());
        assertTrue(analyze.apply(json.replace("\"exitCode\":0","\"exitCode\":2")).nodeFailure());
        assertThrows(BusinessGovernanceException.class,()->analyze.apply(json.replace("\"p\"","\"foreign\"")));
        assertThrows(BusinessGovernanceException.class,()->analyze.apply(json.replace("200","999")));
        assertThrows(BusinessGovernanceException.class,()->analyze.apply(json.replace("MISMATCH","UNEXPECTED")));
    }
    @Test void endpointBindsActorAndReturnsSafeValidationErrors() throws Exception {
        var access = org.mockito.Mockito.mock(AgentExecutionReuseAccess.class);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(new io.metersphere.agent.controller.QualityEvidenceController(access))
                .setControllerAdvice(new io.metersphere.system.controller.handler.ResultResponseBodyAdvice()).build();
        String url = "/ai/quality/evidence";
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var csv = "timeStamp,elapsed,success\n100,22,true";
        var post = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType("application/json");
        var input = new Input("p","JTL",null,csv,null);
        mvc.perform(post.content(mapper.writeValueAsBytes(input)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.p95Ms").value(22));
        org.mockito.Mockito.verify(access).authorize("p",false,"AI_EXECUTION:READ",null);
        org.mockito.Mockito.verify(access).authorize("p",true,"AI_EXECUTION:RUN",null);
        var bad = new Input("p","JTL",null,"private-value",null);
        var error = mvc.perform(post.content(mapper.writeValueAsBytes(bad)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.traceId").exists())
                .andReturn();
        assertFalse(error.getResponse().getContentAsString().contains("private-value"));
        org.mockito.Mockito.when(access.authorize("p",true,"AI_EXECUTION:RUN",null))
                .thenThrow(AgentBusinessAccess.denied());
        mvc.perform(post.content(mapper.writeValueAsBytes(input)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void preservesIdsAndCountsIndependentDifferences() {
        var d = (Difference) QualityEvidence.analyze(new Input("p","COMPARE",
                "\ufeffid,name\r\n001,a\r\n002,b", "id,name\n001,\"x,y\"\n001,z\n1,q","id"));
        assertEquals(2, d.expected());
        assertEquals(3, d.actual());
        assertEquals("002",d.missingSample().getFirst());
        assertEquals("1",d.extraSample().getFirst());
        assertEquals("001",d.duplicateSample().getFirst());
        assertEquals(1,d.duplicateRows());
    }
    @Test void rejectsInvalidOrAmbiguousEvidence() {
        for (String text : new String[]{"id","id,id\n1,2","id\n1\n1","other\na","id\n\"private"}) {
            var e = assertThrows(BusinessGovernanceException.class, () ->
                    QualityEvidence.analyze(new Input("p","COMPARE",text,"id\na","id")));
            assertFalse(e.getMessage().contains("private"));
        }
        for(String value : new String[]{"falseX","true"}) {
            assertThrows(BusinessGovernanceException.class, () ->
                    QualityEvidence.analyze(new Input("p","JTL",null,"timeStamp,elapsed,success\n0,0,"+value,null)));
        }
    }
    @Test void nearestRankIncludesFailedSamples() {
        StringBuilder csv = new StringBuilder("timeStamp,elapsed,success\n");
        for(int i=1;i<=100;i++) csv.append("1000,").append(i).append(",").append(i!=100).append("\n");
        var samples = (Samples) QualityEvidence.analyze(new Input("p","JTL",null,csv.toString(),null));
        assertEquals(100,samples.count());
        assertEquals(1,samples.errors());
        assertEquals(100,samples.durationMs());
        assertEquals(95,samples.p95Ms());
        assertEquals(99,samples.p99Ms());
        assertEquals(1000d,samples.samplesPerSecond());
        assertTrue(samples.timings().isEmpty());
        assertEquals(5,samples.slowest().size());
        assertEquals(100,samples.slowest().getFirst().get("record"));
        assertEquals(false,samples.slowest().getFirst().get("success"));
        assertEquals(96,samples.slowest().getLast().get("record"));
    }

    @Test void timingColumnsAreIndependentAndNeverEchoLabels() throws Exception {
        String csv="""
            timeStamp,elapsed,success,Connect,Latency,gcPauseMs,sqlDurationMs,label
            1000,500,true,8,402,,300,private
            1001,500,false,0,0,30,,secret
            1002,50,true,0,44,0,2,rawSql
            """;
        var result = (Samples) QualityEvidence.analyze(new Input("p","JTL",null,csv,null));
        assertEquals(new Timing(3,8,8,1),result.timings().get("Connect"));
        assertEquals(new Timing(3,402,402,1),result.timings().get("Latency"));
        assertEquals(new Timing(2,30,30,2),result.timings().get("gcPauseMs"));
        assertEquals(new Timing(2,300,300,1),result.timings().get("sqlDurationMs"));
        assertEquals(1,result.slowest().getFirst().get("record"));
        assertFalse(result.slowest().getFirst().containsKey("gcPauseMs"));
        String json=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(result);
        for(String field:java.util.List.of("private","secret","rawSql","label")) assertFalse(json.contains(field));
    }

    @Test void invalidOptionalTimingNeverLeaksSource() {
        for (String invalid : java.util.List.of("-1","private","9223372036854775808")) {
            var input=new Input("p","JTL",null,"timeStamp,elapsed,success,sqlDurationMs\n1,20,true,"+invalid,null);
            var error=assertThrows(BusinessGovernanceException.class, () -> QualityEvidence.analyze(input));
            assertFalse(error.getMessage().contains(invalid));
        }
    }
}
