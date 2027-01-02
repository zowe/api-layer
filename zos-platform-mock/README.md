# z/OS platform mock

A test double of the z/OS Java classes API ML calls. With it, API ML takes its z/OS code paths on Linux:
SAF login, native SAF authorization, PassTickets, audit records and system information are answered from
a scenario file instead of a security product.

It is a separate jar that is loaded the way `IRRRacf.jar` is loaded on z/OS. It is not a dependency of any
shipped module and must never be on the class path of a production system.

API ML contains nothing that stands in for these classes. Off z/OS and without the mock:

- the authentication provider `saf` and the authorization provider `native` stop the start with a message that
  they require z/OS,
- a request for a PassTicket fails with `PassTicketsNotAvailableException`,
- with no authorization provider available, every request that requires a SAF resource is denied,
- audit records are dropped and no z/OS system information is reported.

## What it replaces

| z/OS class | Used by API ML for | Answered from |
|---|---|---|
| `com.ibm.os390.security.PlatformUser` | SAF login, password change | `users` |
| `com.ibm.os390.security.PlatformAccessControl` | native SAF resource check | `safAccess` |
| `com.ibm.eserver.zos.racf.IRRPassTicket` | PassTicket generation and evaluation | `passTickets` |
| `com.ibm.jzos.Rauditx` | audit records (SMF 83) | `audit`; records are kept for the test |
| `com.ibm.jzos.ZUtil` | job, user and system symbols | `system` |

Not covered: keyrings, AT-TLS, the native identity mapper (`libzowe-usermap.so`), z/OSMF and ZSS.

## Scenario

The scenario describes the mocked system. The default is
[`zos-mock-default.yml`](src/main/resources/zos-mock-default.yml); use your own file with
`-Dzos.mock.scenario=<path>` or the environment variable `ZOS_MOCK_SCENARIO`.

```yaml
system:
    esm: RACF                  # RACF, TSS or ACF2
    sysname: MOCK1
    userid: ZWESVUSR           # user ID of the started task
    passwordRevokeAfter: 3     # revoke a user after three wrong passwords
users:
    USER:
        password: validPassword
    EXPIRED:
        password: validPassword
        state: EXPIRED         # ACTIVE, EXPIRED or REVOKED
safAccess:                     # class -> profile -> access level -> users
    ZOWE:
        APIML.SERVICES:
            READ: [USER]
passTickets:
    ZOWEAPPL: {}               # applications with a PassTicket definition
audit:
    file: /tmp/audit.jsonl     # optional: append every audit record to this file
```

The file is read again when it changes. That also resets the state the mock keeps while running: changed
passwords, revoked users, evaluated PassTickets and audit records.

### Behaviour

- **Login.** Wrong password `EACCES`, expired password `EMVSEXPIRE`, revoked user `EMVSSAFEXTRERR`,
  undefined user `ESRCH`, invalid new password `EMVSPASSWORD`. Passwords up to eight characters ignore case
  unless `mixedCasePasswords` is set; password phrases are case-sensitive. A password change makes an expired
  password valid again.
- **Resource check.** A higher access level includes the lower ones. No permit gives `EPERM` with
  `JRNoResourceAccess`, an undefined profile `ESRCH` with `JRSAFResourceUndefined`, an undefined user `ESRCH`
  with `JRSAFNoUser` (`JRSAFResourceUndefined` with `esm: TSS`). The level `FAILURE` makes the check end with a
  security product error. Profile names are matched exactly; generic profiles are not supported.
- **PassTickets.** Eight characters, derived from user, application, time and the key of the application.
  Valid ten minutes and once, unless `replayProtection: false`. Two requests in the same second get the same
  ticket. Every process that uses the same scenario accepts the tickets of another one. An application
  without a definition fails with SAF 8, RACF 16, reason 28; an invalid ticket with 8, 16, 32.
- **Audit.** `ZosMock.get().audit().records()` returns what was issued. `audit.failWith` makes every request
  fail with the given return codes.

## Fidelity

The mock is built from the documented behaviour and from what API ML expects, not from a recording of a
real system. Known gaps:

- The high-order half of `errno2` is the placeholder `0x0BAD`; API ML evaluates only the low-order half.
- `errno2` of login failures is 0.
- PassTickets are not computed with the RACF algorithm, so they are not valid on a real system.
- State is kept per process. Two API ML instances do not share revoked users or changed passwords.

`ApimlContractTest` runs the API ML classes that call z/OS against the mock, so a change of what API ML
expects from the platform fails in this module.

## Use

### Where the build already loads it

- Unit and acceptance tests of `apiml` and `discoverable-client` (`testRuntimeOnly`), and the tests of this module.
- The Jib images of `apiml`, `discoverable-client` and `mock-services`, which exist for the integration tests
  (`gradle/jib.gradle`). The released container image is built from `apiml-package` and does not contain it.
- The services the integration tests start locally, and the `npm run api-layer` scripts (`-Dloader.path`).
- `mock-services`: the z/OSMF mock accepts a PassTicket of the mock for `IZUDFLT` in place of the password.

### In a JVM started by hand

```sh
java -Dloader.path=zos-platform-mock.jar -Dapiml.security.authorization.provider=native ... -jar apiml.jar
```

### Through the unchanged `start.sh` (`zos-like/`)

`zos-like/run.sh` starts an unzipped `apiml-package` the way it starts on z/OS. It puts a `uname` that
answers `OS/390` first on `PATH` and links the mock to `/usr/include/java_classes/IRRRacf.jar`, the loader
path `start.sh` uses on z/OS. `start.sh` then adds the `zos` profile, `-Xquickstart` and `-Xshareclasses`,
and API ML runs with its defaults for z/OS, for example `apiml.security.authorization.provider=native`.
It needs IBM Semeru (OpenJ9), because those are OpenJ9 options.

```sh
export APIML_PACKAGE_DIR=/path/to/unzipped/apiml-package
export ZOS_MOCK_JAR=zos-platform-mock/build/libs/zos-platform-mock.jar
export ZWE_java_home=/path/to/semeru
export ZWE_configs_apiml_security_auth_provider=saf   # SAF login; the default, z/OSMF, needs a z/OSMF
# ... the other ZWE_* variables of the instance: ports, certificates, storage
sh zos-platform-mock/zos-like/run.sh
```

`zos-like/smoke.sh <gateway url> <CA certificate> <client keystore> <password>` checks login outcomes,
native authorization and PassTickets on a freshly started instance with the default scenario.

`ZWE_configs_jvm_Dos_name=z/OS` makes the JVM report z/OS, which API ML requires before it reads system
information through JZOS. With it, `zos-utils` also tries to load `libzowe-usermap.so`, so set
`ZWE_configs_apiml_security_useInternalMapper=false` until that library has a replacement.
