package bflow.mcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicBoolean;

import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.GetParameterRequest;
import software.amazon.awssdk.services.ssm.model.GetParameterResponse;
import software.amazon.awssdk.services.ssm.model.Parameter;
import software.amazon.awssdk.services.ssm.model.ParameterType;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

/** Tests conditional SSM loading without making AWS requests. */
class SsmProxySigningSecretEnvironmentPostProcessorTest {

    private static final String PARAMETER_NAME = "/prod/bflow-mcp/proxy-signing-secret";
    private static final String SIGNING_SECRET = "test-only-proxy-signing-secret-value";

    @Test
    void keepsExistingEnvironmentSecretAndDoesNotCreateSsmClientWithoutParameterName() {
        AtomicBoolean clientCreated = new AtomicBoolean();
        MockEnvironment environment = new MockEnvironment()
                .withProperty(
                        SsmProxySigningSecretEnvironmentPostProcessor.SECRET_PROPERTY,
                        "ecs-or-local-secret-value");
        SsmProxySigningSecretEnvironmentPostProcessor processor =
                new SsmProxySigningSecretEnvironmentPostProcessor(() -> {
                    clientCreated.set(true);
                    return mock(SsmClient.class);
                });

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(
                SsmProxySigningSecretEnvironmentPostProcessor.SECRET_PROPERTY))
                .isEqualTo("ecs-or-local-secret-value");
        assertThat(clientCreated).isFalse();
    }

    @Test
    void loadsSecureStringAndOverridesEnvironmentSecretWhenParameterNameIsConfigured() {
        SsmClient ssmClient = mock(SsmClient.class);
        when(ssmClient.getParameter(any(GetParameterRequest.class))).thenReturn(
                GetParameterResponse.builder()
                        .parameter(Parameter.builder()
                                .name(PARAMETER_NAME)
                                .type(ParameterType.SECURE_STRING)
                                .value(SIGNING_SECRET)
                                .build())
                        .build());
        MockEnvironment environment = new MockEnvironment()
                .withProperty(
                        SsmProxySigningSecretEnvironmentPostProcessor.PARAMETER_NAME_PROPERTY,
                        PARAMETER_NAME)
                .withProperty(
                        SsmProxySigningSecretEnvironmentPostProcessor.SECRET_PROPERTY,
                        "fallback-env-secret-value");
        SsmProxySigningSecretEnvironmentPostProcessor processor =
                new SsmProxySigningSecretEnvironmentPostProcessor(() -> ssmClient);

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(
                SsmProxySigningSecretEnvironmentPostProcessor.SECRET_PROPERTY))
                .isEqualTo(SIGNING_SECRET);
        assertThat(environment.getPropertySources().iterator().next().getName())
                .isEqualTo(SsmProxySigningSecretEnvironmentPostProcessor.PROPERTY_SOURCE_NAME);
        verify(ssmClient).getParameter(org.mockito.ArgumentMatchers.<GetParameterRequest>argThat(request ->
                PARAMETER_NAME.equals(request.name()) && Boolean.TRUE.equals(request.withDecryption())));
        verify(ssmClient).close();
    }

    @Test
    void failsWithoutExposingTheSecretWhenSsmCannotReadParameter() {
        SsmClient ssmClient = mock(SsmClient.class);
        when(ssmClient.getParameter(any(GetParameterRequest.class)))
                .thenThrow(new RuntimeException(SIGNING_SECRET));
        MockEnvironment environment = environmentWithParameterName();
        SsmProxySigningSecretEnvironmentPostProcessor processor =
                new SsmProxySigningSecretEnvironmentPostProcessor(() -> ssmClient);

        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AWS Systems Manager Parameter Store")
                .hasNoCause()
                .hasMessageNotContaining(SIGNING_SECRET);
    }

    @Test
    void rejectsNonSecureStringParameter() {
        SsmClient ssmClient = mock(SsmClient.class);
        when(ssmClient.getParameter(any(GetParameterRequest.class))).thenReturn(
                GetParameterResponse.builder()
                        .parameter(Parameter.builder()
                                .name(PARAMETER_NAME)
                                .type(ParameterType.STRING)
                                .value(SIGNING_SECRET)
                                .build())
                        .build());
        SsmProxySigningSecretEnvironmentPostProcessor processor =
                new SsmProxySigningSecretEnvironmentPostProcessor(() -> ssmClient);

        assertThatThrownBy(() -> processor.postProcessEnvironment(
                environmentWithParameterName(), new SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SecureString")
                .hasMessageNotContaining(SIGNING_SECRET);
    }

    @Test
    void rejectsBlankParameterNameWithoutCreatingSsmClient() {
        SsmClient ssmClient = mock(SsmClient.class);
        AtomicBoolean clientCreated = new AtomicBoolean();
        MockEnvironment environment = new MockEnvironment().withProperty(
                SsmProxySigningSecretEnvironmentPostProcessor.PARAMETER_NAME_PROPERTY, "   ");
        SsmProxySigningSecretEnvironmentPostProcessor processor =
                new SsmProxySigningSecretEnvironmentPostProcessor(() -> {
                    clientCreated.set(true);
                    return ssmClient;
                });

        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must name a non-empty SSM SecureString");
        assertThat(clientCreated).isFalse();
        verify(ssmClient, never()).getParameter(any(GetParameterRequest.class));
    }

    private MockEnvironment environmentWithParameterName() {
        return new MockEnvironment().withProperty(
                SsmProxySigningSecretEnvironmentPostProcessor.PARAMETER_NAME_PROPERTY,
                PARAMETER_NAME);
    }
}
