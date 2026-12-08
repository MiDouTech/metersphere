package io.metersphere.agent.security;

import io.metersphere.agent.constants.AgentTokenScope;
import io.metersphere.system.domain.AgentToken;
import io.metersphere.system.mapper.AgentTokenMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentTokenServiceTests {

    private static final String RAW_TOKEN = "synthetic-legacy-token";

    @InjectMocks
    private AgentTokenService agentTokenService;

    @Mock
    private AgentTokenMapper agentTokenMapper;

    @Test
    void validBearerTokenShouldPassValidation() {
        AgentToken token = buildToken(AgentTokenScope.FUNCTIONAL_ALL, null);
        when(agentTokenMapper.selectByTokenHash(eq(DigestUtils.sha256Hex(RAW_TOKEN)))).thenReturn(token);

        AgentToken validated = agentTokenService.validateBearerToken("Bearer " + RAW_TOKEN);
        Assertions.assertNotNull(validated);
        Assertions.assertTrue(agentTokenService.hasScope(validated, AgentTokenScope.FUNCTIONAL_SUBMIT));
    }

    @Test
    void historicalReadScopeDoesNotOverrideCurrentUserAuthorization() {
        AgentToken token = buildToken(AgentTokenScope.FUNCTIONAL_READ, null);

        Assertions.assertTrue(agentTokenService.hasScope(token, AgentTokenScope.FUNCTIONAL_SUBMIT));
        Assertions.assertTrue(agentTokenService.hasScope(token, AgentTokenScope.FUNCTIONAL_READ));
    }

    @Test
    void expiredTokenShouldBeRejected() {
        AgentToken token = buildToken(AgentTokenScope.FUNCTIONAL_ALL, System.currentTimeMillis() - 1000);
        when(agentTokenMapper.selectByTokenHash(eq(DigestUtils.sha256Hex(RAW_TOKEN)))).thenReturn(token);

        Assertions.assertNull(agentTokenService.validateBearerToken("Bearer " + RAW_TOKEN));
    }

    @Test
    void invalidTokenShouldBeRejected() {
        when(agentTokenMapper.selectByTokenHash(eq(DigestUtils.sha256Hex("msat_invalid")))).thenReturn(null);

        Assertions.assertNull(agentTokenService.validateBearerToken("Bearer msat_invalid"));
        Assertions.assertNull(agentTokenService.validateBearerToken(null));
    }

    @Test
    void compromisedFixtureRecordsShouldBeRejected() {
        for (String id : new String[]{"agent-token-demo-001", "agent-token-demo-read", "agent-token-demo-all"}) {
            String rawToken = "synthetic-token-for-" + id;
            AgentToken token = buildToken(AgentTokenScope.AGENT_ALL, null);
            token.setId(id);
            when(agentTokenMapper.selectByTokenHash(eq(DigestUtils.sha256Hex(rawToken)))).thenReturn(token);

            Assertions.assertNull(agentTokenService.validateBearerToken("Bearer " + rawToken));
        }
    }

    @Test
    void generatedV2FixtureTokenShouldPassValidation() {
        String publicId = "a1b2c3d4e5f6";
        String rawSecret = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        AgentToken token = buildToken(AgentTokenScope.AGENT_ALL, System.currentTimeMillis() + 60_000);
        token.setId("generated-fixture-token");
        token.setSecretHash(DigestUtils.sha256Hex(rawSecret));
        when(agentTokenMapper.selectByPublicId(eq(publicId))).thenReturn(token);

        Assertions.assertSame(token, agentTokenService.validateBearerToken("Bearer msat_" + publicId + "_" + rawSecret));
    }

    private AgentToken buildToken(String scopes, Long expireTime) {
        AgentToken token = new AgentToken();
        token.setId("token-001");
        token.setUserId("admin");
        token.setScopes(scopes);
        token.setExpireTime(expireTime);
        token.setEnable(true);
        return token;
    }

    @Test
    void disabledRevokedAndInactiveRecordsAreRejectedEvenIfMapperReturnsThem() {
        AgentToken token = buildToken(AgentTokenScope.FUNCTIONAL_READ, null);
        when(agentTokenMapper.selectByTokenHash(eq(DigestUtils.sha256Hex(RAW_TOKEN)))).thenReturn(token);
        token.setEnable(false);
        Assertions.assertNull(agentTokenService.validateBearerToken("Bearer " + RAW_TOKEN));
        token.setEnable(true);
        token.setRevokedAt(1L);
        Assertions.assertNull(agentTokenService.validateBearerToken("Bearer " + RAW_TOKEN));
        token.setRevokedAt(null);
        token.setStatus("REVOKED");
        Assertions.assertNull(agentTokenService.validateBearerToken("Bearer " + RAW_TOKEN));
        token.setStatus("ACTIVE");
        Assertions.assertNotNull(agentTokenService.validateBearerToken("Bearer " + RAW_TOKEN));
    }
}
