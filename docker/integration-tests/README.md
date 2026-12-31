# Integration test environments (Docker Compose)

Each subdirectory here is a self-contained `docker-compose.yml` for one integration-test
topology - the same file is used by CI (`.github/workflows/integration-tests.yml`) and by a
developer running the tests locally, so a failure that reproduces on your machine is running
through the exact same containers as the CI job.

This replaces GitHub Actions' native `container:`/`services:` orchestration, which is hard to
troubleshoot (no `logs`/`exec`/`ps`, containers vanish the moment the job ends). Everything here
is driven with plain `docker compose`.

All CI jobs run the bundled `apiml` image (gateway, discovery, catalog, caching and ZAAS in one
container) plus supporting images, matching the API ML v4 single-service deployment.

| Directory                   | CI job(s)                                  | Topology                                                                                         |
|-----------------------------|--------------------------------------------|--------------------------------------------------------------------------------------------------|
| `citests/`                  | `CITests` (matrix: clustered / standalone) | `apiml` + `discoverable-client` + `mock-services`                                                  |
| `rate-limit/`               | `CITestsRateLimit`                         | `apiml` with the rate limiter sized to a bucket of 4 requests + `discoverable-client` + `mock-services` |
| `unknown-hostnames/`        | `CITestsUnknownHostnames`                  | `apiml` + `discoverable-client-unknown` + `mock-services-unknown` (hostnames outside cert SAN)    |
| `saf-provider-ha/`          | `CITestsSAFProviderHA`                     | `apiml`/`apiml-2` pair with SAF auth provider + `discoverable-client`                             |
| `ha/`                       | `CITestsHA` (matrix)                       | `apiml`/`apiml-2`/`apiml-3` triple, `discoverable-client`/`-2`, `mock-services`; normal + chaotic  |
| `central-registry/`         | `CentralRegistry`                          | domain `apiml` + `central-gateway-service` with central gateway registry, clients                 |
| `gateway-proxy/`            | `GatewayProxy`                             | `apiml` (domain 1) + `apiml-2` (domain 2) + `central-gateway-service` + clients                   |
| `ha-federation/`            | `CITestsHaFederation`                      | `apiml`/`apiml-2` federation pair sharing one Discovery + `discoverable-client` + `mock-services` |
| `discovery-basic-auth/`     | `CITestsDiscoveryBasicAuth`                | `apiml`/`apiml-2` pair with Eureka basic auth + clients                                           |
| `registration/`             | `CITestsRegistration`                      | `apiml` + `discoverable-client` + `mock-services`                                                  |
| `zosmf-without-jwt/`        | `CITestsZosmfWithoutJwt`                   | `apiml` configured for LTPA instead of JWT + clients                                               |
| `deterministic-lb/`         | `DeterministicHALoadBalancing`             | `apiml`/`apiml-2` pair with deterministic routing + `discoverable-client`/`-2` + `mock-services`   |
| `sticky-session-lb/`        | `StickySessionHALoadBalancing`             | same pair with sticky-session LB metadata                                                          |
| `with-infinispan/`          | `CITestsWithInfinispan`                    | `apiml`/`apiml-2` pair with infinispan-backed caching + clients                                    |
| `e2e-ui-tests/`             | `E2EUITests`                               | `gateway-service`/`gateway-service-2` (`apiml` image, OIDC config) + clients + on-demand cypress   |
| `node-python-services/`     | `CITestsNodeJsAndPythonServices`           | `apiml` + `mock-services` + Node.js/Python onboarding sample apps                                  |
| `service-prefix-replacer/`  | `CITestsServicePrefixReplacer`             | `apiml` with service ID prefix replacer + clients                                                  |
| `zaas/`                     | `CITestsZaas`                              | `apiml` with OIDC registry configuration + clients                                                 |

## Environment configuration files

The Gradle test runner runs on the host (`-Denvironment.config=-docker...` selects
`integration-tests/src/test/resources/environment-configuration-docker*.yml`). The compose action
adds the stack's hostnames to `/etc/hosts` as aliases of `127.0.0.1`, and each compose file
publishes every service on `127.0.0.1`, so the same hostnames work inside containers and from the
test runner:

- `environment-configuration-docker.yml` - single `apiml` host (`apiml`)
- `environment-configuration-docker-2-instances.yml` - `apiml`/`apiml-2`
- `environment-configuration-docker-ha.yml` - `apiml`/`apiml-2`/`apiml-3`
- `environment-configuration-docker-federation.yml` - two-node federation (`apiml`/`apiml-2`)
- `environment-configuration-docker-saf-ha.yml` - SAF provider HA
- `environment-configuration-docker-unknown-hostnames.yml` - unknown-hostname topology

### A note on multi-instance (HA) topologies

Every secondary/tertiary instance binds its **own distinct real port** via `APIML_SERVICE_PORT`
(and `APIML_INTERNAL_DISCOVERY_PORT` for the embedded discovery role of the bundled `apiml`
image), and the compose file publishes that same port on `127.0.0.1` - no port translation. The
numbering convention is consistent: **instance N's port is N followed by the primary's own last
4 digits**: `10010` -> `20010` -> `30010`, discovery `10011` -> `20011` -> `30011`, debug `5130`
-> `25130`, jacoco `6310` -> `26310`, JGroups `7600` -> `27600` -> `37600`.

The matching `environment-configuration-*.yml` files use comma-separated `host` and `port` lists
of equal length per service, positionally paired by
`ServiceConfiguration.getPortForHost(host)`. Keep the two lists in sync when adding an instance.
For topologies where a job needs a relabeled subset of hosts (for example the E2E job's
`gateway-service`/`gateway-service-2`), the job passes matching `-D...host=...` and
`-D...port=...` overrides so both lists stay the same length.

## Running a test locally

1. Generate certificates and build the images you need (only once, or after pulling service
   code changes):

   ```
   ./gradlew generateCertificates
   ./gradlew :apiml:jibDockerBuild :discoverable-client:jibDockerBuild :mock-services:jibDockerBuild -Pzowe.docker.tag=local
   ```

   (swap in whichever services the topology you're running needs - see that topology's
   `docker-compose.yml`). The freshly generated certificates are baked into the images, so the
   test client and the containers trust the same CA.

   `jibDockerBuild` targets your machine's own architecture (see `gradle/jib.gradle`), so it
   produces a native image on Apple Silicon too. `jib`/`jibBuildTar` used by CI stay `amd64`.

2. One-time per machine: alias the container hostnames to `127.0.0.1` so a process on your host
   (Gradle, IntelliJ) reaches them by the same hostnames the containers use. Requires sudo since
   it edits your hosts file; safe to re-run.

   ```
   ./docker/integration-tests/setup-hosts.sh add apiml discoverable-client mock-services
   ```

   Use the hostnames from the topology's compose file. Remove them later with
   `./docker/integration-tests/setup-hosts.sh remove`. On Windows add the same
   `127.0.0.1 <hostname>` lines to `C:\Windows\System32\drivers\etc\hosts`.

3. Start the stack:

   ```
   APIML_IMAGE_PREFIX=ghcr.io/zowe APIML_TAG=local \
     docker compose -f docker/integration-tests/citests/docker-compose.yml up -d
   ```

   Images are pulled from `${APIML_IMAGE_PREFIX}/${service}:${APIML_TAG}` (the CI action passes
   the resolved registry and the run's image tag). For topologies interpolating secrets (for
   example `e2e-ui-tests/` or `zaas/`), pass them via `.env` or `--env-file`.

4. Run (or debug) the tests from the host, using the same flags as the job's `run:` step in
   `.github/workflows/integration-tests.yml`:

   ```
   ./gradlew :integration-tests:runContainerModulithTests -Denvironment.config=-docker
   ```

   From IntelliJ run the Gradle task (or a single test class) and add the same `-D` flags under
   Run/Debug Configurations.

5. When done: `docker compose -f docker/integration-tests/<topology>/docker-compose.yml down -v`.

## Debugging into a running service from IntelliJ

Every service image has a fixed remote-debug (JDWP) port exposed on `127.0.0.1`. Primary
instances: `apiml` -> `5130`, `discoverable-client` -> `5122`, `mock-services` -> `5123`. Secondary
instances use instance number + primary port, e.g. `apiml-2` -> `25130`, `apiml-3` -> `35130`.
Create a "Remote JVM Debug" run configuration pointed at `localhost:<port>` and attach.

## Why hostname/SAN validation isn't affected

TLS hostname verification (SNI + certificate SAN checking) uses the hostname string, not how it
resolved to an IP. Whether `apiml` resolves via Docker's internal DNS (container-to-container) or
via the hosts file alias (host-to-container), the client sends the same SNI and checks the same
SAN; the certificates are unchanged (generated once by `./gradlew generateCertificates`).
Unknown-hostname scenarios are entirely container-to-container and unaffected either way.
