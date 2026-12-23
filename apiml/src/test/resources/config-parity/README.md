# Config parity test

`ZoweYamlConfigParityTest` runs the frozen `#5166` reference launcher
(`config-parity/reference/`, never edit) against the fixtures in
`config-parity/fixtures/` and compares its `-D` arguments with the effective Spring
values produced by `ZoweYamlEnvironmentPostProcessor` (plus any system properties the
loader sets) for the same fixture.

Fixtures:

| Fixture | Scenario |
|---|---|
| `minimal.yaml` | Minimal configuration with PKCS12 certificate and default TLS limits |
| `saf-keyring-jceracfks.yaml` | SAF keyring `JCERACFKS` with `safkeyring://` locations |
| `attls.yaml` | AT-TLS server and client, protocol limits, legacy discovery credentials |
| `ha.yaml` | HA configuration; both `haInstances` (`ha1`, `ha2`) are checked separately |
| `debug-logger-levels.yaml` | Debug features and per-logger levels, certificate verification disabled |
| `full.yaml` | Remaining derivations: logging, catalog, gateway, connection, telemetry, storage, unique cookie, Eureka IP rule, runtime environment values |

Fixture flattening follows zowe-install-packaging `getZoweConfigEnv`/`Flattener`:
paths join with `_`, every character outside `[a-zA-Z0-9]` becomes `_`, arrays are
kept both joined with `,` and as `_<n>`, `components.apiml.*` becomes `ZWE_configs_*`
and the legacy namespaces stay `ZWE_components_<name>_*`. `ZWE_haInstance_hostname`,
`ZWE_DISCOVERY_SERVICES_LIST` and `ZWE_ALLOWED_DOMAINS` are computed from the merged
configuration the way zwe does. HA instances are flattened from the per-instance
merged YAML (`haInstances.<id>` overrides applied to the base, `hostname`/`sysname`
removed from the root, `haInstances` preserved).

Two checked-in files account for differences:

- `exceptions.txt`: `<property> <fixture|*> <reason>` — a deliberate, documented
  difference from the reference launcher. The reason must cite the reference lines.
- `org/zowe/apiml/config/jvm-system-properties.txt` (main resources): the design Q7
  classification of every non-Spring JVM system property the reference launcher passes.
  Properties classified `launcher` stay in the thin `start.sh` (S3a) and are skipped
  when comparing values; `java` properties are set by the loader with
  `System.setProperty` and are compared like any Spring property.

The test fails on any difference not covered by the exceptions file and on any stale
exception entry.

The fixtures run on Linux only. Both the reference launcher (`uname` != `OS/390`,
`start.sh:174-177`) and the loader (`os.name` != `z/OS`) omit the `zos` Spring profile
there, so the z/OS branch of `spring.profiles.active` is not covered by parity; it is
covered by `ZoweYamlLoggingDerivationTest` with an injected `os.name`.
