package bflow.mcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.view.RedirectView;

import bflow.mcp.support.AbstractToolIntegrationTest;

/**
 * Native Cognito CIMD pass-through at the controller-bean level, in its
 * own context because the allowlist is a startup property. Cognito owns
 * metadata document and redirect validation; the token call goes through
 * {@link #mockBflowApi}, as in {@link DcrShimIntegrationTest}.
 */
class CimdIntegrationTest extends AbstractToolIntegrationTest {

    private static final String CLIENT_ID = "https://claude.ai/oauth/mcp-oauth-client-metadata";
    private static final String REDIRECT_URI = "https://claude.ai/api/mcp/auth_callback";
    private static final String COGNITO_TOKEN_URL =
            "https://example.auth.us-east-1.amazoncognito.com/oauth2/token";

    @DynamicPropertySource
    static void cimdProperties(final DynamicPropertyRegistry registry) {
        registry.add("bflow.mcp.proxy.cimd.allowed-client-ids", () -> CLIENT_ID);
    }

    @Autowired
    private OAuthProxyController proxyController;

    @Autowired
    private ClientRegistrationController registrationController;

    @Autowired
    private AuthorizationServerMetadataController metadataController;

    @Test
    void authorizePassesNativeCimdClientIdentityRedirectAndResourceToCognito() {
        RedirectView redirect = proxyController.authorize(Map.of(
                "client_id", CLIENT_ID,
                "redirect_uri", REDIRECT_URI,
                "state", "callers-original-state",
                "code_challenge", "abc123",
                "code_challenge_method", "S256",
                "resource", "https://mcp.bflow-studio.com"));

        assertThat(redirect.getUrl()).startsWith("https://example.auth.us-east-1.amazoncognito.com/oauth2/authorize");
        assertThat(redirect.getUrl()).contains("client_id=https%3A%2F%2Fclaude.ai%2Foauth%2Fmcp-oauth-client-metadata");
        assertThat(redirect.getUrl()).contains("redirect_uri=https%3A%2F%2Fclaude.ai%2Fapi%2Fmcp%2Fauth_callback");
        assertThat(redirect.getUrl()).contains("resource=https%3A%2F%2Fmcp.bflow-studio.com");
        assertThat(redirect.getUrl()).contains("code_challenge=abc123");
        assertThat(redirect.getUrl()).contains("state=callers-original-state");
    }

    @Test
    void authorizeEncodesForwardedQueryParametersExactlyOnce() {
        var registration = registrationController.register(
                new ClientRegistrationController.ClientRegistrationRequest(
                        "Test Client", List.of(REDIRECT_URI)));
        @SuppressWarnings("unchecked")
        String dcrClientId = (String) ((Map<String, Object>) registration.getBody()).get("client_id");

        RedirectView redirect = proxyController.authorize(Map.of(
                "client_id", dcrClientId,
                "redirect_uri", REDIRECT_URI,
                "state", "original+state&part#fragment",
                "scope", "transactions.read budgets.read"));

        assertThat(redirect.getUrl()).contains("scope=transactions.read%20budgets.read");
        assertThat(redirect.getUrl()).contains("redirect_uri=http%3A%2F%2Flocalhost%3A8081%2Foauth%2Fcallback");
    }

    @Test
    void authorizePreservesReservedCharactersInNativeState() {
        RedirectView redirect = proxyController.authorize(Map.of(
                "client_id", CLIENT_ID,
                "redirect_uri", REDIRECT_URI,
                "state", "original+state&part#fragment"));

        assertThat(redirect.getUrl()).contains("state=original%2Bstate%26part%23fragment");
    }

    @Test
    void cognitoOwnsNativeCimdRedirectValidation() {
        RedirectView redirect = proxyController.authorize(Map.of(
                "client_id", CLIENT_ID,
                "redirect_uri", "https://example.com/callback"));

        assertThat(redirect.getUrl()).contains("redirect_uri=https%3A%2F%2Fexample.com%2Fcallback");
    }

    @Test
    void authorizeRejectsAnHttpsClientIdThatIsNotAllowlistedWithoutFetching() {
        assertThatThrownBy(() -> proxyController.authorize(Map.of(
                "client_id", "https://evil.example.com/client.json",
                "redirect_uri", REDIRECT_URI)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void authorizeStillAcceptsADcrClientWhileCimdIsEnabled() {
        var registration = registrationController.register(
                new ClientRegistrationController.ClientRegistrationRequest(
                        "Test Client", List.of(REDIRECT_URI)));
        @SuppressWarnings("unchecked")
        String dcrClientId = (String) ((Map<String, Object>) registration.getBody()).get("client_id");

        RedirectView redirect = proxyController.authorize(Map.of(
                "client_id", dcrClientId,
                "redirect_uri", REDIRECT_URI));

        assertThat(redirect.getUrl()).contains("client_id=test-real-cognito-app-client-id");
    }

    @Test
    void tokenPassesNativeCimdClientIdRedirectAndResourceToCognito() {
        mockBflowApi.expect(requestTo(COGNITO_TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("client_id=https%3A%2F%2Fclaude.ai%2Foauth%2Fmcp-oauth-client-metadata")))
                .andExpect(content().string(containsString("redirect_uri=https%3A%2F%2Fclaude.ai%2Fapi%2Fmcp%2Fauth_callback")))
                .andExpect(content().string(containsString("resource=https%3A%2F%2Fmcp.bflow-studio.com")))
                .andRespond(withSuccess("{\"access_token\":\"real-token\"}", MediaType.APPLICATION_JSON));

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", "cognito-issued-code");
        form.add("code_verifier", "abc123");
        form.add("client_id", CLIENT_ID);
        form.add("redirect_uri", REDIRECT_URI);
        form.add("resource", "https://mcp.bflow-studio.com");

        var response = proxyController.token(form);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("real-token");
        mockBflowApi.verify();
    }

    @Test
    void tokenRejectsAnHttpsClientIdThatIsNotAllowlisted() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", "cognito-issued-code");
        form.add("client_id", "https://evil.example.com/client.json");

        assertThatThrownBy(() -> proxyController.token(form))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void theMetadataDocumentAdvertisesCimdAndStillAdvertisesDcr() {
        Map<String, Object> metadata = metadataController.metadata();

        assertThat(metadata).containsEntry("client_id_metadata_document_supported", true);
        assertThat(metadata).containsKey("registration_endpoint");
    }

}
