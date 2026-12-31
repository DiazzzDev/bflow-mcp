# bflow-mcp Lambda handoff

## Runtime and package

- AWS Lambda managed runtime: `java25` on Amazon Linux 2023.
- Handler: `run.sh`.
- ZIP: `target/bflow-mcp-0.0.1-SNAPSHOT-lambda.zip`, produced during `mvn clean verify`.
- ZIP contents: `app.jar` and `run.sh` at the archive root. The assembly sets `run.sh` to mode `0755` and normalizes it to LF.
- Attach the AWS Lambda Web Adapter layer. Set `AWS_LAMBDA_EXEC_WRAPPER=/opt/bootstrap`; use the architecture-specific layer ARN as an infrastructure variable. SnapStart requires a managed Java runtime and a published version. Use a Lambda Web Adapter release with SnapStart lifecycle support (1.1.0 or later).
- Enable SnapStart for published versions (`ApplyOn=PublishedVersions`). The deploy workflow publishes a version and updates an already-created alias.

## HTTP settings

- Application and adapter port: `8081` (`PORT=8081` and `AWS_LWA_PORT=8081`).
- MCP endpoint: `/mcp`, Spring AI protocol `STATELESS`.
- Lambda Web Adapter readiness path: `/actuator/health/readiness` (`AWS_LWA_READINESS_CHECK_PATH`).
- Suggested starting memory: `1769 MB`; tune from cold-start and request measurements. Suggested timeout: `60 seconds`.
- ECS keeps its existing image-based build and port `8081`.

## Environment variables

Set the following non-secret application variables on the Lambda function:

- `PORT=8081`
- `AWS_LWA_PORT=8081`
- `AWS_LWA_READINESS_CHECK_PATH=/actuator/health/readiness`
- `AWS_LAMBDA_EXEC_WRAPPER=/opt/bootstrap`
- `COGNITO_ISSUER_URI`
- `COGNITO_HOSTED_UI_DOMAIN`
- `COGNITO_APP_CLIENT_ID`
- `BFLOW_API_BASE_URL`
- `BFLOW_MCP_PUBLIC_BASE_URL`
- `BFLOW_MCP_RESOURCE_IDENTIFIER`
- `BFLOW_MCP_PROXY_ALLOWED_REDIRECT_URIS`
- `BFLOW_MCP_CIMD_ALLOWED_CLIENT_IDS` (optional; leave empty to disable CIMD)
- `COGNITO_DEFAULT_IDENTITY_PROVIDER` (optional)

Set `BFLOW_MCP_PROXY_SIGNING_SECRET_PARAMETER` to the full SSM parameter name or ARN, for example `/prod/bflow-mcp/proxy-signing-secret`. The application requests it as a decrypted `SecureString` during Spring startup. Do not set the secret value in Lambda environment variables when using this option. Lambda supplies `AWS_REGION` automatically, and the AWS SDK uses the Lambda execution role credentials.

### SecureString loading

The loader is active only when `BFLOW_MCP_PROXY_SIGNING_SECRET_PARAMETER` is present. It calls `ssm:GetParameter` with decryption enabled, accepts only a non-empty `SecureString`, and fails startup with a generic message if retrieval or validation fails; it does not log the value or preserve AWS exception text. Without the parameter-name variable, ECS and local runs continue to use `BFLOW_MCP_PROXY_SIGNING_SECRET` as before. With SnapStart, startup-loaded configuration is part of the published snapshot; rotate the signing key by publishing a new function version.

## IAM permissions

Lambda execution role:

- CloudWatch Logs permissions equivalent to `AWSLambdaBasicExecutionRole`.
- `ssm:GetParameter`, scoped to the configured parameter ARN.
- `kms:Decrypt` scoped to the customer-managed KMS key if the parameter uses one; no customer key policy change is needed when using the AWS managed SSM key.
- No application AWS permissions are needed to call BFlow or Cognito over HTTPS.

GitHub OIDC deployment role:

- Trust the GitHub Actions OIDC subject `repo:DiazzzDev/bflow-mcp:ref:refs/heads/develop` (and audience `sts.amazonaws.com`); the workflow will be dispatched from `develop`.
- `lambda:UpdateFunctionCode`, `lambda:GetFunctionConfiguration`, `lambda:PublishVersion`, `lambda:GetAlias`, and `lambda:UpdateAlias`, scoped to the Lambda function and alias.
- No `iam:PassRole` is needed; the workflow updates code and the alias only.

## GitHub Actions variables

The `deploy-lambda.yml` workflow requires these repository or environment variables:

- `AWS_REGION`
- `AWS_ROLE_ARN` (OIDC role ARN)
- `LAMBDA_FUNCTION_NAME`
- `LAMBDA_ALIAS` (pre-created by infrastructure)

The Lambda function configuration also needs `BFLOW_MCP_PROXY_SIGNING_SECRET_PARAMETER` set to the SSM parameter name or ARN. The workflow does not read or pass the secret value.

Infrastructure also needs the Lambda Web Adapter layer ARN for the selected region and architecture. The workflow does not create or change the function configuration, IAM role, API Gateway, layer attachment, or SnapStart setting.

The workflow runs only on `workflow_dispatch`, verifies with `mvn clean verify`, updates function code, waits for completion, publishes a version, and moves the configured alias. It does not edit the ECS deployment workflow and does not deploy infrastructure.
