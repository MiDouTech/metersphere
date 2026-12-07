package io.metersphere.agent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import io.metersphere.agent.security.AgentTokenContext;
import io.metersphere.agent.tool.functional.AgentExecutionArchiveTools;
import io.metersphere.system.domain.AgentToken;
import java.util.*;
import org.junit.jupiter.api.*;

class AgentRunArchiveToolsTests {
  AgentBusinessAccess access;
  AgentExecutionArchiveService service;
  @BeforeEach void setup(){
    access=mock(AgentBusinessAccess.class);service=mock(AgentExecutionArchiveService.class);
    var token=new AgentToken();token.setId("t");token.setUserId("u");token.setProjectId("p");AgentTokenContext.set(token);when(access.activeToken()).thenReturn(token);
  }
  @AfterEach void cleanup(){AgentTokenContext.clear();}
  @Test void externalArchiveUsesSourcePermissionsWithoutUnrelatedCaseReadGate(){
    when(service.prepare("EXTERNAL_SESSION","s","u","p")).thenReturn(Map.of("id","archive","projectId","p"));
    var tool=new AgentExecutionArchiveTools().executionArchivePrepare(service,access);
    assertNotNull(tool.execute(Map.of("projectId","p","sourceType","EXTERNAL_SESSION","sourceId","s")));
    verify(access,never()).project(eq("p"),eq("FUNCTIONAL_CASE:READ"),anyBoolean(),anyString());
    verify(service).prepare("EXTERNAL_SESSION","s","u","p");
  }
  @Test void tokenWhitelistIsCheckedBeforeAnySourceLookup(){
    var tool=new AgentExecutionArchiveTools().executionArchivePrepare(service,access);
    assertThrows(RuntimeException.class,()->tool.execute(Map.of("projectId","outside","sourceType","EXTERNAL_SESSION","sourceId","s")));
    verifyNoInteractions(service);
  }
}
