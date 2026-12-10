# Opt-in (manage_cognito) because the user pool predates this migration.
# bflow-mcp only serves existing BFlow users: login + consent against the same
# pool as the web app, through a dedicated app client so scopes and redirect
# URIs are managed independently.

resource "aws_cognito_resource_server" "mcp" {
  count        = var.manage_cognito ? 1 : 0
  user_pool_id = var.cognito_user_pool_id
  identifier   = var.cognito_resource_server_identifier
  name         = "BFlow MCP"

  dynamic "scope" {
    for_each = var.cognito_scopes
    content {
      scope_name        = scope.key
      scope_description = scope.value
    }
  }

  lifecycle {
    precondition {
      condition     = var.cognito_user_pool_id != null
      error_message = "cognito_user_pool_id is required when manage_cognito is true."
    }
  }
}

# Cognito resource binding (RFC 8707) requires the `resource` value to be a
# URL and custom scopes to belong to the resource server with that exact
# identifier. Keep the legacy `bflow-mcp` server during migration so existing
# grants and app-client configuration remain intact.
resource "aws_cognito_resource_server" "mcp_native" {
  count        = var.manage_cognito ? 1 : 0
  user_pool_id = var.cognito_user_pool_id
  identifier   = var.cognito_mcp_resource_identifier
  name         = "BFlow MCP Resource Bound"

  dynamic "scope" {
    for_each = var.cognito_scopes
    content {
      scope_name        = scope.key
      scope_description = scope.value
    }
  }

  lifecycle {
    precondition {
      condition     = var.cognito_mcp_resource_identifier == var.mcp_public_base_url
      error_message = "cognito_mcp_resource_identifier must match mcp_public_base_url for Cognito resource binding."
    }
  }
}

resource "aws_cognito_user_pool_client" "mcp" {
  count        = var.manage_cognito ? 1 : 0
  user_pool_id = var.cognito_user_pool_id
  name         = var.cognito_app_client_name

  generate_secret                      = false
  allowed_oauth_flows                  = ["code"]
  allowed_oauth_flows_user_pool_client = true
  supported_identity_providers         = ["COGNITO", "Google"]
  prevent_user_existence_errors        = "ENABLED"

  allowed_oauth_scopes = concat(
    ["openid"],
    [for scope in keys(var.cognito_scopes) : "${aws_cognito_resource_server.mcp[0].identifier}/${scope}"],
    [for scope in keys(var.cognito_scopes) : "${aws_cognito_resource_server.mcp_native[0].identifier}/${scope}"]
  )

  # DCR shim clients use bflow-mcp's fixed callback. Native CIMD clients
  # retain their own metadata-declared callback and are checked by Cognito's
  # CIMD policy.
  callback_urls = distinct(concat(
    ["${var.mcp_public_base_url}/oauth/callback"],
    var.cognito_extra_callback_urls
  ))

  lifecycle {
    # Client secret generation is immutable. Preserve the imported public
    # client instead of replacing its ID when Terraform adopts it.
    ignore_changes = [generate_secret]
  }
}

# On a Managed Login (v2) domain an app client with no branding style gets a
# hard "Login pages unavailable". Cognito's default look is enough to unblock
# the OAuth flow.
resource "aws_cognito_managed_login_branding" "mcp" {
  count        = var.manage_cognito ? 1 : 0
  user_pool_id = var.cognito_user_pool_id
  client_id    = aws_cognito_user_pool_client.mcp[0].id

  use_cognito_provided_values = true
}
