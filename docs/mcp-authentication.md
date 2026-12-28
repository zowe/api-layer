# Choosing authentication for an MCP service

## Enable MCP for the deployment

MCP is **off by default**. To enable it in a Spring configuration, set the following property and restart the deployment.

```yaml
apiml:
  features:
    mcp:
      enabled: true
```

In `zowe.yaml`, set `components.apiml.apiml.features.mcp.enabled` for the modulith. For separate services, set `components.gateway.apiml.features.mcp.enabled` and `components.zaas.apiml.features.mcp.enabled` consistently. The modulith launcher prefers an explicit Gateway value over its own component value. Apply the same setting to all instances.

| Deployment flag | Service metadata | Gateway behavior |
| --- | --- | --- |
| Missing or false | Unmarked | Existing REST behavior, including caller headers |
| Missing or false | `apiml.mcp.enabled=true` | HTTP 403 before forwarding, including native OIDC routes |
| True | Unmarked | Existing REST authentication, with caller-supplied agent identity removed |
| True | `apiml.mcp.enabled=true` | Gateway-managed or native authentication as configured below |

With the deployment flag off, the gateway does not register MCP discovery or its public security rule. ZAAS skips agent claim extraction. The gateway skips agent telemetry even if a different ZAAS instance sends an agent ID. A client-supplied `X-Zowe-Agent-Id` on an ordinary route is untrusted. Turning the flag off blocks MCP-marked services until re-enabled.

## Use gateway-managed authentication

The default for a service registered with `apiml.mcp.enabled=true` is gateway-managed authentication. Configure a transformation scheme such as `zoweJwt`, `safIdt`, `httpBasicPassTicket`, `zosmf` or `x509`. The service receives the resulting credentials. Missing credentials and invalid or expired tokens receive HTTP 401 with a Bearer challenge. A valid OIDC token without a SAF identity mapping receives HTTP 403 without a challenge. Neither failure reaches the service.

For gateway-managed OIDC, the access token's `aud` must include the exact `resource` URL advertised in Protected Resource Metadata. An identity provider that issues a fixed audience can instead use the optional `apiml.security.oidc.aud` configured on ZAAS. This audience is accepted across all managed MCP services. Leaving it unset keeps the resource check in effect. Non-MCP routes retain their existing audience policy.

In standalone deployments, upgrade ZAAS before the gateway. The gateway requires ZAAS to acknowledge the resource on successful MCP scheme exchanges. When ZAAS validates an OIDC access token, the gateway derives `X-Zowe-Agent-Id` from `client_id` or, if absent, `azp`. The gateway discards caller-provided values of this header on all routes.

## Discover the authorization server

Set `apiml.security.oidc.issuer` to the authorization server's issuer URL. Without it, the metadata endpoint returns HTTP 404. Set `apiml.service.externalUrl` to the public gateway URL.

For example, a request to `/tools/api/v1/mcp` and a request to `/api/v1/mcp` with `X-Forward-To: tools` both use the same metadata path, `/.well-known/oauth-protected-resource/tools/api/v1/mcp`. The gateway uses the registered service ID once and preserves the path before routing rewrites it. A gateway-generated HTTP 401 advertises this URL through the Bearer `resource_metadata` challenge.

## Let the MCP service authenticate its own clients

Use this option only for an MCP service that implements OAuth resource server validation. Add these fields to the service entry in a static definition.

```yaml
authentication:
  scheme: bypass
customMetadata:
  apiml:
    mcp:
      enabled: true
      authentication: oidc
```

For dynamic registration, publish `apiml.authentication.scheme=bypass`, `apiml.mcp.enabled=true` and `apiml.mcp.authentication=oidc` on each instance. This setting applies to every route of that service ID. Use a separate service ID for endpoints that need gateway-managed authentication.

- Ensure the service trusts the issuer advertised by the gateway. Use HTTPS between the gateway and the service.
- Send one `Authorization: Bearer <access-token>` header. The gateway checks its syntax and forwards it unchanged. Missing, malformed and duplicate authorization values receive a 401 challenge. The legacy `OIDC-token` header cannot authenticate a request. If the service rejects the token, its own HTTP 401 challenge is passed back to the client.
- The gateway removes recognized authentication cookies, PAT, SAF, legacy OIDC and client certificate headers. It skips ZAAS identity mapping and supplies no `X-Zowe-Agent-Id`. Derive the agent identity only from validated claims.
- The service must validate the access token, including issuer, authenticity, expiration and audience for its public MCP resource, and enforce scopes for each operation. Reject ID tokens and tokens issued only for API ML. A syntactically valid Bearer header alone proves nothing. Obtain separate credentials for downstream APIs.

Bare `bypass`, an unknown MCP authentication mode, or combining `oidc` with a transformation scheme returns HTTP 403. The gateway also rejects requests when the discovery snapshot for one service ID mixes native OIDC, gateway-managed MCP or non-MCP instances. Coordinate rollout across instances.

See the [MCP authorization specification](https://modelcontextprotocol.io/specification/latest/basic/authorization#token-handling).
