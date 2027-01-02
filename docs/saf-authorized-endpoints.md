
# Secured endpoints with SAF resource 

Any endpoint can have limited access by checking SAF resource of the logged user. This feature is implemented in module
`apiml-security-common`. Therefore, it can be used in each application with this dependency.

Verification of SAF resource can be provided via two providers:
- `native`: the z/OS security classes, available on the mainframe
- `endpoint`: REST endpoint call (ZSS or similar)

You can select one specific provider via the parameter `apiml.security.authorization.provider`. Use the values `native`
or `endpoint`. If the selected provider is not available, the application does not start.

When `apiml.security.authorization.provider` is not set or set to empty value, the provider is selected automatically:
`native` when the z/OS classes are available, otherwise `endpoint` when it is enabled. When no provider is available,
every request that requires a SAF resource is denied and the application logs a warning at startup.

**note**: When the endpoint provider is explicitly set attribute `apiml.security.authorization.endpoint.enabled` is ignored. 

## Checking providers

### REST endpoint call

This provider is one way how to enable the feature outside the mainframe (ie. running in Docker).

- Method: `GET`
- URL: `{base path}/{userId}/{class}/{entity}/{level}`
- Response:
```json5
    {
        "authorized": "{true|false}",
        "error": "{true|false}",
        "message": "{message}"
    }
```

**note**: See also ZSS implementation https://github.com/zowe/zss/blob/master/c/authService.c

#### Configuration

`apiml.security.authorization.endpoint.enabled`
- `true` or `false`, `false` as default
- to enable provider via an endpoint

`apiml.security.authorization.endpoint.url`
- base path of endpoint's URL (`{base path}/{userId}/{class}/{entity}/{level}`) 
- as default `http://localhost:8542/saf-auth` (default location of ZSS endpoint)

### Native

This provider is the easiest way to use the feature on the mainframe.

Enable when classes `com.ibm.os390.security.PlatformAccessControl` and `com.ibm.os390.security.PlatformReturned`
are available on classpath. It uses [`method`](https://www.ibm.com/support/knowledgecenter/SSYKE2_8.0.0/com.ibm.java.zsecurity.api.80.doc/com.ibm.os390.security/com/ibm/os390/security/PlatformAccessControl.html?view=kc#checkPermission-java.lang.String-java.lang.String-java.lang.String-int-), so
for correct usage, the definition of `method` must be also matching.

### Testing off the mainframe

There is no provider that simulates SAF inside the product. To test off the mainframe, load the z/OS platform mock
(module `zos-platform-mock`) with `-Dloader.path`. It provides the z/OS classes of the `native` provider and answers
from a scenario file, whose `safAccess` section lists the permitted users by class, resource and access level.
See [zos-platform-mock/README.md](../zos-platform-mock/README.md).

## Protecting Access to REST API Endpoints

The REST API endpoints can be protected by the `org.springframework.security.access.prepost.PreAuthorize` annotation.

The module `apiml-security-common` defines two new security expressions:

- `boolean hasSafResourceAccess(String resourceClass, String resourceName, String accessLevel)` - returns `true` when user has access to the resource
- `boolean hasSafServiceResourceAccess(String resourceNameSuffix, String accessLevel)` - similar as the previous one but the resource class and resource name prefix is taken from the service configuration under keys `apiml.security.authorization.resourceClass` and `apiml.security.authorization.resourceNamePrefix`.

So you can do following:

```java
@GetMapping("/safProtectedResource")
@PreAuthorize("hasSafResourceAccess('FACILITY', 'BPX.SERVER', 'UPDATE')")
public Map<String, String> safProtectedResource(@ApiIgnore Authentication authentication) { /*...*/ }

@GetMapping("/anotherSafProtectedResource")
@PreAuthorize("hasSafServiceResourceAccess('RESOURCE', 'READ')")
public Map<String, String> anotherSafProtectedResource(@ApiIgnore Authentication authentication) { /*...*/ }
```

The second `@PreAuthorize` expression `hasSafServiceResourceAccess('RESOURCE', 'READ')` is effectively translated to `hasSafResourceAccess('${apiml.security.authorization.resourceClass}', '${apiml.security.authorization.resourceNamePrefix}RESOURCE', 'READ')`. In case of default values it would be `hasSafResourceAccess('ZOWE', 'APIML.RESOURCE', 'READ')`.

### Configuration

Default value of `apiml.security.authorization.resourceClass` is `ZOWE`.

Default value of `apiml.security.authorization.resourceNamePrefix` is `APIML.`.
