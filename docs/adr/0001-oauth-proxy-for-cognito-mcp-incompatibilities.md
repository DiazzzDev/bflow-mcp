# ADR-0001: OAuth Proxy for Cognito and MCP Compatibility

- **Status:** Accepted; updated for native Cognito MCP Auth
- **Original date:** 2026-09-13
- **Updated:** 2026-12-08
- **Related:** ADR-0002 (DCR shim), ADR-0004 (native CIMD)

## Context

BFlow uses its existing Cognito user pool as the identity provider for the web application and remote MCP service. Cognito has added native OAuth Dynamic Client Registration (DCR), Client ID Metadata Documents (CIMD), and RFC 8707 resource binding. The previous proxy implementation predates those features and must no longer strip `resource` or rewrite CIMD client identities.

## Decision

Keep the MCP OAuth metadata endpoint and proxy endpoints as the MCP-facing issuer and compatibility boundary. Use native Cognito capabilities where they now fit:

- For allowlisted CIMD URL client IDs, pass the client ID, metadata-declared redirect URI, state, PKCE parameters, scopes, and `resource` through to Cognito. Cognito's native CIMD policy performs metadata and redirect validation.
- For BFlow's existing stateless DCR client IDs, retain the DCR shim, fixed Cognito callback, state wrapping, and mapping to the existing `bflow-mcp-agent-client` app client.
- Forward the MCP `resource` parameter for both paths. The URL resource server issues an audience-bound token, and BFlow MCP validates its `aud` claim against `https://mcp.bflow-studio.com`.
- Keep the current Cognito issuer as the JWT issuer. The service's OAuth metadata issuer identifies the MCP-facing proxy endpoints; token verification remains anchored to Cognito's configured issuer and JWKS.

## Consequences

- CIMD-capable public clients use native Cognito policies, without a separate app client per external MCP client.
- The DCR shim remains useful for compatibility, even though Cognito now supports DCR itself: it preserves the existing custom MCP OAuth endpoint and avoids changing already connected client registrations during rollout.
- CIMD client IDs must be allowlisted in both Cognito and the service. Cognito policy metadata cache duration can delay policy or document changes.
- MCP access tokens are restricted to the MCP audience; older tokens without this audience must be refreshed or reauthorized after rollout.
- Managed Login reuses a browser session across app clients on the same pool domain. The BFlow frontend's direct email/password API flow does not create that browser cookie, so it does not provide cross-application SSO by itself. See ADR-0004.
