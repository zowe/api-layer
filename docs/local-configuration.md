## Running the API Mediation Layer on Local Machine

The API Mediation Layer can run on a z/OS system or on your local machine (Mac/Linux/Windows).

The default settings for running on local machine are stored in the [/config/local/](../config/local) directory.

`npm` is used to launch API ML. For Java command line, check `package.json` in root folder.

To start API ML with default settings for running on your local machine, run the following statement.

### Build first!

```shell
./gradlew build
```

### API ML

```shell
npm run apiml-service
```

#### HTTPS

By default, API ML runs in encrypted mode (HTTPS) for northbound traffic using signed certificates in Java keystore.

To override this and run the Gateway without TLS encryption, add the following two arguments to java command:
    
    -Denvironment.scheme=http -Denvironment.sslEnabled=false

The source code contains sample certificates that are used by configuration for testing on your local machine. 
Do not use these certificates in other environments. More details can be found at [/keystore/README.md](/keystore/README.md).

#### Redirecting HTTP sent to the HTTPS port

For API ML, `apiml.security.httpRedirect.enabled` is `true` by default.
It replaces Tomcat's plaintext-on-TLS error response with a `308 Permanent Redirect`.
Set `apiml.service.externalUrl` to an absolute HTTPS URL with a hostname, for example
`https://gateway.example:7554/landing?source=http`. The redirect uses that configured
URL, including any path or query, with non-ASCII characters percent-encoded. It does
not append a trailing slash or copy the incoming request's path and query.

Set the property to `false` to turn the redirect off. It applies only when native TLS is enabled.
It does not enable TLS on a plain HTTP connector or change AT-TLS processing.
Tomcat still rejects plaintext before application authentication or routing.
All TLS connectors sharing Tomcat's class loader use the same redirect destination,
including the Discovery connector. Configure one canonical destination
for the process; this setting is not a redirect destination per connector.

This uses Tomcat's existing HTTP detection and error-response delivery. It does not
add handling for fragmented HTTP request lines, partial response writes or draining
uploads. API clients should connect directly with HTTPS.

The plaintext redirect carries no HSTS header. Secure reactive responses use the
existing policy, `Strict-Transport-Security: max-age=31536000; includeSubDomains`,
when no policy is already present, including on authentication errors. Existing
backend HSTS policies are overridden. Browsers learn HSTS only from HTTPS responses.
This includes connections secured by AT-TLS when `server.attlsServer.enabled=true`.
For TLS-terminating proxies, configure Spring or Tomcat forwarded-header handling
so the request's effective scheme is HTTPS, for example with
`server.forward-headers-strategy=framework`. The proxy must replace client-supplied
forwarded headers before forwarding requests.

In a reactive service, Spring Boot 4.2 processes a single forwarded-header family
per context (`server.request.header.forwarded.naming`, default `x-forwarded`).
The gateway additionally accepts the standard RFC 7239 `Forwarded` header when no
`X-Forwarded-*` header is present (`apiml.security.forwardHeader.standardFallback`,
enabled by default). The two families are never mixed: whichever family speaks
first on a request owns it. The request's local address - the port the gateway
received the request on, which the firewall selection and instance detection
rely on - is never replaced by a forwarded `by` parameter.

#### Standalone Infinispan

For a fresh single-instance API ML installation, Infinispan can retain persistent
caches without starting JGroups discovery, cluster listeners, or replication. In `config/local/apiml-service.yml`
set:

```yaml
caching:
    storage:
        mode: infinispan
        infinispan:
            standalone: true
```

The equivalent JVM option is `-Dcaching.storage.infinispan.standalone=true`.
For a packaged API ML deployment, configure:

```yaml
components:
    apiml:
        storage:
            mode: infinispan
            infinispan:
                standalone: true
```

`standalone` defaults to `false`, preserving clustered operation. When enabled,
`initialHosts` and JGroups settings are ignored. Cache persistence, eviction,
expiration, and personal access token revocation storage remain enabled. The
Infinispan health details report `mode: standalone` without a cluster membership
check. If the cache manager exists but is not initialized, health reports
`OUT_OF_SERVICE`; health probes do not initiate cache startup. Cache files remain
in the existing per-instance workspace directory and survive normal standalone restarts.

Startup rejects `standalone: true` when the exported Zowe configuration identifies
multiple enabled instances of the running component (`apiml`).
The check counts instance IDs, including instances on the same host, and respects
per-instance `enabled: false` overrides. If several instances are declared but their
enabled flags cannot be resolved from the exported configuration, startup logs a
warning instead of rejecting the configuration. The check cannot discover deployments
absent from that metadata. For example, two separate Zowe installations, each with
its own `zowe.yaml` that defines a single instance, pass the check even when they
serve the same clients through a shared load balancer.

Use this mode only when one instance owns the state. Standalone instances do not
share cached data or token revocations. A personal access token revoked through one
standalone instance is still accepted by any other instance, because each instance
also generates its own hashing salt for revocation records. Keep `standalone: false`
for HA; do not share a cache directory between running processes. This setting is
intended for fresh standalone installations, not for rolling conversions of an HA
deployment.

To move from a standalone instance to HA, set `standalone: false` and start the
instances clustered. Revocation records are keyed by salted hashes, and when the
former standalone instance joins a running cluster, the cluster's salt replaces its
own. Personal access token revocations recorded while the instance was standalone
then no longer match any token on any instance. A standalone instance records a
fingerprint of its salt in `standalone-mode.marker` in its cache directory. When the
instance later starts clustered and finds that the salt has changed, or the
fingerprint could not be recorded because the instance stopped abruptly, it logs
`ZWECS705W` on every start for 90 days (the maximum personal access token
lifetime) after its first clustered start. When you see it, re-issue the token,
user and scope revocations made during the standalone period. If the cluster kept
the instance's salt, or no salt existed in standalone mode, the marker is removed
without a message. Do not delete the marker manually.

### Mock Services

```shell
npm run mock-services
```

### Sample Application - Discoverable Client

```shell
npm run discoverable-client
```

### Sample Application - onboarding-enabler-spring-sample-app

```shell
npm run onboarding-enabler-spring-sample-app
```

### Sample Application - onboarding-enabler-nodejs-sample-app

To run onboarding-enabler-nodejs-sample-app, follow the steps below:

1. Run `npm run onboarding-enabler-nodejs-sample-app` from the root project directory.

2. 2. Navigate to [https://localhost:10011]([https://localhost:10011]) and check if the service `HWEXPRESS` is registered to the Discovery Service. You should be able to reach the following endpoints using HTTPS:
   
       * [https://localhost:10039/swagger.json](https://localhost:10039/swagger.json) which contains the API documentation.
       * [https://localhost:10039/api/v1/status](https://localhost:10039/api/v1/status) for the health check endpoint containing the status of the application.
       * [https://localhost:10039/api/v1/info](https://localhost:10039/api/v1/info) for the service information such as service ID and Node.js version.
       * [https://localhost:10039/api/v1/hello](https://localhost:10039/api/v1/hello) for the greeting endpoint.
       * [https://localhost:10010/hwexpress/api/v1/hello](https://localhost:10010/hwexpress/api/v1/hello) for the greeting endpoint, routed through API Gateway.
       
       Go to the [API Catalog](https://localhost:10010/apicatalog/ui/v1) and check if the API documentation of the service is retrieved.

### Default Discovery Timing Settings 

Default timings can require up to 3 minutes for service startup, discovery, and shutdown to be registered.
To change settings so services register/de-register quicker, then append the following to the existing arguments:

```
-Dapiml.registry.instance.leaseExpirationDurationInSeconds=6
-Dapiml.registry.instance.leaseRenewalIntervalInSeconds=5
-Dapiml.registry.client.registryFetchIntervalSeconds=5
-Dapiml.registry.client.initialInstanceInfoReplicationIntervalSeconds=5
```

These settings are for development purposes only, it may result in false positive or unexpected behaviour.

Legacy `eureka.instance.*` and `eureka.client.*` property names are accepted as deprecated aliases for at least one release.

### Default API Catalog Refresh/Cache update Timing Settings (UI only)

To increase the service cache frequency rate which updates the Catalog UI with discovered service statuses:

```
-Dapiml.service-registry.serviceFetchDelayInMillis=10000 
-Dapiml.service-registry.cacheRefreshUpdateThresholdInMillis=10000 
-Dapiml.service-registry.cacheRefreshInitialDelayInMillis=10000 
-Dapiml.service-registry.cacheRefreshRetryDelayInMillis=10000
```

These settings are for development purposes only, it may result in false positive or unexpected behaviour.

### Debugging

To turn on debugging messages for Zowe and informational messages for third-party dependencies:

    --spring.profiles.active=dev

To turn on SSL/TLS protocol debugging:

    -Djavax.net.debug=ssl:handshake

### IntelliJ Idea setup

If your editor of choice happens to be Idea and you want to use its 'Run Dashboard' refer to [Intellij Idea Setup](ide-setup.md#intellij-idea-setup).

### Running multiple instances of API ML locally

Multiple API ML instances can run locally by reusing the `config/local/` configuration, for example `config/local/apiml-service.yml` and `config/local/apiml-service-2.yml`. Each instance needs its own hostname, ports and workspace directory, and all instances must share the same discovery peer list (`apiml.discovery.allPeersUrls`) and Infinispan cluster settings (`caching.storage.infinispan.initialHosts`).
