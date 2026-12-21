# API Mediation Layer Changelog

All notable changes to the Zowe API Mediation Layer package will be documented in this file.

## Unreleased

* **BREAKING CHANGE:** The API Mediation Layer's service registry is no longer Netflix Eureka. The Discovery Service now runs an in-sourced registry (`apiml-registry`, `apiml-registry-client`, `apiml-registry-client-spring`), the Gateway, ZAAS and API Catalog no longer use the Netflix client, and the Java and Spring onboarding enablers register through the registry client instead of building a Netflix `DiscoveryClient`. **The registry HTTP API external services and the onboarding enablers use is unchanged** — the frozen wire contract is captured from Eureka's own codecs and is reproduced byte-for-byte, so external services and the onboarding enablers register and query Discovery exactly as before. What changed is only the operator-facing paths outside the frozen contract: the `/eureka/` Freemarker dashboard is replaced by a JSON status document at `/eureka/status`, `/eureka/status` and `/eureka/lastn` are no longer HTML, and `GET /eureka/peerreplication` is not served. The operator-facing `eureka.*` configuration properties are renamed to `apiml.registry.*`; legacy `eureka.*` names remain accepted as deprecated aliases with a warning for at least one release, so existing `zowe.yaml` files continue to work while being migrated. `/application/eurekaversion` now reports the registry's monotonic `Applications.version()` rather than the Eureka-compatible UP-count. See [docs/service-registry-adr.md](docs/service-registry-adr.md) for the decision record, the frozen contract and the deliberately excluded paths. (#4950)
* Feature: The Caching Service and the discoverable client now read their registry entries through the same registry client, as do the Java, Spring and Micronaut onboarding enablers; the Python and Node.js enablers are unchanged HTTP clients. The `/application/eurekaversion` endpoint reports the registry's monotonic version across all API ML services, and `eureka.*` properties are migrated to `apiml.registry.*` with deprecated legacy aliases retained for at least one release. (#4950)
* **BREAKING CHANGE:** The Java onboarding enabler's public API changed with the registry-client migration: `ApiMediationClient.getEurekaClient()` is replaced by `getRegistryClient()` (returns `org.zowe.apiml.registry.client.RegistryClient` instead of Netflix's `EurekaClient`), and `EurekaClientProvider`/`EurekaClientConfigProvider` take and return the enabler's own types. Third-party implementations of those interfaces must be updated; there is no deprecated bridge because the Netflix types are no longer on the enabler's classpath. (#4950)

## `3.6.2 (2026-10-23)`
* Breaking change:  make actuator endpoints authenticated (#4917) ([bc467ba](https://github.com/zowe/api-layer/commit/bc467ba)), closes [#4917](https://github.com/zowe/api-layer/issues/4917)
* Breaking change:  do not allow simple requests for login (#4823) ([207350f](https://github.com/zowe/api-layer/commit/207350f)), closes [#4823](https://github.com/zowe/api-layer/issues/4823)
* Breaking change:  remove apiml.service.allowEncodedSlashes in favor of enableStrictUrlValidation (#4830) ([b889eef](https://github.com/zowe/api-layer/commit/b889eef)), closes [#4830](https://github.com/zowe/api-layer/issues/4830)
* Breaking change:  keep strict URL validation as default (#4812) ([fa91df1](https://github.com/zowe/api-layer/commit/fa91df1)), closes [#4812](https://github.com/zowe/api-layer/issues/4812)

* Feature:  enhanced logging options for modulith (#5002) ([c034877](https://github.com/zowe/api-layer/commit/c034877)), closes [#5002](https://github.com/zowe/api-layer/issues/5002)
* Feature:  add env var config layer for EurekaClient intervals — GH#4774 (#4794) ([30ba943](https://github.com/zowe/api-layer/commit/30ba943)), closes [GH#4774](https://github.com/GH/issues/4774) [#4794](https://github.com/zowe/api-layer/issues/4794)
* Feature:  API Catalog using client certificate to obtain API Doc (#4844) ([f3f77f8](https://github.com/zowe/api-layer/commit/f3f77f8)), closes [#4844](https://github.com/zowe/api-layer/issues/4844)
* Feature:  define local address binding for outbound connections (#4815) ([fd20eb9](https://github.com/zowe/api-layer/commit/fd20eb9)), closes [#4815](https://github.com/zowe/api-layer/issues/4815)
* Feature:  Implement allowlist for URL domains (#4656) ([9dc2bb6](https://github.com/zowe/api-layer/commit/9dc2bb6)), closes [#4656](https://github.com/zowe/api-layer/issues/4656)
* Feature:  quiet logging level (#4760) ([70369c3](https://github.com/zowe/api-layer/commit/70369c3)), closes [#4760](https://github.com/zowe/api-layer/issues/4760)
* Feature:  require permissions to use debug with modifiable actuator (#4820) ([789aee0](https://github.com/zowe/api-layer/commit/789aee0)), closes [#4820](https://github.com/zowe/api-layer/issues/4820)
* Feature:  Return token claims on OIDC validation (#4641) ([cad03c1](https://github.com/zowe/api-layer/commit/cad03c1)), closes [#4641](https://github.com/zowe/api-layer/issues/4641)
* Feature:  support IP masks in domain allow list validations (#4898) ([20717cb](https://github.com/zowe/api-layer/commit/20717cb)), closes [#4898](https://github.com/zowe/api-layer/issues/4898)
* Feature:  Support Java 25 for API ML v3.x.x — GH#4727 (#4728) ([f1834ac](https://github.com/zowe/api-layer/commit/f1834ac)), closes [GH#4727](https://github.com/GH/issues/4727) [#4728](https://github.com/zowe/api-layer/issues/4728)
* Feature:  Use env variables or properties (#5006) ([9f2fb59](https://github.com/zowe/api-layer/commit/9f2fb59)), closes [#5006](https://github.com/zowe/api-layer/issues/5006)
* Feature:  Use multiple public keys for signature verification  (#5015) ([ce5eb5b](https://github.com/zowe/api-layer/commit/ce5eb5b)), closes [#5015](https://github.com/zowe/api-layer/issues/5015)
* Feature:  z/OSMF JWT Preflight Check (#4531) ([ecd6587](https://github.com/zowe/api-layer/commit/ecd6587)), closes [#4531](https://github.com/zowe/api-layer/issues/4531)
* Feature:  OpenTelemetry log signals for invalid authentication (#4551) ([08c315d](https://github.com/zowe/api-layer/commit/08c315d)), closes [#4551](https://github.com/zowe/api-layer/issues/4551)

* Bugfix:  Validate port in allowed domains list (#4934) ([d521ba5](https://github.com/zowe/api-layer/commit/d521ba5)), closes [#4934](https://github.com/zowe/api-layer/issues/4934)
* Bugfix:  More restrictive fetch metadata validation (#4908) ([50684ae](https://github.com/zowe/api-layer/commit/50684ae)), closes [#4908](https://github.com/zowe/api-layer/issues/4908)
* Bugfix:  Do not show the whole JWT on debug message (#5024) ([fe1de49](https://github.com/zowe/api-layer/commit/fe1de49)), closes [#5024](https://github.com/zowe/api-layer/issues/5024)
* Bugfix:  Fix sanitization of HTML code that is injected into Catalog web (#5027) ([da8f25f](https://github.com/zowe/api-layer/commit/da8f25f)), closes [#5027](https://github.com/zowe/api-layer/issues/5027)
* Bugfix:  Fix validation during generation of ESM command to define distributed identity mapping (#5026) ([975a99d](https://github.com/zowe/api-layer/commit/975a99d)), closes [#5026](https://github.com/zowe/api-layer/issues/5026)
* Bugfix:  Remove unverified LTPA token extraction paths (#4816) ([61750f8](https://github.com/zowe/api-layer/commit/61750f8)), closes [#4816](https://github.com/zowe/api-layer/issues/4816)
* Bugfix:  add csrf token header if available (#4675) ([8ae4f2c](https://github.com/zowe/api-layer/commit/8ae4f2c)), closes [#4675](https://github.com/zowe/api-layer/issues/4675)
* Bugfix:  add default address constructor (#4912) ([212beba](https://github.com/zowe/api-layer/commit/212beba)), closes [#4912](https://github.com/zowe/api-layer/issues/4912)
* Bugfix:  add default allow list (#4692) ([55a3e86](https://github.com/zowe/api-layer/commit/55a3e86)), closes [#4692](https://github.com/zowe/api-layer/issues/4692)
* Bugfix:  add negative tests for saf resource check  (#4889) ([ac8bfa9](https://github.com/zowe/api-layer/commit/ac8bfa9)), closes [#4889](https://github.com/zowe/api-layer/issues/4889)
* Bugfix:  Add reason and action fields to 10 log messages — GH#4744 (#4745) ([a988dc0](https://github.com/zowe/api-layer/commit/a988dc0)), closes [GH#4744](https://github.com/GH/issues/4744) [#4745](https://github.com/zowe/api-layer/issues/4745)
* Bugfix:  add scheme validation to registration metadata (#4835) ([702ecad](https://github.com/zowe/api-layer/commit/702ecad)), closes [#4835](https://github.com/zowe/api-layer/issues/4835)
* Bugfix:  add techdocs broadcom domain to default allowlist (#4730) ([8850986](https://github.com/zowe/api-layer/commit/8850986)), closes [#4730](https://github.com/zowe/api-layer/issues/4730)
* Bugfix:  Add validation hostname of registered service against allowed list (#4833) ([5ff378f](https://github.com/zowe/api-layer/commit/5ff378f)), closes [#4833](https://github.com/zowe/api-layer/issues/4833)
* Bugfix:  Add validation IP address of registered service against allowed list (#4837) ([ac5f136](https://github.com/zowe/api-layer/commit/ac5f136)), closes [#4837](https://github.com/zowe/api-layer/issues/4837)
* Bugfix:  Allow local IP addresses during validation of an onboarding service (#4887) ([731d9af](https://github.com/zowe/api-layer/commit/731d9af)), closes [#4887](https://github.com/zowe/api-layer/issues/4887)
* Bugfix:  cache items only when coming from trusted proxy (#4651) ([6ba8eb4](https://github.com/zowe/api-layer/commit/6ba8eb4)), closes [#4651](https://github.com/zowe/api-layer/issues/4651)
* Bugfix:  Caching storage mode validation for modulith and caching service accepts empty keyring password ([a0caa89](https://github.com/zowe/api-layer/commit/a0caa89)), closes [#4805](https://github.com/zowe/api-layer/issues/4805)
* Bugfix:  call the correct method in eureka wrapper (#4952) ([4f296b3](https://github.com/zowe/api-layer/commit/4f296b3)), closes [#4952](https://github.com/zowe/api-layer/issues/4952)
* Bugfix:  Catalog vite dev server and add HTTPS support (#4851) ([18d680d](https://github.com/zowe/api-layer/commit/18d680d)), closes [#4851](https://github.com/zowe/api-layer/issues/4851)
* Bugfix:  change cors disabled behaviour (#4848) ([fa3c836](https://github.com/zowe/api-layer/commit/fa3c836)), closes [#4848](https://github.com/zowe/api-layer/issues/4848)
* Bugfix:  check for null entries in eureka properties (#4829) ([63ae39e](https://github.com/zowe/api-layer/commit/63ae39e)), closes [#4829](https://github.com/zowe/api-layer/issues/4829)
* Bugfix:  check if dir exists (#4615) ([ac3ad5e](https://github.com/zowe/api-layer/commit/ac3ad5e)), closes [#4615](https://github.com/zowe/api-layer/issues/4615)
* Bugfix:  close stale client connections on z/OS TCP/IP stack restart — GH#4776 (#4792) ([8b63526](https://github.com/zowe/api-layer/commit/8b63526)), closes [GH#4776](https://github.com/GH/issues/4776) [#4792](https://github.com/zowe/api-layer/issues/4792)
* Bugfix:  CORS Defaults (#4758) ([46de7a8](https://github.com/zowe/api-layer/commit/46de7a8)), closes [#4758](https://github.com/zowe/api-layer/issues/4758)
* Bugfix:  Debug message when registration to Discovery is not allowed (#5009) ([d2b6f90](https://github.com/zowe/api-layer/commit/d2b6f90)), closes [#5009](https://github.com/zowe/api-layer/issues/5009)
* Bugfix:  ensure that the behavior is safe when using BASE within vite (#4788) ([73fd318](https://github.com/zowe/api-layer/commit/73fd318)), closes [#4788](https://github.com/zowe/api-layer/issues/4788)
* Bugfix:  escalate peer read timeouts after max retries — GH#4777 (#4780) ([c7c1051](https://github.com/zowe/api-layer/commit/c7c1051)), closes [GH#4777](https://github.com/GH/issues/4777) [#4780](https://github.com/zowe/api-layer/issues/4780)
* Bugfix:  fall back to eureka client ip address native discovery when ip address is not set (#4873) ([3b4378c](https://github.com/zowe/api-layer/commit/3b4378c)), closes [#4873](https://github.com/zowe/api-layer/issues/4873)
* Bugfix:  Fix deathlock during statically registering services (#4657) ([05164bb](https://github.com/zowe/api-layer/commit/05164bb)), closes [#4657](https://github.com/zowe/api-layer/issues/4657)
* Bugfix:  Force enable HSTS (#4802) ([5186a27](https://github.com/zowe/api-layer/commit/5186a27)), closes [#4802](https://github.com/zowe/api-layer/issues/4802)
* Bugfix:  handle metadata validation exception (#4888) ([4932167](https://github.com/zowe/api-layer/commit/4932167)), closes [#4888](https://github.com/zowe/api-layer/issues/4888)
* Bugfix:  infinispan issue in HA on java 21+, auto-construct initial hosts and make Infinispan configurat ([859e21e](https://github.com/zowe/api-layer/commit/859e21e)), closes [#4731](https://github.com/zowe/api-layer/issues/4731)
* Bugfix:  log message in case of Infinispan exception when cache is corrupted (#4867) ([9ae8fa1](https://github.com/zowe/api-layer/commit/9ae8fa1)), closes [#4867](https://github.com/zowe/api-layer/issues/4867)
* Bugfix:  mask passwords in ToString methods (#4992) ([c84d005](https://github.com/zowe/api-layer/commit/c84d005)), closes [#4992](https://github.com/zowe/api-layer/issues/4992)
* Bugfix:  pass JSON Web Tokens (JWT) as a header rather than as a request parameter (#4818) ([ddd2760](https://github.com/zowe/api-layer/commit/ddd2760)), closes [#4818](https://github.com/zowe/api-layer/issues/4818)
* Bugfix:  PAT improvements (#4971) ([4c15267](https://github.com/zowe/api-layer/commit/4c15267)), closes [#4971](https://github.com/zowe/api-layer/issues/4971)
* Bugfix:  recover from corrupted Infinispan global state (#4827) ([8089145](https://github.com/zowe/api-layer/commit/8089145)), closes [#4827](https://github.com/zowe/api-layer/issues/4827)
* Bugfix:  Remove loopback and local addresses from automatically allowed ones (#4892) ([4273a46](https://github.com/zowe/api-layer/commit/4273a46)), closes [#4892](https://github.com/zowe/api-layer/issues/4892)
* Bugfix:  require basic auth for /eureka when TLS validation is disabled  (#4734) ([cdc4f9a](https://github.com/zowe/api-layer/commit/cdc4f9a)), closes [#4734](https://github.com/zowe/api-layer/issues/4734)
* Bugfix:  restore default allow credentials to true (#4872) ([81cde5b](https://github.com/zowe/api-layer/commit/81cde5b)), closes [#4872](https://github.com/zowe/api-layer/issues/4872)
* Bugfix:  sanitize OIDC returnUrl to prevent open redirect (#4813) ([c547a03](https://github.com/zowe/api-layer/commit/c547a03)), closes [#4813](https://github.com/zowe/api-layer/issues/4813)
* Bugfix:  set frame options to same origin (#4799) ([ec01ae3](https://github.com/zowe/api-layer/commit/ec01ae3)), closes [#4799](https://github.com/zowe/api-layer/issues/4799)
* Bugfix:  set up retry for auth calls routed through Gateway (#4899) ([4cd80a0](https://github.com/zowe/api-layer/commit/4cd80a0)), closes [#4899](https://github.com/zowe/api-layer/issues/4899)
* Bugfix:  Support Java 21 by removing encoding (#4659) ([b76ff8a](https://github.com/zowe/api-layer/commit/b76ff8a)), closes [#4659](https://github.com/zowe/api-layer/issues/4659)
* Bugfix:  Support wildcard in SAN during validation of certificate by certificate-analyzer (#4676) ([95956df](https://github.com/zowe/api-layer/commit/95956df)), closes [#4676](https://github.com/zowe/api-layer/issues/4676)
* Bugfix:  Support zOSMF and zosmf as the property. (#4903) ([7b544c8](https://github.com/zowe/api-layer/commit/7b544c8)), closes [#4903](https://github.com/zowe/api-layer/issues/4903)
* Bugfix:  update csp default (#4964) ([98693d3](https://github.com/zowe/api-layer/commit/98693d3)), closes [#4964](https://github.com/zowe/api-layer/issues/4964)
* Bugfix:  update markdown-it to 14.3.0 and linkify-it to 5.0.2 (CVE-2026-48988, CVE-2026-59887) (#4875) ([49cf9a1](https://github.com/zowe/api-layer/commit/49cf9a1)), closes [#4875](https://github.com/zowe/api-layer/issues/4875)
* Bugfix:  use explicit SnakeYAML constructors for security (#4786) ([bf06085](https://github.com/zowe/api-layer/commit/bf06085)), closes [#4786](https://github.com/zowe/api-layer/issues/4786)
* Bugfix:  Use host verifier in Eureka peer communication based on the configuration (#4633) ([d0b7c53](https://github.com/zowe/api-layer/commit/d0b7c53)), closes [#4633](https://github.com/zowe/api-layer/issues/4633)
* Bugfix:  use pattern instead of string matcher (#4897) ([8d70ceb](https://github.com/zowe/api-layer/commit/8d70ceb)), closes [#4897](https://github.com/zowe/api-layer/issues/4897)
* Bugfix:  Use relaxed firewall only for routed request (#4643) ([3ae4c81](https://github.com/zowe/api-layer/commit/3ae4c81)), closes [#4643](https://github.com/zowe/api-layer/issues/4643)
* Bugfix:  using connection manager shared (#4883) ([686fffa](https://github.com/zowe/api-layer/commit/686fffa)), closes [#4883](https://github.com/zowe/api-layer/issues/4883)
* Bugfix:  validate metadata in api catalog too (#4922) ([364af11](https://github.com/zowe/api-layer/commit/364af11)), closes [#4922](https://github.com/zowe/api-layer/issues/4922)
* Bugfix:  Verification eureka credential in constant time (#4831) ([0dc4266](https://github.com/zowe/api-layer/commit/0dc4266)), closes [#4831](https://github.com/zowe/api-layer/issues/4831)
* Bugfix:  fix issue with eureka replicas in case of AT-TLS + HA (#4628) ([88a3ab8](https://github.com/zowe/api-layer/commit/88a3ab8)), closes [#4628](https://github.com/zowe/api-layer/issues/4628)
* Bugfix:  Fix security rule in Caching Service when certificate validation is relaxed (#4632) ([e0a9329](https://github.com/zowe/api-layer/commit/e0a9329)), closes [#4632](https://github.com/zowe/api-layer/issues/4632)
* Bugfix:  redirect HTTP to HTTPS (#5036) ([edda95d](https://github.com/zowe/api-layer/commit/edda95d)), closes [#5036](https://github.com/zowe/api-layer/issues/5036)
* Bugfix:  handle OIDC errors (#5018) ([4c61bfc](https://github.com/zowe/api-layer/commit/4c61bfc)), closes [#5018](https://github.com/zowe/api-layer/issues/5018)
* Bugfix:  catalog-ui: remove tile fields from onboarding wizard (#4987) ([40866b0](https://github.com/zowe/api-layer/commit/40866b0)), closes [#4987](https://github.com/zowe/api-layer/issues/4987)
* Bugfix:  missing otel logs on info level (#4955) ([eecd3fb](https://github.com/zowe/api-layer/commit/eecd3fb)), closes [#4955](https://github.com/zowe/api-layer/issues/4955)
* Bugfix:  add a content security policy to the API Catalog for enhanced security (#4926) ([1b3dfdc](https://github.com/zowe/api-layer/commit/1b3dfdc)), closes [#4926](https://github.com/zowe/api-layer/issues/4926)
* Bugfix:  z/OSMF retry during authentication (#4928) ([f0e1e50](https://github.com/zowe/api-layer/commit/f0e1e50)), closes [#4928](https://github.com/zowe/api-layer/issues/4928)
* Bugfix:  metadata validation on intermediate segments (#4915) ([57bc553](https://github.com/zowe/api-layer/commit/57bc553)), closes [#4915](https://github.com/zowe/api-layer/issues/4915)
* Bugfix:  Run turbofilters only when they should (#4909) ([f245ab9](https://github.com/zowe/api-layer/commit/f245ab9)), closes [#4909](https://github.com/zowe/api-layer/issues/4909)
* Bugfix:  reduce conformance criteria violation logging (#4627) ([181a341](https://github.com/zowe/api-layer/commit/181a341)), closes [#4627](https://github.com/zowe/api-layer/issues/4627)

## `APIML 3.5.19 / Zowe 3.5.0 (2026-05-20)`

* Feature:  OpenTelemetry configuration has been configured with API ML's `SSLContext` to handle secure connections to external OTel collectors. (#4537) ([a6d6863](https://github.com/zowe/api-layer/commit/a6d6863)), closes [#4537](https://github.com/zowe/api-layer/issues/4537)
* Feature:  OpenTelemetry logging capability has been added to the routing and API ML-bound requests. (#4509) ([bff02c5](https://github.com/zowe/api-layer/commit/bff02c5)), closes [#4509](https://github.com/zowe/api-layer/issues/4509)
* Feature:  Users can now configure client and server SSL separately. This change allows API ML to read configuration from the `apiml.service.ssl` section with fallback to the `server.sll` section. (#4507) ([606d2b3](https://github.com/zowe/api-layer/commit/606d2b3)), closes [#4507](https://github.com/zowe/api-layer/issues/4507)
* Feature:  Properties specifying "required", "additional", and "recommended" has been applied to base signals from API ML OpenTelemetry implementation with defaults. (#4456) ([5ee02e6](https://github.com/zowe/api-layer/commit/5ee02e6)), closes [#4456](https://github.com/zowe/api-layer/issues/4456)
* Feature:  The Apache license to nodejs and Python enablers has been added. (#4500) ([9040130](https://github.com/zowe/api-layer/commit/9040130)), closes [#4500](https://github.com/zowe/api-layer/issues/4500)
* Feature:  JVM parameters are now read from the zowe.yaml. (#4485) ([dd51ee1](https://github.com/zowe/api-layer/commit/dd51ee1)), closes [#4485](https://github.com/zowe/api-layer/issues/4485)
* Feature:  Binding on multiple network interfaces is now supported. Each service can now define a list in configuration value `server.address`. (#4457) ([581217a](https://github.com/zowe/api-layer/commit/581217a)), closes [#4457](https://github.com/zowe/api-layer/issues/4457)
* Feature: Add Zowe version to the Gateway Homepage (#4569)([4c4b540](https://github.com/zowe/api-layer/commit/4c4b540cf90f1cd51bcb61397064039fceb83927)), closes [#4569](https://github.com/zowe/api-layer/issues/4569)



* Bugfix:  Enabled API Catalog access with OIDC in single-service deployments. (#4536) ([938f023](https://github.com/zowe/api-layer/commit/938f023)), closes [#4536](https://github.com/zowe/api-layer/issues/4536)
* Bugfix:  Allowed empty values in the authorization provider setting. (#4585) ([a143345](https://github.com/zowe/api-layer/commit/a143345)), closes [#4585](https://github.com/zowe/api-layer/issues/4585)
* Bugfix:  Fixed the API ML startup message for HA scenarios. (#4582) ([999ea67](https://github.com/zowe/api-layer/commit/999ea67)), closes [#4582](https://github.com/zowe/api-layer/issues/4582)
* Bugfix:  Cleaned log output for OTel ITs. (#4570) ([294f10d](https://github.com/zowe/api-layer/commit/294f10d)), closes [#4570](https://github.com/zowe/api-layer/issues/4570)
* Bugfix:  Optimized routing by removing unnecessary Caching service calls for sticky session checks. (#4549) ([0eb08d4](https://github.com/zowe/api-layer/commit/0eb08d4)), closes [#4549](https://github.com/zowe/api-layer/issues/4549)
* Bugfix:  Updated start.sh and configuration scripts to correctly pass multiple bound IP addresses to the API Mediation Layer. (#4578) ([7086467](https://github.com/zowe/api-layer/commit/7086467)), closes [#4578](https://github.com/zowe/api-layer/issues/4578)
* Bugfix:  Improved single-service caches using Infinispan. (#4548) ([6ec2a1e](https://github.com/zowe/api-layer/commit/6ec2a1e)), closes [#4548](https://github.com/zowe/api-layer/issues/4548)
* Bugfix:  Enabled configuration of Infinispan storage segments to allow for a reduced number of index files. (#4521) ([d4b3c87](https://github.com/zowe/api-layer/commit/d4b3c87)), closes [#4521](https://github.com/zowe/api-layer/issues/4521)
* Bugfix:  Fixed propagation of the apiml.debug property in start.sh. (#4540) ([fd34334](https://github.com/zowe/api-layer/commit/fd34334)), closes [#4540](https://github.com/zowe/api-layer/issues/4540)
* Bugfix:  Improved debugging capabilities for JWTs. (#4516) ([3703e08](https://github.com/zowe/api-layer/commit/3703e08)), closes [#4516](https://github.com/zowe/api-layer/issues/4516)
* Bugfix:  Switched the default WebSocket client from Netty to Tomcat to resolve failures with rapid split-frame responses. (#4519) ([e2371c9](https://github.com/zowe/api-layer/commit/e2371c9)), closes [#4519](https://github.com/zowe/api-layer/issues/4519)
* Bugfix:  Allowed VSAM details to be stored in the apiml and caching-service namespaces. (#4514) ([816dab9](https://github.com/zowe/api-layer/commit/816dab9)), closes [#4514](https://github.com/zowe/api-layer/issues/4514)
* Bugfix:  Added correct styling for Open API 3.1. (#4513) ([a97322d](https://github.com/zowe/api-layer/commit/a97322d)), closes [#4513](https://github.com/zowe/api-layer/issues/4513)
* Bugfix:  Added the default JDK DNS resolver. (#4496) ([4d87cc3](https://github.com/zowe/api-layer/commit/4d87cc3)), closes [#4496](https://github.com/zowe/api-layer/issues/4496)
* Bugfix:  Fixed schema validation in API ML components. (#4438) ([6cde33d](https://github.com/zowe/api-layer/commit/6cde33d)), closes [#4438](https://github.com/zowe/api-layer/issues/4438)
* Bugfix:  Added the Referer header. (#4479) ([bb2872b](https://github.com/zowe/api-layer/commit/bb2872b)), closes [#4479](https://github.com/zowe/api-layer/issues/4479)
* Bugfix:  Improved troubleshooting by logging details of certificates ignored during API Layer client authentication through a new shared utility class. (#4415) ([8e74e5f](https://github.com/zowe/api-layer/commit/8e74e5f)), closes [#4415](https://github.com/zowe/api-layer/issues/4415)
* Bugfix:  Set JVM console encoding to IBM-1047 for Java 21. (#4482) ([0a636a4](https://github.com/zowe/api-layer/commit/0a636a4)), closes [#4482](https://github.com/zowe/api-layer/issues/4482)
* Bugfix:  Fixed infinispan configuration, exception handling, and the overall cache operation. (v3) (#4450) ([c2133d8](https://github.com/zowe/api-layer/commit/c2133d8)), closes [#4450](https://github.com/zowe/api-layer/issues/4450)
* Bugfix:  Fixed Caching Service stability for single-service deployment (#4544)([215cc5](https://github.com/zowe/api-layer/commit/0b209f051b6c48171f7df18b4128062ad0215cc5)), closes [#4544](https://github.com/zowe/api-layer/issues/4544)
* Bugfix: Catch the issues with service unavailable other than the Connect Timeout (#4590)[2042eff](https://github.com/zowe/api-layer/commit/2042eff2a514208ae23155800ab385e7a36cf120), closes [#4590](https://github.com/zowe/api-layer/issues/4590)


## `APIML 3.5.3 / Zowe 3.4.1 (2026-01-29)`

* Feature:  Support binding on multiple network interfaces (#4457) ([581217a](https://github.com/zowe/api-layer/commit/581217a)), closes [#4457](https://github.com/zowe/api-layer/issues/4457)


* Bugfix:  Fix infinispan configuration, exception handling, and the whole cache operation (v3) (#4450) ([c2133d8](https://github.com/zowe/api-layer/commit/c2133d8)), closes [#4450](https://github.com/zowe/api-layer/issues/4450)
* Bugfix:  expect 401 on info endpoint (#4460) ([cc98e7c](https://github.com/zowe/api-layer/commit/cc98e7c)), closes [#4460](https://github.com/zowe/api-layer/issues/4460)
* Bugfix:  disable hostname validation (#4452) ([4f546b6](https://github.com/zowe/api-layer/commit/4f546b6)), closes [#4452](https://github.com/zowe/api-layer/issues/4452)
* Bugfix:  Fix error message during  the shutdown of the Discovery service (#4390) ([4955206](https://github.com/zowe/api-layer/commit/4955206)), closes [#4390](https://github.com/zowe/api-layer/issues/4390)
* Bugfix:  Loading jwks with nonstrict certificate validation (#4442) ([45de135](https://github.com/zowe/api-layer/commit/45de135)), closes [#4442](https://github.com/zowe/api-layer/issues/4442)
* Bugfix:  remove reversecategorize filter from attls (#4441) ([2a26ebb](https://github.com/zowe/api-layer/commit/2a26ebb)), closes [#4441](https://github.com/zowe/api-layer/issues/4441)
* Bugfix:  AT-tLS in single service mode fixes (#4435) ([5e7c275](https://github.com/zowe/api-layer/commit/5e7c275)), closes [#4435](https://github.com/zowe/api-layer/issues/4435)
* Bugfix:  Fix Node.js enabler (#4434) ([172ec16](https://github.com/zowe/api-layer/commit/172ec16)), closes [#4434](https://github.com/zowe/api-layer/issues/4434)
* Bugfix:  Loading JWKs from z/OSMF (#4432) ([d592a4e](https://github.com/zowe/api-layer/commit/d592a4e)), closes [#4432](https://github.com/zowe/api-layer/issues/4432)

## `APIML 3.4.10 / Zowe 3.4.0 (2026-01-06)`

* Feature:  Enable opentelemetry for modulith  (#4380) ([259a2fc](https://github.com/zowe/api-layer/commit/259a2fc)), closes [#4380](https://github.com/zowe/api-layer/issues/4380)
* Feature:  Support keyrings with ICSF keys (#4354) ([eeb3ade](https://github.com/zowe/api-layer/commit/eeb3ade)), closes [#4354](https://github.com/zowe/api-layer/issues/4354)
* Feature:  Update z/OSMF template to use the SAF provider as default (#4374) ([9e8c85c](https://github.com/zowe/api-layer/commit/9e8c85c)), closes [#4374](https://github.com/zowe/api-layer/issues/4374)
* Feature:  Support multiple OIDC providers at the same time (#4295) ([801927f](https://github.com/zowe/api-layer/commit/801927f)), closes [#4295](https://github.com/zowe/api-layer/issues/4295)

* Bugfix:  Add service ID validation (#4375, #4329) ([ec4000c](https://github.com/zowe/api-layer/commit/ec4000c). [3a20fef](https://github.com/zowe/api-layer/commit/3a20fef364602d38dd7d7934ee090df8eb41320c)), closes [#4375](https://github.com/zowe/api-layer/issues/4375), [#4329](https://github.com/zowe/api-layer/pull/4392)
* Bugfix:  Certificate chain parsing with Java JCA Hybrid provider (#4376) ([cccd895](https://github.com/zowe/api-layer/commit/cccd895)), closes [#4376](https://github.com/zowe/api-layer/issues/4376)
* Bugfix:  Close expired connections (#4383, #4389) ([abb4c58](https://github.com/zowe/api-layer/commit/abb4c58), [0399195](https://github.com/zowe/api-layer/commit/0399195ace862feb863a837379dcaa4a43267574)), closes [#4383](https://github.com/zowe/api-layer/issues/4383), [#4389](https://github.com/zowe/api-layer/pull/4389)
* Bugfix:  Correct description in API doc (#4348) ([79e67dd](https://github.com/zowe/api-layer/commit/79e67dd)), closes [#4348](https://github.com/zowe/api-layer/issues/4348)
* Bugfix:  Environment variable in start.sh for ICSF (#4369) ([b607910](https://github.com/zowe/api-layer/commit/b607910)), closes [#4369](https://github.com/zowe/api-layer/issues/4369)
* Bugfix:  Fix shell script from #4357 (#4382) ([778f45e](https://github.com/zowe/api-layer/commit/778f45e)), closes [#4357](https://github.com/zowe/api-layer/issues/4357) [#4382](https://github.com/zowe/api-layer/issues/4382)
* Bugfix:  Fix Spel expression in case of non-defined variable (#4361) ([60c0b83](https://github.com/zowe/api-layer/commit/60c0b83)), closes [#4361](https://github.com/zowe/api-layer/issues/4361)
* Bugfix:  Fix Integration tests to run with SAF auth provider (#4386) ([274b424](https://github.com/zowe/api-layer/commit/274b424)), closes [#4386](https://github.com/zowe/api-layer/issues/4386)
* Bugfix:  Resolve conflicting beans (#4387) ([e551700](https://github.com/zowe/api-layer/commit/e551700)), closes [#4387](https://github.com/zowe/api-layer/issues/4387)
* Bugfix:  Fix URLs for onboarding when AT-TLS is enabled (#4169) ([fc46df1](https://github.com/zowe/api-layer/commit/fc46df1)), closes [#4169](https://github.com/zowe/api-layer/issues/4169)

## `APIML 3.3.12 / Zowe 3.3.1 (2025-10-24)`

* Feature:  Support configurable username field for OIDC tokens (#4300) ([f9711b2](https://github.com/zowe/api-layer/commit/f9711b2)), closes [#4300](https://github.com/zowe/api-layer/issues/4300)
* Feature:  Support multiple OIDC providers at the same time (#4295) ([686061c](https://github.com/zowe/api-layer/commit/801927)), closes [#4321](https://github.com/zowe/api-layer/issues/4295)
* Feature:  (Onboarding Nodejs Enabler) Expose Eureka class from EurekaClient for better customization control (#4311) ([ab71686](https://github.com/zowe/api-layer/commit/ab71686)), closes [#4311](https://github.com/zowe/api-layer/issues/4311)
* Feature:  Support multi-value OIDC claims for userId mapping (#4308) ([d7fbaca](https://github.com/zowe/api-layer/commit/d7fbaca)), closes [#4308](https://github.com/zowe/api-layer/issues/4308) 
* Feature:  Support Keycloak as OIDC provider in integration tests (#4321) ([686061c](https://github.com/zowe/api-layer/commit/686061c)), closes [#4321](https://github.com/zowe/api-layer/issues/4321) 


* Bugfix:  Respect encoded slashes in redirect header (#4328) ([da9ee87](https://github.com/zowe/api-layer/commit/da9ee87)), closes [#4328](https://github.com/zowe/api-layer/issues/4328)
* Bugfix:  OIDC redirectUri default in java code to prevent startup error (#4329) ([644c9c9](https://github.com/zowe/api-layer/commit/644c9c9)), closes [#4329](https://github.com/zowe/api-layer/issues/4329)
* Bugfix:  z/OSMF static definition for AT-TLS (#4327) ([ca8a9ad](https://github.com/zowe/api-layer/commit/ca8a9ad)), closes [#4327](https://github.com/zowe/api-layer/issues/4327)
* Bugfix:  Custom Disk Health Configuration to work properly on z/OS (#4269) ([808ec13](https://github.com/zowe/api-layer/commit/808ec13)), closes [#4269](https://github.com/zowe/api-layer/issues/4268)
* Bugfix:  AT-TLS mode without reading keystore (#4271) ([67a845b](https://github.com/zowe/api-layer/commit/67a845b)), closes [#4271](https://github.com/zowe/api-layer/issues/4271)
* Bugfix:  WebClient used in API Catalog does not follow redirects (#4278) ([b409870](https://github.com/zowe/api-layer/commit/b409870)), closes [#4278](https://github.com/zowe/api-layer/issues/4278)
* Bugfix:  Websocket frame size configuration (#4277) ([e3754cb](https://github.com/zowe/api-layer/commit/e3754cb)), closes [#4277](https://github.com/zowe/api-layer/issues/4277)
* Bugfix:  AT-TLS filter in modulith mode and Ltpa2 token  (#4285) ([ce2acdc](https://github.com/zowe/api-layer/commit/ce2acdc)), closes [#4285](https://github.com/zowe/api-layer/issues/4285)
* Bugfix:  Increase stomp tests connection timeout for miniplex (#4296) ([802c50b](https://github.com/zowe/api-layer/commit/802c50b)), closes [#4296](https://github.com/zowe/api-layer/issues/4296)
* Bugfix:  Start caching service with disabled cert verification  (#4299) ([77f1092](https://github.com/zowe/api-layer/commit/77f1092)), closes [#4299](https://github.com/zowe/api-layer/issues/4299)
* Bugfix:  Cherry-pick apiml.gateway.servicesToDisableRetry to modulith (#4307) ([7a5dae4](https://github.com/zowe/api-layer/commit/7a5dae4)), closes [#4307](https://github.com/zowe/api-layer/issues/4307)
* Bugfix:  API ML services log cleanup (#4284) ([c30ad60](https://github.com/zowe/api-layer/commit/c30ad60)), closes [#4284](https://github.com/zowe/api-layer/issues/4284)
* Bugfix:  Update modulith version of z/OSMF static definition (#4333) ([ae110f4](https://github.com/zowe/api-layer/commit/ae110f4)), closes [#4333](https://github.com/zowe/api-layer/issues/4333)
* Bugfix:  Avoid duplicate startup message (#4339) ([b4ef830](https://github.com/zowe/api-layer/commit/b4ef830)), closes [#4339](https://github.com/zowe/api-layer/issues/4339)
* Bugfix:  Keep all gateways registered (#4345) ([5a87991](https://github.com/zowe/api-layer/commit/5a87991)), closes [#4345](https://github.com/zowe/api-layer/issues/4345)
* Bugfix:  Fix of Tomcat customizers to be supported also by reactive framework (#4336) ([3bff245](https://github.com/zowe/api-layer/commit/3bff245)), closes [#4336](https://github.com/zowe/api-layer/issues/4336)
* Bugfix:  Requirement of client certificate on ZAAS call when AT-TLS is used & add AT-TLS support to DC (#4347) ([47525ee](https://github.com/zowe/api-layer/commit/47525ee)), closes [#4347](https://github.com/zowe/api-layer/issues/4347)

## `APIML 3.3.7 / Zowe 3.3.0 (2025-09-09)`

* Feature:  New configuration property **`apiml.security.forwardHeader.trustedProxies`** added to specify the regular expression pattern used to identify trusted proxies from which `X-Forwarded-*` headers are accepted and forwarded. Mitigates CVE-2025-41235. (#4171) ([ff8c81d](https://github.com/zowe/api-layer/commit/ff8c81d)), closes [#4171](https://github.com/zowe/api-layer/pull/4171)
* Feature:  Support independent response time route setting (#3981) ([aba1b0f](https://github.com/zowe/api-layer/commit/aba1b0f)), closes [#3981](https://github.com/zowe/api-layer/issues/3981)
* Feature:  Apiml Spring-Modulith based module with ZAAS service (#4108) ([738915e](https://github.com/zowe/api-layer/commit/738915e)), closes [#4108](https://github.com/zowe/api-layer/issues/4108)
* Feature:  Add check of certificate signing algorithm in Certificate Analyzer tool (#4121) ([39274e7](https://github.com/zowe/api-layer/commit/39274e7)), closes [#4121](https://github.com/zowe/api-layer/issues/4121)
* Feature:  Apiml Spring-Modulith based module with Gateway and Discovery services (#4051) ([47c3e60](https://github.com/zowe/api-layer/commit/47c3e60)), closes [#4051](https://github.com/zowe/api-layer/issues/4051)
* Feature:  Certificate validation improvements (#4017) ([b45747f](https://github.com/zowe/api-layer/commit/b45747f)), closes [#4017](https://github.com/zowe/api-layer/issues/4017)
* Feature:  Onboarding Python Enabler (#4068) ([3f966f3](https://github.com/zowe/api-layer/commit/3f966f3)), closes [#4068](https://github.com/zowe/api-layer/issues/4068)
* Feature:  Eureka client connection timeout (#4045) ([0e3c116](https://github.com/zowe/api-layer/commit/0e3c116)), closes [#4045](https://github.com/zowe/api-layer/issues/4045)
* Feature:  Disable retry for configured services (#4265) ([1fbde4c](https://github.com/zowe/api-layer/commit/1fbde4c)), closes [#4265](https://github.com/zowe/api-layer/issues/4245)


* Bugfix:  Gateway returns empty auth keys from z/OSMF when **`apiml.security.auth.zosmf.jwtAutoconfiguration`** is set to **`jwt`**. (#4108) ([738915e](https://github.com/zowe/api-layer/commit/738915e)), closes [#4092](https://github.com/zowe/api-layer/issues/4092)
* Bugfix:  Update start.sh settings for caching service (#4226) ([328a4c6](https://github.com/zowe/api-layer/commit/328a4c6)), closes [#4226](https://github.com/zowe/api-layer/issues/4226)
* Bugfix:  API ML startup message in modulith mode (#4216) ([fbd3356](https://github.com/zowe/api-layer/commit/fbd3356)), closes [#4216](https://github.com/zowe/api-layer/issues/4216)
* Bugfix:  Fix SAF auth check in non-modulith (#4212) ([b2ddf07](https://github.com/zowe/api-layer/commit/b2ddf07)), closes [#4212](https://github.com/zowe/api-layer/issues/4212)
* Bugfix:  Unresponsive eureka (#4223) ([4e28a83](https://github.com/zowe/api-layer/commit/4e28a83)), closes [#4223](https://github.com/zowe/api-layer/issues/4223)
* Bugfix:  Modulith mode does not distribute logout (#4191) ([82b96f5](https://github.com/zowe/api-layer/commit/82b96f5)), closes [#4191](https://github.com/zowe/api-layer/issues/4191)
* Bugfix:  Disable infinispan diagnostics by default (#4157) ([d1b6972](https://github.com/zowe/api-layer/commit/d1b6972)), closes [#4157](https://github.com/zowe/api-layer/issues/4157)
* Bugfix:  Fix obtaining public keys if there is unsupported type of key (#4154) ([a7d3700](https://github.com/zowe/api-layer/commit/a7d3700)), closes [#4154](https://github.com/zowe/api-layer/issues/4154)
* Bugfix:  Generate git properties file before release build  (#4173) ([2ce6e5b](https://github.com/zowe/api-layer/commit/2ce6e5b)), closes [#4173](https://github.com/zowe/api-layer/issues/4173)
* Bugfix:  Release build without cache  (#4179) ([5898329](https://github.com/zowe/api-layer/commit/5898329)), closes [#4179](https://github.com/zowe/api-layer/issues/4179)
* Bugfix:  Remove duplicate log messages (#4147) ([d57f9c0](https://github.com/zowe/api-layer/commit/d57f9c0)), closes [#4147](https://github.com/zowe/api-layer/issues/4147)
* Bugfix:  Fix detection of connection issue (#4142) ([e33d27a](https://github.com/zowe/api-layer/commit/e33d27a)), closes [#4142](https://github.com/zowe/api-layer/issues/4142)
* Bugfix:  Set memory limit for javap (#4141) ([fcb021f](https://github.com/zowe/api-layer/commit/fcb021f)), closes [#4141](https://github.com/zowe/api-layer/issues/4141)
* Bugfix:  Config change for Gateway Endlessly Spamming Issue (#4095) ([08bd675](https://github.com/zowe/api-layer/commit/08bd675)), closes [#4095](https://github.com/zowe/api-layer/issues/4095)
* Bugfix:  Adding HSTS header when AT-TLS enabled V3 (#4052) ([143d73f](https://github.com/zowe/api-layer/commit/143d73f)), closes [#4052](https://github.com/zowe/api-layer/issues/4052)
* Bugfix:  Non-strict hostname verification in Jetty client for WebSockets (#4073) ([a4768e2](https://github.com/zowe/api-layer/commit/a4768e2)), closes [#4073](https://github.com/zowe/api-layer/issues/4073)
* Bugfix:  Fix SSO issue in the API Catalog (#4070) ([fb52fa6](https://github.com/zowe/api-layer/commit/fb52fa6)), closes [#4070](https://github.com/zowe/api-layer/issues/4070)

## `APIML 3.2.7 / Zowe 3.2.0 (2025-05-09)`

* Feature:  v3 with Java 21 (#4028) ([59ea8ee](https://github.com/zowe/api-layer/commit/59ea8ee)), closes [#4028](https://github.com/zowe/api-layer/issues/4028)


* Bugfix:  Disable hostname verification with nonStrict (#4069) ([9046e99](https://github.com/zowe/api-layer/commit/9046e99)), closes [#4069](https://github.com/zowe/api-layer/issues/4069)
* Bugfix:  Empty username does not cause NPE during PassTicket generation (#4054) ([588d030](https://github.com/zowe/api-layer/commit/588d030)), closes [#4054](https://github.com/zowe/api-layer/issues/4054)
* Bugfix:  jacoco in jib supports Java 21 (#4060) ([92ec601](https://github.com/zowe/api-layer/commit/92ec601)), closes [#4060](https://github.com/zowe/api-layer/issues/4060)
* Bugfix:  Change error code SERVICE_UNAVAILABLE to INTERNAL_SERVER_ERROR when PassTicket generation fails ([6ab6cc3](https://github.com/zowe/api-layer/commit/6ab6cc3)), closes [#4047](https://github.com/zowe/api-layer/issues/4047)
* Bugfix:  Allow double slash in url (#4030) ([6760eed](https://github.com/zowe/api-layer/commit/6760eed)), closes [#4030](https://github.com/zowe/api-layer/issues/4030)
* Bugfix:  Fix choosing correct client certificate for outbound communication from the Gateway (#4033) ([e38d3e1](https://github.com/zowe/api-layer/commit/e38d3e1)), closes [#4033](https://github.com/zowe/api-layer/issues/4033)
* Bugfix:  PAT validation log messages (#4036) ([d0f5645](https://github.com/zowe/api-layer/commit/d0f5645)), closes [#4036](https://github.com/zowe/api-layer/issues/4036)
* Bugfix:  File log appender for debug profile (#4020) ([d176bfd](https://github.com/zowe/api-layer/commit/d176bfd)), closes [#4020](https://github.com/zowe/api-layer/issues/4020)
* Bugfix:  Improve WebSocket message (#4019) ([662b7b2](https://github.com/zowe/api-layer/commit/662b7b2)), closes [#4019](https://github.com/zowe/api-layer/issues/4019)
* Bugfix:  Update ciphers list (#4025) ([1db03b2](https://github.com/zowe/api-layer/commit/1db03b2)), closes [#4025](https://github.com/zowe/api-layer/issues/4025)
* Bugfix:  Allow special characters in url (#4008) ([1a9c4ad](https://github.com/zowe/api-layer/commit/1a9c4ad)), closes [#4008](https://github.com/zowe/api-layer/issues/4008)
* Bugfix:  Add Authentication header for routed requests (#4000) ([a018591](https://github.com/zowe/api-layer/commit/a018591)), closes [#4000](https://github.com/zowe/api-layer/issues/4000)
* Bugfix:  Support Authorization header in deterministic routing (#3998) ([b630e62](https://github.com/zowe/api-layer/commit/b630e62)), closes [#3998](https://github.com/zowe/api-layer/issues/3998)
* Bugfix:  Workaround for API Catalog redirect behavior in desktop (#4007) ([ed86e0f](https://github.com/zowe/api-layer/commit/ed86e0f)), closes [#4007](https://github.com/zowe/api-layer/issues/4007)
* Bugfix:  Add newPassword to the Swagger (#3999) ([2b60a62](https://github.com/zowe/api-layer/commit/2b60a62)), closes [#3999](https://github.com/zowe/api-layer/issues/3999)
* Bugfix:  TLS minimum setting (#3993) ([540658e](https://github.com/zowe/api-layer/commit/540658e)), closes [#3993](https://github.com/zowe/api-layer/issues/3993)
* Bugfix:  Update React Router  (#3977) ([417356d](https://github.com/zowe/api-layer/commit/417356d)), closes [#3977](https://github.com/zowe/api-layer/issues/3977)
* Bugfix:  Replace default Spring x.509 Authentication in ZAAS (#3971) ([6290b1f](https://github.com/zowe/api-layer/commit/6290b1f)), closes [#3971](https://github.com/zowe/api-layer/issues/3971)
* Bugfix:  Use HA instance ID in path to Infinispan storage location (v3) (#3960) ([3627cc9](https://github.com/zowe/api-layer/commit/3627cc9)), closes [#3960](https://github.com/zowe/api-layer/issues/3960)

## `APIML 3.1.5 / Zowe 3.1.0 (2025-02-03)`

* Feature:  Override external URL for additional registration (#3935) ([d5dd912](https://github.com/zowe/api-layer/commit/d5dd912)), closes [#3935](https://github.com/zowe/api-layer/issues/3935)
* Feature:  Support OIDC token to authenticate in API Catalog (#3925) ([a4ead1d](https://github.com/zowe/api-layer/commit/a4ead1d)), closes [#3925](https://github.com/zowe/api-layer/issues/3925)
* Feature:  Allows to obtain certificates from multiple sources (#3914) ([2e028cb](https://github.com/zowe/api-layer/commit/2e028cb)), closes [#3914](https://github.com/zowe/api-layer/issues/3914)
* Feature:  Rate limit per service (#3903) ([cad63cb](https://github.com/zowe/api-layer/commit/cad63cb)), closes [#3903](https://github.com/zowe/api-layer/issues/3903)
* Feature:  Add validate oidc token call to zaas client (#3897) ([3f0ac10](https://github.com/zowe/api-layer/commit/3f0ac10)), closes [#3897](https://github.com/zowe/api-layer/issues/3897)
* Feature:  Limit API usage (#3868) ([bdbd3cb](https://github.com/zowe/api-layer/commit/bdbd3cb)), closes [#3868](https://github.com/zowe/api-layer/issues/3868)
* Feature:  Java sample to authenticate with client certificate (#3862) ([992deb3](https://github.com/zowe/api-layer/commit/992deb3)), closes [#3862](https://github.com/zowe/api-layer/issues/3862)
* Feature:  Support client AT-TLS setting (#3828) ([75cf96b](https://github.com/zowe/api-layer/commit/75cf96b)), closes [#3828](https://github.com/zowe/api-layer/issues/3828)


* Bugfix:  Make "native" the default SAF authorization provider (#3937) ([f4aafe6](https://github.com/zowe/api-layer/commit/f4aafe6)), closes [#3937](https://github.com/zowe/api-layer/issues/3937)
* Bugfix:  z/OSMF static definition conversion (#3938) ([d998b5a](https://github.com/zowe/api-layer/commit/d998b5a)), closes [#3938](https://github.com/zowe/api-layer/issues/3938)
* Bugfix:  Do not leak 'exampleSetFlag' in api doc (v3.x.x) (#3933) ([ee31cd9](https://github.com/zowe/api-layer/commit/ee31cd9)), closes [#3933](https://github.com/zowe/api-layer/issues/3933)
* Bugfix:  Improve error handling in case of failure when retrieving API doc (#3932) ([3fb0d59](https://github.com/zowe/api-layer/commit/3fb0d59)), closes [#3932](https://github.com/zowe/api-layer/issues/3932)
* Bugfix:  Remove the word 'central' from the log messages (#3929) ([1ce5918](https://github.com/zowe/api-layer/commit/1ce5918)), closes [#3929](https://github.com/zowe/api-layer/issues/3929)
* Bugfix:  Fix services endpoint to show correct list of onboarded services (#3919) ([3d20320](https://github.com/zowe/api-layer/commit/3d20320)), closes [#3919](https://github.com/zowe/api-layer/issues/3919)
* Bugfix:  Auto conversion during z/OSMF static definition creation (#3930) ([1106cb9](https://github.com/zowe/api-layer/commit/1106cb9)), closes [#3930](https://github.com/zowe/api-layer/issues/3930)
* Bugfix:  Improve untrusted certificate message when certificate is not forwarded (#3927) ([25ae2ed](https://github.com/zowe/api-layer/commit/25ae2ed)), closes [#3321](https://github.com/zowe/api-layer/issues/3321)
* Bugfix:  Correct apiBasePath & server URL for primary and additional Gateways (#3922) ([aa50350](https://github.com/zowe/api-layer/commit/aa50350)), closes [#3922](https://github.com/zowe/api-layer/issues/3922)
* Bugfix:  Enable infinispan debug logs messages with caching service in debug mode (#3925) ([6c6306a](https://github.com/zowe/api-layer/commit/6c6306a)), closes [#3905](https://github.com/zowe/api-layer/issues/3905)
* Bugfix:  Specify content type when validating OIDC (#3902) ([ae65470](https://github.com/zowe/api-layer/commit/ae65470)), closes [#3902](https://github.com/zowe/api-layer/issues/3902)
* Bugfix:  Fix handling unavailable services (#3879) ([d285a33](https://github.com/zowe/api-layer/commit/d285a33)), closes [#3879](https://github.com/zowe/api-layer/issues/3879)
* Bugfix:  Semantic of onboarded Gateways in the multitenancy deployment (#3884) ([a94029b](https://github.com/zowe/api-layer/commit/a94029b)), closes [#3884](https://github.com/zowe/api-layer/issues/3884)
* Bugfix:  Upgrade spring boot with HTTP headers workaround (#3882) ([8054063](https://github.com/zowe/api-layer/commit/8054063)), closes [#3882](https://github.com/zowe/api-layer/issues/3882)
* Bugfix:  Handle exceptions that could arise in the passticket authentication schema (#3871) ([defe1dc](https://github.com/zowe/api-layer/commit/defe1dc)), closes [#3871](https://github.com/zowe/api-layer/issues/3871)
* Bugfix:  Use default JDK DNS resolver (#3877) ([bf1f2ed](https://github.com/zowe/api-layer/commit/bf1f2ed)), closes [#3877](https://github.com/zowe/api-layer/issues/3877)
* Bugfix:  Trailing quotes in z/OSMF static definition not having matching initial ones (#3875) ([adefa8a](https://github.com/zowe/api-layer/commit/adefa8a)), closes [#3875](https://github.com/zowe/api-layer/issues/3875)
* Bugfix:  Restore handling mode of x-forwarded-prefix as it is used in v2 (#3874) ([a18df27](https://github.com/zowe/api-layer/commit/a18df27)), closes [#3874](https://github.com/zowe/api-layer/issues/3874)
* Bugfix:  Do not fail when headers cannot be modified (#3845) ([084eb6d](https://github.com/zowe/api-layer/commit/084eb6d)), closes [#3845](https://github.com/zowe/api-layer/issues/3845)
* Bugfix:  Fix error message in case of TLS error (#3864) ([945fc9c](https://github.com/zowe/api-layer/commit/945fc9c)), closes [#3864](https://github.com/zowe/api-layer/issues/3864)
* Bugfix:  Update Gateway schema with OIDC config parameters (#3867) ([19ece5e](https://github.com/zowe/api-layer/commit/19ece5e)), closes [#3867](https://github.com/zowe/api-layer/issues/3867)
* Bugfix:  Respect SSL strictness in enabler (#3813) ([bc55168](https://github.com/zowe/api-layer/commit/bc55168)), closes [#3813](https://github.com/zowe/api-layer/issues/3813)
* Bugfix:  Configure SSL context for webclient (#3811) ([476c69b](https://github.com/zowe/api-layer/commit/476c69b)), closes [#3811](https://github.com/zowe/api-layer/issues/3811)
* Bugfix:  Minor fixes in logs (#3806) ([5abc91e](https://github.com/zowe/api-layer/commit/5abc91e)), closes [#3806](https://github.com/zowe/api-layer/issues/3806)
* Bugfix:  Change refill strategy for API rate limiting (#3949) ([32793d87](https://github.com/zowe/api-layer/commit/32793d87)), closes [#3949](https://github.com/zowe/api-layer/issues/3949)
* Bugfix:  Fix LogBack configuration (#3962) ([56edec3](https://github.com/zowe/api-layer/commit/56edec3)), closes [#3962](https://github.com/zowe/api-layer/issues/3962)
* Bugfix:  Fix order of Gateway filter to avoid random malfunction of routing (#3966) ([4751f53](https://github.com/zowe/api-layer/commit/4751f53)), closes [#3966](https://github.com/zowe/api-layer/issues/3966)

## `APIML 3.0.36 / Zowe 3.0.0 (2024-10-01)`


__Breaking changes in API ML__

| Change in Zowe V3                                                                                                             | Required action
|-------------------------------------------------------------------------------------------------------------------------------| --
| Authentication endpoints no longer support the route /api/v1/gateway. Only /gateway/api/v1 is now supported.                  | If you use the endpoints directly, change the URLs to start with /gateway/api/v1. If you use ZAAS client to integrate with API Mediation Layer, no action is required as the change is handled in the ZAAS client code.
| Spring Enabler has been updated to Spring Boot 3 and Spring 6. Spring Boot 2 and Spring 5 versions are no longer be supported | Upgrade extending services based on the Spring Enabler to Spring Boot 3 and Spring 6.
| Datasets API has been archived                                                                                                | This service was disabled by default in Version 2. If you enable the service via components.data-sets.enabled: true and use the APIs documented in Data sets Swagger, it is necessary to move to the usage of the similar z/OSMF endpoints.
| Jobs API will be archived                                                                                                     | The service was disabled by default in Version 2. If you enable the service via components.jobs.enabled: true and use the APIs documented in Jobs Swagger, it is necessary to move to the usage of the similar z/OSMF endpoints.
| Metrics service has been archived                                                                                             | The service was in Technical Preview. Currently there is no replacement. In V3, the Open Telemetry standard will be implemented, which will serve as a replacement.
| IMS API has been archived                                                                                                     | The service was not fully supported. If you were using the API, please reach out to the IBM team for follow-up steps.
| Java 17 is required to run the API Mediation Layer                                                                            | For V3, it is necessary to update z/OS to version 2.5 or later as this brings support of Java 17. It is necessary to install Java 17 and provide the path to Java 17 to Zowe Java configuration.
| z/OSMF in version V2R5 with APAR PH12143 applied                                                                              | If you are running a version of z/OS before 3.1, validate that the PH12143 APAR was applied to the z/OSMF installation used by Zowe. The Zowe YAML parameter components.gateway.apiml.security.auth.zosmf.jwtAutoconfiguration for the gateway component has changed. The value auto is no longer allowed. Choose either the default jwt or ltpa depending on if your z/OSMF is set up for JWT use as recommended. See example-zowe.yaml for new component values.
| Configuration of keyrings now requires transformation from safkeyring://// to safkeyring://                                   | If your Zowe configuration contains safkeyring:////, change this part to safkeyring://.
| Support access to z/OSMF only through /ibmzosmf route. V3 will not support access through the /zosmf route                    | If you use z/OSMF via {apimlUrl}/zosmf/{zosmfEndpoint} you need to move to {apimlUrl}/ibmzosmf/{zosmfEndpoint}.
| Error code change for nonexistent services | Nonexistent service returns 404 with error code ZWEAO404E
| Service ids with underscore in service id won't be routed | Replace underscor with another character like - or remove it altogether from the service id |

__New features and enhancements in API ML__

The current API Gateway contains the Authentication and Authorization Service. This service will be separated as a standalone service. The Authentication and Authorization Service is the only API ML service that directly requires z/OS.

__Changelog__

* Feature:  Use networking standard config (improved) (#3765) ([aef67a3](https://github.com/zowe/api-layer/commit/aef67a3)), closes [#3765](https://github.com/zowe/api-layer/issues/3765)
* Feature:  GraphiQL Playground (#3660) ([9e23fba](https://github.com/zowe/api-layer/commit/9e23fba)), closes [#3660](https://github.com/zowe/api-layer/issues/3660)
* Feature:  Websocket connection configuration (#3700) ([eb98b13](https://github.com/zowe/api-layer/commit/eb98b13)), closes [#3700](https://github.com/zowe/api-layer/issues/3700)
* Feature:  Disable routing to Discovery and ZAAS from Gateway (#3688) ([1139243](https://github.com/zowe/api-layer/commit/1139243)), closes [#3294](https://github.com/zowe/api-layer/issues/3294)
* Feature:  Add deterministic routing and sticky session load balancing (#3658) ([0f62119](https://github.com/zowe/api-layer/commit/0f62119)), closes [#3658](https://github.com/zowe/api-layer/issues/3658)
* Feature:  Create ZAAS service, use Cloud Gateway as Gateway (#3568) ([4953604](https://github.com/zowe/api-layer/commit/4953604)), closes [#3568](https://github.com/zowe/api-layer/issues/3568) [#3567](https://github.com/zowe/api-layer/issues/3567) [#3571](https://github.com/zowe/api-layer/issues/3571) [#3572](https://github.com/zowe/api-layer/issues/3572)
* Feature:  Catalog version in footer for Login, Dasboard and Detail pages (#3554) ([fd75d1b](https://github.com/zowe/api-layer/commit/fd75d1b)), closes [#3554](https://github.com/zowe/api-layer/issues/3554)
* Feature:  Cloud Gateway support of AT-TLS (#3545) ([e9c9da6](https://github.com/zowe/api-layer/commit/e9c9da6)), closes [#3545](https://github.com/zowe/api-layer/issues/3545)
* Feature:  Add OIDC login flow schema and enable allowedUsers customization in zowe.yaml (#3533) ([43a7c57](https://github.com/zowe/api-layer/commit/43a7c57)), closes [#3533](https://github.com/zowe/api-layer/issues/3533)
* Feature:  OIDC authentication flow (#3510) ([0275eff](https://github.com/zowe/api-layer/commit/0275eff)), closes [#3510](https://github.com/zowe/api-layer/issues/3510)


* Bugfix:  Fix Discovery Eureka response if the service is not registred to allow to reconnect by Enabler (#3795) ([9f58010](https://github.com/zowe/api-layer/commit/9f58010)), closes [#3795](https://github.com/zowe/api-layer/issues/3795)
* Bugfix:  Move security configuration back to gateway section (#3775) ([2513ff1](https://github.com/zowe/api-layer/commit/2513ff1)), closes [#3775](https://github.com/zowe/api-layer/issues/3775)
* Bugfix:  Gateway ends with internal server error if cookies are invalid (#3767) ([eeaee5c](https://github.com/zowe/api-layer/commit/eeaee5c)), closes [#3767](https://github.com/zowe/api-layer/issues/3767)
* Bugfix:  Do not resolve hostname when not required  (#3751) ([39e75b1](https://github.com/zowe/api-layer/commit/39e75b1)), closes [#3751](https://github.com/zowe/api-layer/issues/3751)
* Bugfix:  ClosableHttpClient.execute() resource leak on API catalog (#3722) ([a330907](https://github.com/zowe/api-layer/commit/a330907)), closes [#3722](https://github.com/zowe/api-layer/issues/3722)
* Bugfix:  The API ML prefix for registry configuration (#3746) ([f972d0c](https://github.com/zowe/api-layer/commit/f972d0c)), closes [#3746](https://github.com/zowe/api-layer/issues/3746)
* Bugfix:  ZAAS reads configuration from Gateway as default, possible to override with local configuration (#3744) ([fc7ae4e](https://github.com/zowe/api-layer/commit/fc7ae4e)), closes [#3744](https://github.com/zowe/api-layer/issues/3744)
* Bugfix:  Remove "AUTO" from JWT configuration and clean up outdated APARs from mock service (#3717) ([a81abe8](https://github.com/zowe/api-layer/commit/a81abe8)), closes [#3717](https://github.com/zowe/api-layer/issues/3717)
* Bugfix:  Update default javax.net.ssl log levels (#3716) ([f46561c](https://github.com/zowe/api-layer/commit/f46561c)), closes [#3716](https://github.com/zowe/api-layer/issues/3716)
* Bugfix:  Use Zowe provided java location if available (#3714) ([fb2863c](https://github.com/zowe/api-layer/commit/fb2863c)), closes [#3714](https://github.com/zowe/api-layer/issues/3714)
* Bugfix:  Stacktrace on unreachable swagger and remove handling for deprecated method (#3699) ([3606dd6](https://github.com/zowe/api-layer/commit/3606dd6)), closes [#3699](https://github.com/zowe/api-layer/issues/3699)
* Bugfix:  Protect health endpoint with authentication as default (#3676) ([806de5c](https://github.com/zowe/api-layer/commit/806de5c)), closes [#3676](https://github.com/zowe/api-layer/issues/3676)
* Bugfix:  Pretty path URL in Gateway Swagger documentation in the API catalog (#3679) ([a88ace6](https://github.com/zowe/api-layer/commit/a88ace6)), closes [#3679](https://github.com/zowe/api-layer/issues/3679)
* Bugfix:  Fix Swagger API documentation for Gateway (#3678) ([abbd08f](https://github.com/zowe/api-layer/commit/abbd08f)), closes [#3678](https://github.com/zowe/api-layer/issues/3678)
* Bugfix:  Support customized code snippets in case of endpoint with query params (#3666) ([7c5c067](https://github.com/zowe/api-layer/commit/7c5c067)), closes [#3666](https://github.com/zowe/api-layer/issues/3666)
* Bugfix:  Tweak gateway status page to have consistent casing (#3560) ([7d55cd9](https://github.com/zowe/api-layer/commit/7d55cd9)), closes [#3560](https://github.com/zowe/api-layer/issues/3560)
* Bugfix:  Independent scanning and loading of extension's classes (#3548) ([8d2d3bb](https://github.com/zowe/api-layer/commit/8d2d3bb)), closes [#3548](https://github.com/zowe/api-layer/issues/3548)
* Bugfix:  Fix SSL Context switching (#3531) ([e7575f6](https://github.com/zowe/api-layer/commit/e7575f6)), closes [#3531](https://github.com/zowe/api-layer/issues/3531)
* Bugfix:  Fix z/OSMF URL (#3478) ([567c261](https://github.com/zowe/api-layer/commit/567c261)), closes [#3478](https://github.com/zowe/api-layer/issues/3478)
* Bugfix:  Updating of SSL configuration in the Tomcat (#3403) ([ba86c0e](https://github.com/zowe/api-layer/commit/ba86c0e)), closes [#3403](https://github.com/zowe/api-layer/issues/3403)
* Bugfix:  Keyring init z/OS (#3314) ([0a97850](https://github.com/zowe/api-layer/commit/0a97850)), closes [#3314](https://github.com/zowe/api-layer/issues/3314)
* Bugfix:  Using `ibmzosmf` as service ID (#3302) ([305dea3](https://github.com/zowe/api-layer/commit/305dea3)), closes [#3302](https://github.com/zowe/api-layer/issues/3302)
* Bugfix:  Update z/OSMF service ID (#3296) ([037391a](https://github.com/zowe/api-layer/commit/037391a)), closes [#3296](https://github.com/zowe/api-layer/issues/3296)
* Bugfix:  Update serviceId in the Gateway starting script (#3255) ([4acb107](https://github.com/zowe/api-layer/commit/4acb107)), closes [#2889](https://github.com/zowe/api-layer/issues/2889)
* Bugfix:  Fix truststore for websockets in Spring Cloud Gateway (#3248) ([96c4cc8](https://github.com/zowe/api-layer/commit/96c4cc8)), closes [#3248](https://github.com/zowe/api-layer/issues/3248)
* Bugfix:  Fixing static definition of z/OSMF in discovery package (#3251) ([4c3ccb2](https://github.com/zowe/api-layer/commit/4c3ccb2)), closes [#2889](https://github.com/zowe/api-layer/issues/2889)


## Previous versions

To show changelog of older versions follow on one these links:
 - [v2.x.x](https://github.com/zowe/api-layer/blob/v2.x.x/CHANGELOG.md)
 - [v1.x.x](https://github.com/zowe/api-layer/blob/v1.x.x/CHANGELOG.md)
