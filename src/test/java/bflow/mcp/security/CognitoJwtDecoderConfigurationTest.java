package bflow.mcp.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class CognitoJwtDecoderConfigurationTest {

    private static final String RESOURCE = "https://mcp.bflow-studio.com";

    @Test
    void rejectsAccessTokenWithoutAudienceWithoutThrowing() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("sub", "user")
                .build();

        var result = CognitoJwtDecoderConfiguration.audienceValidator(RESOURCE).validate(jwt);

        assertThat(result.hasErrors()).isTrue();
        assertThat(result.getErrors()).anySatisfy(error ->
                assertThat(error.getDescription()).contains("not bound to this MCP server"));
    }

    @Test
    void acceptsAccessTokenBoundToTheMcpAudience() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("sub", "user")
                .claim("aud", RESOURCE)
                .build();

        var result = CognitoJwtDecoderConfiguration.audienceValidator(RESOURCE).validate(jwt);

        assertThat(result.hasErrors()).isFalse();
    }
}
