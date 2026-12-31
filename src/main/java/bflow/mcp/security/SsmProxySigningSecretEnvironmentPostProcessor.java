package bflow.mcp.security;

import java.util.Map;
import java.util.function.Supplier;

import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.GetParameterRequest;
import software.amazon.awssdk.services.ssm.model.Parameter;
import software.amazon.awssdk.services.ssm.model.ParameterType;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * Loads the proxy signing secret from SSM before Spring resolves application
 * properties, but only when an SSM parameter name is explicitly configured.
 *
 * <p>Without {@code BFLOW_MCP_PROXY_SIGNING_SECRET_PARAMETER}, the existing
 * environment variable remains the source used by ECS and local runs.</p>
 */
public final class SsmProxySigningSecretEnvironmentPostProcessor
        implements EnvironmentPostProcessor, Ordered {

    static final String PARAMETER_NAME_PROPERTY = "BFLOW_MCP_PROXY_SIGNING_SECRET_PARAMETER";
    static final String SECRET_PROPERTY = "BFLOW_MCP_PROXY_SIGNING_SECRET";
    static final String PROPERTY_SOURCE_NAME = "bflowMcpProxySigningSecretFromSsm";

    private static final String LOAD_FAILURE_MESSAGE = "Unable to load " + SECRET_PROPERTY
            + " from AWS Systems Manager Parameter Store; verify the parameter, AWS region, "
            + "ssm:GetParameter, and KMS decrypt permissions.";
    private static final String INVALID_PARAMETER_MESSAGE = PARAMETER_NAME_PROPERTY
            + " must name a non-empty SSM SecureString parameter.";

    private final Supplier<SsmClient> ssmClientSupplier;

    /** Creates the post-processor used by Spring Boot. */
    public SsmProxySigningSecretEnvironmentPostProcessor() {
        this(() -> SsmClient.builder().build());
    }

    SsmProxySigningSecretEnvironmentPostProcessor(final Supplier<SsmClient> ssmClientSupplier) {
        this.ssmClientSupplier = ssmClientSupplier;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void postProcessEnvironment(
            final ConfigurableEnvironment environment,
            final SpringApplication application) {
        String parameterName = environment.getProperty(PARAMETER_NAME_PROPERTY);
        if (parameterName == null) {
            return;
        }
        if (!StringUtils.hasText(parameterName)) {
            throw new IllegalStateException(INVALID_PARAMETER_MESSAGE);
        }

        String signingSecret = loadSecureString(parameterName);
        environment.getPropertySources().addFirst(new MapPropertySource(
                PROPERTY_SOURCE_NAME, Map.of(SECRET_PROPERTY, signingSecret)));
    }

    private String loadSecureString(final String parameterName) {
        Parameter parameter;
        try (SsmClient ssmClient = ssmClientSupplier.get()) {
            parameter = ssmClient.getParameter(GetParameterRequest.builder()
                    .name(parameterName)
                    .withDecryption(true)
                    .build()).parameter();
        } catch (RuntimeException exception) {
            throw new IllegalStateException(LOAD_FAILURE_MESSAGE);
        }

        if (parameter == null
                || parameter.type() != ParameterType.SECURE_STRING
                || !StringUtils.hasText(parameter.value())) {
            throw new IllegalStateException(INVALID_PARAMETER_MESSAGE);
        }
        return parameter.value();
    }
}
