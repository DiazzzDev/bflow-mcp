# ADR-0004: Native Cognito CIMD with DCR Compatibility

- **Status:** Accepted; application path implemented, Cognito policy and deploy rollout required
- **Date:** 2026-12-08
- **Related:** ADR-0001 (OAuth proxy), ADR-0002 (stateless DCR shim and redirect allowlist)

## Context

Amazon Cognito now supports OAuth Client ID Metadata Documents (CIMD). A client can identify itself with an HTTPS metadata URL instead of registering a dedicated app client. A Cognito CIMD policy maps approved metadata URL patterns to one existing app client. The feature is available on Essentials and Plus plans.

The existing BFlow MCP proxy had its own CIMD implementation: it fetched the metadata document, checked redirects, then replaced the client ID and redirect URI with the MCP app client's fixed callback. Cognito therefore never saw a CIMD request and did not apply its native CIMD policy.

## Decision

Use Cognito's native CIMD validation while retaining the existing DCR shim for clients that still send DCR client IDs.

1. The proxy advertises CIMD only for exact client ID URLs configured in `BFLOW_MCP_CIMD_ALLOWED_CLIENT_IDS`. Keep the allowlist synchronized with a native CIMD policy assigned to the existing `bflow-mcp-agent-client` app client.
2. For a CIMD authorization request, the proxy forwards the original URL `client_id`, declared `redirect_uri`, OAuth state, PKCE values, scopes, and `resource` to Cognito. Cognito fetches and validates the CIMD document and applies the policy. CIMD authorization returns directly to the client's declared redirect URI.
3. For DCR client IDs, the proxy keeps the current stateless registration, state wrapping, callback, and token substitution behavior. This remains the compatibility route for clients that cannot use CIMD.
4. Preserve the `resource` parameter. Cognito Managed Login supports resource binding. The URL resource identifier and custom scope prefix are `https://mcp.bflow-studio.com`, and the MCP resource server checks that URL in the access token's `aud` claim.
5. Keep the legacy `bflow-mcp` Cognito resource server during rollout. Terraform creates the URL-identified resource server alongside it and adds both scope sets to the existing MCP app client. Tool authorization and advertised scopes move to the URL-prefixed resource server.

## Cognito setup

Create one native CIMD policy against the existing `bflow-mcp-agent-client`. Add the exact metadata URL patterns for each MCP client that has been verified to use `token_endpoint_auth_method: none` and the authorization-code grant. Use a one-day cache duration during initial rollout. Do not enable Cognito open DCR just to use CIMD; these are separate features.

Example for Claude after confirming that it is the client being onboarded:

```sh
aws cognito-idp create-cimd-policy \
  --user-pool-id "$COGNITO_USER_POOL_ID" \
  --client-id "$COGNITO_APP_CLIENT_ID" \
  --policy-name bflow-mcp-approved-clients \
  --url-patterns https://claude.ai/oauth/mcp-oauth-client-metadata \
  --cache-duration 86400
```

Use the existing `bflow-mcp-agent-client` ID for `COGNITO_APP_CLIENT_ID`. Replace the pattern with the exact CIMD URL the target MCP client presents. Cognito's native CIMD policy is managed from the Cognito MCP Auth console or `cognito-idp` CLI; the MCP application's matching allowlist is deployed through the `BFLOW_MCP_CIMD_ALLOWED_CLIENT_IDS` repository variable.

The BFlow MCP deployment must set `BFLOW_MCP_CIMD_ALLOWED_CLIENT_IDS` to the same exact URLs, then advertise CIMD. If the client URL is not in Cognito's policy, Cognito rejects the authorization request. If a CIMD-capable client is omitted from the service allowlist, it can fail before Cognito and may not fall back to DCR.

## SSO behavior

Cognito Managed Login shares its browser session across app clients that use the same user pool domain. When an MCP client opens authorization in the same browser profile, Cognito can reuse that session and avoid asking for credentials again. The MCP client still receives its own OAuth tokens, with its own client identity, scopes, and resource audience.

The BFlow web app has two login paths. Google OAuth goes through Cognito Managed Login and establishes the browser session. Email/password uses Cognito's user-pool API directly and does not establish the Managed Login browser cookie. The web app stores its refresh token in a host-only HttpOnly cookie on the BFlow API and keeps short-lived access/ID tokens in memory. This web session cannot be read by another origin or copied into an MCP client. It remains separate from MCP's own OAuth grant and refresh token. The web application's refresh/logout endpoints revoke only the web app client's refresh token; Cognito Hosted Logout may clear the shared Managed Login browser cookie, as before.

## Consequences

### Benefits

- One existing app client authorizes many approved MCP clients; there is no per-client app-client creation, callback maintenance, or DCR cleanup.
- Cognito performs metadata fetching, client ID matching, redirect selection, and policy enforcement. The proxy no longer needs to fetch CIMD documents itself.
- Native resource binding makes MCP access tokens audience-specific, and the service now checks that audience in addition to the issuer and expiration.
- DCR and CIMD can coexist during migration, so clients can move independently.
- Same-browser Managed Login sessions can reduce repeated sign-in prompts across BFlow and supported MCP clients.

### Tradeoffs and limits

- CIMD documents must be public over HTTPS and clients must use a compatible public-client token authentication method (`none`). Cognito does not support confidential CIMD clients or `private_key_jwt`.
- Policies must be provisioned in Cognito and synchronized with the service allowlist. AWS Cognito supports up to 10 CIMD policies per user pool; each can contain multiple URL patterns.
- Cognito caches documents for at least one day. Removing a client from a policy or changing its metadata may take time to affect cached entries unless an operator refreshes or invalidates the URL.
- Clients that use unsupported CIMD metadata may need to continue through DCR. ChatGPT's metadata URL must not be enabled unless its current document is compatible with Cognito's supported authentication method.
- New audience-bound tokens and URL-prefixed scopes require reauthorization. Existing tokens without the MCP audience will fail the new audience check when they expire or are next used.
- SSO depends on a valid Cognito Managed Login cookie in the same browser profile. A frontend-only password session does not create that cookie, and app-local tokens cannot be transferred to an MCP client.

## Rollout and rollback

1. Review the live MCP app client and user pool before applying Terraform. Apply the additive URL-identified resource server and scope changes; retain the old resource server.
2. Create the native Cognito CIMD policy for verified client URL(s), using the existing `bflow-mcp-agent-client`.
3. Set `BFLOW_MCP_CIMD_ALLOWED_CLIENT_IDS` to the same URL(s) and deploy the MCP server.
4. Verify OIDC discovery advertises CIMD, complete a real authorization, inspect that the access token has `iss` from Cognito, `aud=https://mcp.bflow-studio.com`, and URL-prefixed MCP scopes, then call read and write tools.
5. Keep the DCR shim until each current MCP client is confirmed working. Rollback the service deployment and remove the CIMD policy if an onboarded client cannot authorize; do not delete the legacy resource server during rollback.
