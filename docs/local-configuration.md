## Running the API Mediation Layer on Local Machine

The API Mediation Layer can run on a z/OS system or on your local machine (Mac/Linux/Windows).

The default settings for running on local machine are stored in the [/config/local/](../config/local) directory.

`npm` is used to launch services. For Java command line, check `package.json` in root folder.

To start each server individually with default settings for running on your local machine, run the following statements.

### Build first!

```shell
./gradlew build
```

### Gateway Service

```shell
npm run gateway-service-thin
```

#### HTTPS

By default, the Gateway runs in encrypted mode (HTTPS) for northbound traffic using signed certificates in Java keystore.

To override this and run the Gateway without TLS encryption, add the following two arguments to java command:
    
    -Denvironment.scheme=http -Denvironment.sslEnabled=false

The source code contains sample certificates that are used by configuration for testing on your local machine. 
Do not use these certificates in other environments. More details can be found at [/keystore/README.md](/keystore/README.md).

#### Redirecting HTTP sent to the HTTPS port

For the Gateway or API ML modulith, `apiml.security.httpRedirect.enabled` is `true` by default.
It replaces Tomcat's plaintext-on-TLS error response with a `308 Permanent Redirect`.
Set `apiml.service.externalUrl` to an absolute HTTPS URL with a hostname, for example
`https://gateway.example:7554/landing?source=http`. The redirect uses that configured
URL, including any path or query, with non-ASCII characters percent-encoded. It does
not append a trailing slash or copy the incoming request's path and query.

Set the property to `false` to turn the redirect off. It applies only when native TLS is enabled.
It does not enable TLS on a plain HTTP connector or change AT-TLS processing.
Tomcat still rejects plaintext before application authentication or routing.
All TLS connectors sharing Tomcat's class loader use the same redirect destination,
including the modulith's Discovery connector. Configure one canonical destination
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

### Discovery Service

**Note:** If you want to run the Discovery Service using IntelliJ Run Dashboard, you need to add `https` in the `Active profiles` field in `Edit Configuration`. 

```shell
npm run discovery-service-thin
```

### API Catalog

```shell
npm run api-catalog-service-thin
```

### Caching API

```shell
npm run caching-service
```

#### Standalone Infinispan

For a fresh single-instance API ML installation, Infinispan can retain persistent
caches without starting JGroups discovery, cluster listeners, or replication. In `config/local/apiml-service.yml`
(or `config/local/caching-service.yml` for the separate caching service), set:

```yaml
caching:
    storage:
        mode: infinispan
        infinispan:
            standalone: true
```

The equivalent JVM option is `-Dcaching.storage.infinispan.standalone=true`.
For a packaged modulith deployment, configure:

```yaml
components:
    apiml:
        storage:
            mode: infinispan
            infinispan:
                standalone: true
```

The separate caching service exposes the same setting under
`components.caching-service.storage.infinispan.standalone`. As with other caching
settings, an explicit `components.caching-service` setting takes precedence over
the modulith's `components.apiml` setting.

`standalone` defaults to `false`, preserving clustered operation. When enabled,
`initialHosts` and JGroups settings are ignored. Cache persistence, eviction,
expiration, and personal access token revocation storage remain enabled. The
Infinispan health details report `mode: standalone` without a cluster membership
check. If the cache manager exists but is not initialized, health reports
`OUT_OF_SERVICE`; health probes do not initiate cache startup. Cache files remain
in the existing per-instance workspace directory and survive normal standalone restarts.

Startup rejects `standalone: true` when the exported Zowe configuration identifies
multiple enabled instances of the running component (`apiml` or `caching-service`).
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
-Deureka.instance.leaseExpirationDurationInSeconds=6 
-Deureka.instance.leaseRenewalIntervalInSeconds=5 
-Deureka.client.registryFetchIntervalSeconds=5 
-Deureka.client.initialInstanceInfoReplicationIntervalSeconds=5
```

These settings are for development purposes only, it may result in false positive or unexpected behaviour.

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

### Running multiple instances of Eureka locally

 To run multiple instances of Eureka from your local environment follow these steps:

 1.  Open the _hosts_ file located inside `C:\Windows\System32\drivers\etc` directory as Administrator and add one or more virtual ip – hostname entries to allow discovery peers on your laptop.

     *Example:*
         ```
         127.0.0.2       localhost1
         127.0.0.3       localhost2
         ```

     * On Mac, this can be done by editing `/etc/hosts` file as the root:

             `sudo nano /etc/hosts`

         Add:
            ```
             127.0.0.2 localhost2
             127.0.0.3 localhost3
            ```
       
         Activate:
         
             `dscacheutil -flushcache; sudo killall -HUP mDNSResponder`

         Add virtual local network adapter on Mac:

             ```
             sudo ifconfig lo0 alias 127.0.0.2
             sudo ifconfig lo0 alias 127.0.0.3
             ```
         
         It can be removed issuing: `ifconfig lo0 -alias 127.0.0.2`

 2.  Modify the [discovery-service.yml](../config/local/discovery-service.yml) and change the values of _discoveryLocations_, _hostname_, _ipAddress_ and _port_ as in the example below:

     *Example:*

     ```yaml
     environment:
         cacheRefreshDelayInMillis: 10000
         discoveryLocations: http://eureka:password@discoveryInstance1:10022/eureka,http://eureka:password@discoveryInstance2:10033/eureka
         dsIpAddress: 0.0.0.0
         eurekaPassword: password
         eurekaUserName: eureka
         hostname: discoveryInstance1
         initialCacheRefreshDelayInMillis: 10000
         ipAddress: 127.0.0.2
         port: 10022
         preferIpAddress: false
         registryServiceInitialDelayInSeconds: 10
         registryServiceRetryDelayInSeconds: 5
         truststore: keystore/local/localhost_truststore.jks
         truststorePassword: trustword
         truststoreType: JKS
         updateThresholdInMillis: 10000

     spring:
         output:
             ansi:
                 enabled: always
     ``` 

 3.  Run the _DiscoveryServiceApplication_ and once it's up, modify the *.yml* file again changing _hostname_, _ipAddress_ and _port_ with the values chosen for the other peer.

     * Without IntelliJ IDEA, you can run `npm run api-layer-multi` to run all the services from JARs. This task starts two Discovery Services with other API Mediation Layer services using configuration file in [config/local-multi](/config/local-multi/).

 4. Run _DiscoveryServiceApplication_ again.

 5.  Go to 127.0.0.**x**:**yyyyy** check the multiple instances registered with each other. If this was successful, the **registered-replicas** and **available-replicas** fields will contain the URL(s) of the other instance(s) of Eureka that you've created in the previous steps.

 **Note:** This configuration will work when the _preferIpAddress_ parameter is set to _false_. If you set it to _true_, you need to modify the value of _discoveryLocations:_ to use IP address instead of hostname, otherwise Eureka won't be able to find the services registered and as consequence the **available-replicas** will be empty.
  
   *Example:*
        ```
        discoveryLocations: http://eureka:password@127.0.0.2:10022/eureka,http://eureka:password@127.0.0.3:10033/eureka
        ```
   instead of 
       ```
       discoveryLocations: http://eureka:password@discoveryInstance1:10022/eureka,http://eureka:password@discoveryInstance2:10033/eureka
       ```

### Ports Used

   This is a list of default ports used by the project for development:

|        SERVICE         |  PORT |
|:----------------------:|:-----:|
|  Gateway               | 10010 |
|  Discovery Service     | 10011 |
|  Discoverable client   | 10012 |
|  Mock Services         | 10013 |
|  API Catalog           | 10014 |
|  EnablerJavaSampleApp  | 10016 |
