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
- `not-yet-ported.txt`: one property per line — properties the S2b step still has to
  port or classify. S2b must empty and delete this file.

The test fails on any difference not covered by either file and on any stale entry
(listed but not actually different on the scoped fixtures).
