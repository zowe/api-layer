# Unified API Mediation Layer UI — implementation handoff

**Target** · Zowe API ML in one JVM, one React application, one public entry point

**Baseline** · 22 December 2026, repository revision `075b398e7`

**Status** · Implementation brief. The [interactive prototype](https://github.com/zowe/api-layer/blob/reboot/api-catalog-refresh/docs/design/api-ml.html) is a design reference. Production migration remains to be done.

## Start here

> Implement the unified API ML UI described in this document in the existing repository. Start at the first unverified milestone. Continue through the release checks, preserving working functionality at each step. Use the decisions below to resolve routine questions. Report evidence for each completed milestone, remaining blockers and any deviations. Leave changes uncommitted unless explicitly asked to commit.

Read applicable repository instructions and inspect the current working tree before editing. Preserve unrelated work. If the branch has moved, recheck contracts and test names against the checkout. Work locally. Use isolated test fixtures for writes, authentication and request execution. Do not deploy, publish, commit, push or change a shared installation as part of this assignment.

**Success means** a user opens `/`, sees real system information before signing in, opens the Catalog, resumes a bookmarked service after authentication, explores and calls APIs, compares versions, uses GraphiQL and manages definitions with existing permissions. All of this runs from the packaged APIML application. Existing integrations continue to work. A static demo or a passing frontend build alone does not establish completion.

### Decision hierarchy

1. Preserve the single-JVM deployment, public/private boundary, existing service contracts, registered API behavior, accessibility and old links. Distinguish deliberate UX changes from regressions.
2. Follow the design and architecture decisions below. Where the prototype simplifies production behavior, use the existing controllers, real payloads, integrations and behavioral tests as the authority.
3. Items marked **default** are implementation choices supplied to keep work moving. Adapt them to equivalent existing mechanisms when the checkout warrants it. Record the reason and test evidence. Ask for a decision only when a consequential product or compatibility conflict cannot be resolved from these sources. Continue independent work.

## 1. Decisions and boundaries

| Decision | Consequence |
| --- | --- |
| API ML owns the UI | Evolve [api-catalog-ui/frontend](../../api-catalog-ui/frontend) in place. Keep existing module names, packaging, branding hooks and service IDs. The Catalog is a feature of API ML. |
| One React shell | Replace the APIML Thymeleaf homepage with a public React overview. Serve the same built index at the root and legacy UI entry. Keep a small static startup fallback and React error boundaries. |
| Simpler state management | React, incremental TypeScript, React Router hash routes, TanStack Query for server data, a small session context and local form state. Retire the application's Redux infrastructure incrementally. |
| Reuse mature integrations | Keep Swagger UI, GraphiQL, YAML handling, existing authentication mechanisms, API-specific extensions and backend comparison. Lazy-load heavy tools. |
| Preserve existing capability | Implement all supported flows. Redesign presentation and navigation. Avoid unrelated framework upgrades, wholesale backend rewrites or an additional state store. |

The old standalone Gateway deployment selector is **out of scope**. Multiple registered gateways, prefixed routes, several APIML instances in discovery, and embedded clients still matter. Do not delete the separate Gateway module or its resources just because the target runs in one JVM. Inspect actual packaging and references first.

Open [api-ml.html](https://github.com/zowe/api-layer/blob/reboot/api-catalog-refresh/docs/design/api-ml.html) with the adjacent [styles](https://github.com/zowe/api-layer/blob/reboot/api-catalog-refresh/docs/design/preview.css), [shell](https://github.com/zowe/api-layer/blob/reboot/api-catalog-refresh/docs/design/preview.js), [API explorer](https://github.com/zowe/api-layer/blob/reboot/api-catalog-refresh/docs/design/explore.js), [wizard](https://github.com/zowe/api-layer/blob/reboot/api-catalog-refresh/docs/design/onboard.js) and local libraries. Explore **Preview settings**, API Gateway, GraphQL Explorer and Manage APIs. Treat these as interaction examples. Keep demo accounts, local session flags, mock endpoints, timers, role switches, automatic fixes, sample schemas and preview libraries out of the shipped application. Never copy the prototype's script or HTML injection patterns into React.

## 2. Delivery sequence

Proceed in order. Run focused tests after each change. Keep milestones small enough to resume without repeating work.

| Milestone | Work and exit check |
| --- | --- |
| 0 · Baseline | Record revision, local changes, tool versions and existing failures. Run relevant Jest and Java tests. Capture existing Cypress flows and screenshots where the test stack is available. Map tests to the acceptance matrix below. |
| 1 · Foundation | Add TypeScript support for new and touched code, type checking, typed API client, query provider, route helpers and shared design tokens. Keep legacy providers temporarily. Prove an existing authenticated route still works. |
| 2 · Entry and session | Add the overview data contract, shared index, root and legacy routing, login, OIDC return handling, session restoration and fallback. Prove both entry points work in a packaged build and anonymous users see no protected data. |
| 3 · Catalog | Migrate the service list, filters, polling, status states, sidebar, selection and details. Test direct navigation, Back, transient failures and switching services during requests. |
| 4 · Developer tools | Migrate Swagger, version switching, comparison and GraphiQL. Verify real request targets, snippets, errors and isolation of stale responses. |
| 5 · Administration | Complete each onboarding method and the refresh flow. Exercise import, output, authorization, conflicts, warnings and failure recovery. |
| 6 · Cutover | Remove superseded state infrastructure, template and unused dependencies. Run the full verification plan, document public links and local setup, and inspect the packaged application. |

During coexistence, each feature has **one** owner for its data. Switch its readers and writers together. Do not poll from both Redux and Query or maintain mirrored caches. Keep adapters narrow and remove them when their last consumer migrates. For interrupted work, record the last passing check, next change, changed paths and unresolved failures in the applicable local progress log. Keep local-only agent notes out of deliverables.

## 3. Serving the application

### One index and a public overview

- Today [ApimlHomepageController](../../apiml/src/main/java/org/zowe/apiml/controller/ApimlHomepageController.java) renders [home.html](../../apiml/src/main/resources/templates/home.html). Extract its data computation into a testable service. Retain the current discovery lookup by authentication service ID, provider-aware z/OSMF readiness, build number, unknown-version handling and optional Zowe version.
- **Default** · Serve the packaged SPA index at `GET /` with HTTP 200 and HTML content type, preserving the root URL. Use an explicit WebFlux resource mapping or resource response. Resolve the actual Catalog index through the application class loader. Check for duplicate index resources. Keep the existing public legacy index working. Never install a catch-all that turns gateway routes, missing assets or API errors into HTML.
- **Default** · Add a read-only public `GET /apicatalog/api/v1/overview` JSON endpoint after verifying the route is free. Reuse an equivalent existing endpoint if available. Return only information already public on the homepage. Use a typed DTO. Example with illustrative values:

```json
{
  "authenticationReady": true,
  "instanceCount": 2,
  "apiMl": { "version": "3.5.2", "build": "427" },
  "zowe": null
}
```

  Allow null for unavailable readings and missing build data. A successful empty discovery result is zero. A failed lookup is unknown. A failed overview request leaves the shell, recovery action and sign-in entry usable. Do not infer Catalog health from the old unconditional link. Separate static build data from changing readiness. Keep blocking discovery work off the WebFlux event loop. Avoid cached stale readiness. Show the observation time or offer refresh.
- Inspect [WebSecurityConfig](../../apiml/src/main/java/org/zowe/apiml/WebSecurityConfig.java), [ReactiveCatalogController](../../apiml/src/main/java/org/zowe/apiml/controller/ReactiveCatalogController.java) and [WebConfig](../../api-catalog-services/src/main/java/org/zowe/apiml/apicatalog/config/WebConfig.java). Grant only the required public read routes. Preserve authenticated API enforcement, security headers, framing policy, CSRF behavior and existing auth redirects. Verify both HTML entry points and actual JS, CSS, fonts, icons and lazy chunks without a session.
- Keep the Vite asset base `/apicatalog/ui/v1/` initially. Check [vite.config.js](../../api-catalog-ui/frontend/vite.config.js), index resource links, dev proxy, [URL resolution](../../api-catalog-ui/frontend/src/helpers/urls.jsx) and release build metadata. The development proxy currently covers paths outside the UI prefix. Make local root navigation serve the development shell while preserving backend proxying. Use the existing [Gradle UI build](../../api-catalog-ui/build.gradle) and [copyUi resource pipeline](../../api-catalog-services/build.gradle). Include changed entry/config/lock files in incremental task inputs. Revalidate HTML and cache fingerprinted assets.
- Provide accessible startup text, a no-JavaScript message and recovery link in the built index. Leave useful fallback content if the initial bundle fails. Isolate lazy route failures so broken docs cannot take down navigation. Remove the APIML home template only after its replacement passes tests. Check all consumers before removing Thymeleaf dependencies.

### URL contract

| URL | Behavior |
| --- | --- |
| `/` or `/#/` | Public Overview, usable regardless of session |
| `/#/login` | Authentication, or resume a validated session |
| `/#/catalog?q=cache&status=UP&sso=true` | Protected Catalog with shareable filters |
| `/#/service/{serviceId}` | Protected details. Optional `version` selects a real API key |
| `/#/service/{serviceId}/compare?from=…&to=…` | Protected comparison, ordered pair |
| `/#/onboarding` | Protected wizard. Keep draft values out of the URL |
| `/apicatalog/ui/v1`, trailing slash, or `index.html` | Preserve existing 308 chain and Catalog entry behavior. With no hash open the Catalog or login, not Overview |
| Legacy `#/dashboard`, `#/login`, `#/service/…` | Accept old fragments under existing entry points. Map dashboard to catalog and preserve deep links |

Hash fragments are client-side. Resolve aliases in the router. Test direct requests, refresh, browser Back/Forward, unknown routes, missing services, embedding and already authenticated visits. Use history replacement for aliases and search typing. Preserve filtered list state on return. Encode path segments and query values once, including API IDs containing spaces. Preserve supported external prefixes and gateway routing. Keep existing `/apicatalog/api/v1` redirects. Never redirect an arbitrary return URL supplied by a client.

## 4. Data ownership and integration contracts

Paths below are relative to [frontend](../../api-catalog-ui/frontend) unless indicated. Use [the Java API controllers](../../api-catalog-services/src/main/java/org/zowe/apiml/apicatalog/controllers/api) and current network fixtures to confirm payloads. The default Catalog base is `/apicatalog/api/v1`. Reuse configured base resolution for legacy deployments, root entry and local development.

| Owner | Contract and behavior |
| --- | --- |
| Session provider | Reuse `src/services/user.service.jsx` semantics. Credentialed POST `/auth/login`, POST `/auth/logout`, GET `/auth/query` via existing Catalog redirects. GET `/oidc/provider` may return 204. Use the existing Gateway authorization redirect. |
| Catalog query | GET `/containers` returns tiles containing services. Map 204 or an empty list to an empty state. Preserve tile metadata, descriptions, customization and grouping relationships when displaying rows. |
| Service query | GET `/services/{id}` returns service metadata and can include a serialized default document. Handle 404 distinctly and stop that poll. Preserve the list while detail loads. |
| Document query or Swagger loader | GET `/apidoc/{serviceId}` or `/apidoc/{serviceId}/{apiId}`. Use the default API/version mapping and actual selected key. One fetch owner per document. |
| Comparison query | GET `/apidoc/{serviceId}/{apiId1}/{apiId2}` returns HTML. Preserve DOMPurify sanitization from `ServiceVersionDiff`. Display actual results. Only show summary counts when supported by data. |
| Wizard permission | POST `/gateway/auth/check` with the current ZOWE, APIML.SERVICES, READ payload from `src/actions/wizard-fetch-actions.jsx`. A 204 enables direct static saving. Denial or unknown permissions leave copy available. Server authorization remains decisive. |
| Static mutations | POST `/static-api/generate` with raw YAML and `Service-Id` header. On 201 show success. On 409 require explicit confirmation before POST `/static-api/override`. Preserve inputs on errors. |
| Refresh mutation | POST `/static-api/refresh`. Parse the actual status, messages, warnings, errors and non-JSON failures. Invalidate affected queries after confirmed changes. No simulated file inventory, progress percentages or automatic repair. |

### State and lifecycle

- Replace [the current store](../../api-catalog-ui/frontend/src/index.jsx) and [nine reducers](../../api-catalog-ui/frontend/src/reducers/index.jsx) by responsibility. Query owns server responses and loading/error state. Router owns IDs, filters, version and comparison pair. Components own dialogs, focus and unsent inputs. Derive selected objects from fresh data. Use a wizard-scoped reducer or the existing React Hook Form dependency. Keep session context small.
- Scope query keys by resource, effective gateway, session generation and relevant IDs. Cancel requests through abort signals, ignore late results and isolate previous users' data. Stop protected queries during logout and before switching accounts. Clear private caches, old Catalog persistence and transient drafts without clearing unrelated origin storage. Preserve harmless preferences intentionally. Check whether any existing persisted workflow would regress on reload.
- Match [polling behavior](../../api-catalog-ui/frontend/src/epics/fetch-tiles.jsx) with explicit query options. Respect configured period, debounce, retry ceiling and linear delay. Prevent overlapping polls, stop on unmount or terminal errors and avoid duplicate background refetches. Production defaults currently use 30 seconds, 300 ms debounce, ten retries and 1000 ms scaling. Preserve the 401/403/500 stop rules and `ZWEAM104` exception where applicable. Test with fake timers. Distinguish expired Catalog sessions, permission denial and a 401 from a user's Try it out request.
- Keep session restoration server-verified. Preserve `auth_channel` cross-tab behavior, requery after sign-in, handle expiry once, and restore an internal destination after login or OIDC. Preserve password update, validation, suspended accounts, Caps Lock, pending and error states. Do not put credentials, tokens, YAML secrets or request bodies in URLs, persistent state, analytics, debug logs or test artifacts. Do not replay submitted requests or writes automatically.
- Use incremental TypeScript with strict checks for new modules. Wire TS/TSX through lint, Jest, Vite, Gradle and CI. The current lint script covers JS/JSX only. Add a `typecheck` script and enforce it in verification. Update the frontend lockfile. Remove obsolete Redux, persistence, RxJS, middleware, actions, containers and test helpers after checking all imports. Keep dependencies required internally by third-party widgets.

### Suggested frontend organization

Use the existing frontend package. **Default** · Keep application routing, providers and boundaries in `src/app`, transport and DTOs in `src/api`, and domain screens, hooks and tests under `src/features/{overview,auth,catalog,service,comparison,graphql,onboarding}`. Keep reusable presentational controls and tokens shared. Move files only when their feature migrates. Avoid churn in working modules.

Create a fresh query client per test. Use resource-specific keys such as `[sessionGeneration, gateway, "service", serviceId]` and `[sessionGeneration, gateway, "diff", serviceId, fromKey, toKey]`. Stream abort signals to the HTTP client. Keep raw credentials out of keys. Treat 204 as an explicit no-content response before parsing. Decode JSON, HTML and text according to each contract. Preserve message numbers and the existing user-facing error mapping. Keep retries, expiration handling and invalidation testable outside components.

## 5. Design and feature acceptance matrix

Use [the prototype](https://github.com/zowe/api-layer/blob/reboot/api-catalog-refresh/docs/design/api-ml.html) for layout and interaction intent. Keep the approved minimalist direction. Start with navy `#102f60`, primary blue `#155bc7`, page background `#f4f7fb`, white panels, restrained borders, clear typography and subtle arcs. Avoid decorative illustrations, photo backgrounds and repetitive headings. Use shared tokens and existing suitable components. Preserve real product assets and configured branding. Use contextual help instead of demo explanations.

| Area | Acceptance criteria | Existing evidence under frontend |
| --- | --- | --- |
| Overview and login | One product header, Overview and API Catalog navigation, contextual sign-in/account action. Compact Catalog call to action, readiness, instance count, build information and degraded states. Login keeps a clear route back. Retain the login-specific header behavior unless deliberately replacing it with equivalent navigation. | `src/components/App`, `Login`, `Header`, `Footer`, `cypress/e2e/login` |
| Discovery | Compact alphabetical service list. Search title or ID case-insensitively. Combine status and SSO filters, result count and clear action. Distinguish UP, DOWN and unknown using text. Distinguish initial loading, background refresh, empty registry, no match and failure. Preserve custom logo, styles, documentation link, version and service visibility rules. | `Dashboard`, `Tile`, `Search`, `src/selectors`, `dashboard.cy.js` |
| Service details | One title, description, back link, searchable service navigation, status, service/API IDs, base path, allowed instance details, SSO, homepage and related documentation. Honor `hideServiceInfo`. Disable unavailable actions. Keep the first endpoints near the top. Resolve registered gateway prefixes from data, including `apiml2`. Only show a gateway chooser if supported. | `DetailPage`, `ServiceTab`, `ServicesNavigationBar`, `detail-page.cy.js`, `multiple-gateway-services.cy.js` |
| REST and OpenAPI | Retain schemas, model examples, tags, path/summary/description search, server selection, authorization, parameters, body and media types, execution, response status/headers/body and copyable configured snippets including cURL CMD. Preserve host/base-path transforms and non-GET XSRF interception. Explain separate endpoint credentials. A failed operation leaves docs usable. | `Swagger`, `src/utils/filterApis.js`, `src/utils/generateSnippets.js`, both Swagger Cypress specs |
| Versions | Only offer useful version controls. Resolve defaults and missing versions gracefully. Validate distinct comparison selections, support reversing them and restore the prior selection on close. Old responses cannot overwrite a newer selection, even across a poll. | `ServiceVersionDiff`, `SwaggerUIApiml.test.jsx`, both `service-version-*` specs |
| GraphQL | Detect GraphQL services from metadata. Keep the real GraphiQL editor, same-origin gateway URL construction, schema introspection, variables, results, multiple tabs, history, docs, refetch, settings, shortcuts and error states. Give the editor space on narrow screens. | `GraphQL/GraphQLUIApiml.jsx`, `graphql-apiml.cy.js` |
| Manage APIs | Keyboard-accessible dropdown with Onboard new API and Refresh static APIs. Busy state, actionable result and safe retry. Preserve separate operation and permission errors. Provide a clear pending-changes state when save succeeds but refresh fails. | `Dashboard`, `Wizard`, `src/actions/refresh-static-apis-actions.test.jsx` |
| Diagnostics | Distinguish unavailable service, missing or invalid document, permission error, request failure, connectivity loss and unknown route. Keep navigation available. Show cause, action, returned message number and permitted instance information when present. Provide plain/generic fallbacks, accessible alerts, retry and redacted copy. | `Error`, `ErrorBoundary`, `PageNotFound`, `Swagger/ApiDocErrorPanel.test.jsx` |

### Wizard acceptance

Use [wizard configurations](../../api-catalog-ui/frontend/src/components/Wizard/configs), [existing reducer logic](../../api-catalog-ui/frontend/src/reducers/wizard-reducer.jsx), [wizard tests](../../api-catalog-ui/frontend/src/components/Wizard/WizardDialog.test.jsx) and [fixture files](../../api-catalog-ui/frontend/cypress/fixtures/enabler-test-files) together.

1. Preserve Plain Java, Spring, Micronaut, Node JS, Python, Static Onboarding and Direct Call to Eureka. Use stable method IDs. Match method-specific fields, dependencies, defaults, category order and output formats. The current Direct Call entry has no category list. Verify its existing handoff and keep instructions or a copyable request example. Do not silently add a live registration operation.
2. Provide an accessible stepper with Back, Continue, Cancel, correction and review. Handle repeated instances, routes and APIs, discovery, health/status/home paths, catalog metadata, authentication, certificates and SSL where applicable. Keep dependent values consistent. Validate before advance and on final review. Preserve deliberate edits when navigating back.
3. Import YAML locally with safe parsing and clear field errors. Test all six fixtures including placeholders and nested metadata. Preserve supported values and flag unsupported or unresolved fields before export. Avoid silently substituting demo values or dropping extra definitions. Test semantic round trips, malformed input, missing mandatory values and repeatable groups.
4. Provide a readable, copyable output. Direct saving applies only to authorized static onboarding. Confirm overwrite using the exact reviewed service ID and payload. Cancel and permission changes must leave the existing definition untouched. A successful save and a successful reload are separate outcomes. No deletion feature is requested.

### Interaction quality

- Check at 375, 768 and 1280+ CSS pixels, keyboard-only navigation and 200% zoom. Preserve access to columns and actions hidden on small screens through detail or disclosure views. Confine code/table overflow to its own scroll area.
- Use semantic landmarks, headings, labeled inputs, table headers, visible focus, adequate contrast, text status, keyboard menus, dialog focus containment/restoration and Escape. Announce loading, errors, validation and results without announcing every poll. Respect reduced motion.
- Verify title changes, back navigation, copied links, focus after route changes and consistent context under custom themes. Confirm public startup does not fetch privileged data or preload Swagger, GraphiQL and wizard bundles. Compare production build chunk sizes and initial requests before and after.

## 6. Verification runbook

Start from the repository root. Read the current [frontend scripts](../../api-catalog-ui/frontend/package.json), [Gradle tool versions](../../gradle/versions.gradle), [APIML build](../../apiml/build.gradle) and [integration workflow](../../.github/workflows/integration-tests.yml). At baseline Java targets 17 and Gradle provisions Node 24.10.0 and npm 10.9.0. Use the wrapper and configured repositories. Run installs in an isolated checkout if an existing dependency tree must be preserved.

### Local and build checks

```sh
# Repository root. Gradle installs the frontend lockfile dependencies.
./gradlew :api-catalog-ui:npmInstall --console=plain

# Frontend working directory
cd api-catalog-ui/frontend
npm run lint
npm run typecheck
npm test
npm run build
cd ../..
```

Add `typecheck` in milestone 1 before running that command. For the pre-change baseline omit the new command. For focused Jest runs use `npm test -- --runTestsByPath src/components/Login/Login.test.jsx` or the migrated test path. Use `npm run start` inside the frontend directory for Vite on port 3000 with its configured backend. The mock server is useful for isolated UI work. It does not establish Java integration.

```sh
# Focused existing contracts. Include new overview and routing tests as they are added.
./gradlew :apiml:test \
  --tests '*ApimlHomepageControllerTest*' \
  --tests '*HomePageTemplateResolutionTest*' \
  --tests '*ReactiveCatalogControllerTest*' \
  --tests '*ApiCatalogRedirectTests*' \
  --tests '*ApiCatalogUiSecurityHeaderTest*' --console=plain

# Full affected modules and application packaging
./gradlew :api-catalog-ui:build :api-catalog-services:test :apiml:test :apiml:bootJar --console=plain
git diff --check
git status --short
```

- Adapt [HomePageTemplateResolutionTest](../../apiml/src/test/java/org/zowe/apiml/acceptance/HomePageTemplateResolutionTest.java) to the shipped SPA resource. Keep the stopped-thread-context-class-loader regression, application class-loader assertion and HTTP 200 check. Test that the body is the intended index and its referenced chunks load. Keep the [redirect assertions](../../apiml/src/test/java/org/zowe/apiml/acceptance/ApiCatalogRedirectTests.java) and extend [security header checks](../../apiml/src/test/java/org/zowe/apiml/acceptance/ApiCatalogUiSecurityHeaderTest.java) to the root.
- Test the overview under ready/unready providers, missing versions, multiple/zero instances and discovery failure. Confirm anonymous users can load the overview but cannot read protected services or write definitions. Test OIDC return, logout in another tab, expiration, switching accounts without stale data and authorization loss during a wizard.
- Replace removed Redux-specific assertions with behavior tests before removing stale suites. Cover query cancellation, retry policy including the exceptional message code, launch under existing persisted state, no double polls, stale document races, gateway URL construction, ordinary and structured API errors and all mutation outcomes. Use deterministic timers and fixtures. Retain meaningful coverage and avoid skipped tests or relaxed thresholds.

### End-to-end and packaging

Use the repository's configured local test stack and fixture services. For a configured local APIML instance, `./gradlew :apiml:bootRun` starts the application. This alone does not provision every test service or identity provider. Verify the actual packaged `apiml/build/libs/apiml.jar` using the repository launch configuration, including its JVM flags and TLS settings. Inspect the nested Catalog resources if index or chunk resolution differs from development.

```sh
# From api-catalog-ui/frontend against a prepared local test instance
./node_modules/.bin/cypress run --config-file cypress.modulith.config.js \
  --browser chrome --headless \
  --spec 'cypress/e2e/**/*.cy.js,!cypress/e2e/login/login-oauth2.cy.js'
```

Run the standard `npm run cy:e2e:ci` in its configured CI environment. It targets the CI Gateway hostname and excludes Auth0. Run `npm run cy:e2e:ci-with-oidc` only with the configured provider and test credentials. Never print secrets. If unavailable, test the redirect/provider flow locally with stubs and mark live OIDC unverified.

Exercise all [existing Cypress suites](../../api-catalog-ui/frontend/cypress/e2e) plus new root, fallback, alias, filter restoration, authentication, permission and refresh cases. Update `cypress/support/commands.js` and selectors for the new navigation. Prefer roles, accessible names and stable IDs over DOM position. Keep the old URL tests even if helpers start using canonical URLs. Run smoke checks against the packaged app in a normal browser as well as Cypress. Verify embedded Catalog use with [zLUX](../../zlux-api-catalog/README.md) where available.

## 7. Definition of done and report

- [ ] One accessible, responsive UI ships in APIML. Real public data is available pre-login, existing protected flows and bookmarks still work, and no demo controls or mock values ship.
- [ ] Every matrix row has a passing behavioral check or a documented, reproducible blocker. Treat blocked integration coverage as outstanding.
- [ ] No redundant app-level store, polling, data persistence or leftover runtime/test imports. No unintended Gateway, discovery, authentication or packaging changes.
- [ ] Build, tests, security boundaries, startup fallback and packaged asset resolution verified. Include screenshots for overview, login, list, REST, diff, GraphiQL, wizard and failure states at desktop and mobile sizes using sanitized sample data.
- [ ] Update developer documentation for setup, routes, state ownership, new overview contract, configuration and testing. Record how to revert the UI and backend entry changes together using the previous known-good artifact. Keep public routes compatible during the transition.
- [ ] Report changed files by feature, commands with results, baseline versus new failures, evidence paths, deviations and remaining work. If a dependency is unavailable, state the precise missing prerequisite and rerun command. Complete independent checks first. Leave the working tree uncommitted.
