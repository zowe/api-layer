# API Catalog UI

The React single-page application of the Zowe API Mediation Layer. One shell serves the public
overview at `/` and the API Catalog, service details, version comparison, GraphiQL and the
onboarding wizard under hash routes. It is built into the `api-catalog-ui` Gradle module, copied into
`api-catalog-services`, and packaged in the single `apiml` application JAR.

The shell uses React 18, React Router 7 (hash router), TanStack Query 5 for server data and a small
session context. There is no Redux, RxJS or persistence middleware.

## Setup

The Gradle build provisions Node.js and npm (`projectNode` / `projectNpm` in
`gradle/versions.gradle`) and installs the lockfile through the Zowe registry:

```sh
# repository root
./gradlew :api-catalog-ui:npmInstall --console=plain
```

After that the scripts in `api-catalog-ui/frontend` run directly from a shell whose `node` / `npm`
match the pinned versions. `package.json` declares `engines`; npm only warns (`EBADENGINE`) when the
versions differ. To run the scripts directly with the Gradle-provisioned tools, put the npm and node
tool directories at the front of `PATH` (the node directory also ships a newer npm, so the npm
directory comes first):

```sh
export PATH=$PWD/../tools/npm/npm-v10.9.0/bin:$PWD/../tools/nodejs/node-v24.10.0-linux-x64/bin:$PATH
```

Useful commands (from `api-catalog-ui/frontend`):

| Command | Purpose |
| --- | --- |
| `npm run start` | Vite dev server on `https://localhost:3000/apicatalog/ui/v1/`, proxying non-UI paths to `VITE_GATEWAY_URL` (default `https://localhost:10010`) |
| `npm run start:dev` | Vite dev server plus `mocked-backend` on `http://localhost:8000` (legacy fixtures; see below) |
| `npm run start:mock` | `mocked-backend` alone (`mocked-backend/server.js`) |
| `npm run lint` | ESLint over `src/**/*.{js,jsx,ts,tsx}` |
| `npm run typecheck` | `tsc --noEmit` with the strict configuration in `tsconfig.json` |
| `npm test` | Jest (jsdom, React Testing Library), coverage and the HTML unit-test report |
| `npm run build` | Vite production build into `build/` with base `/apicatalog/ui/v1/` |

`mocked-backend` is a development-only fixture server (`src` fixtures from `mocked-backend/assets`).
It still serves the legacy `/containers` and `/apidoc/:serviceID/:version` shapes; it does not
implement the session query, overview, service details, static-api or permission endpoints the
current shell calls. Use a real local API ML instance (`./gradlew :apiml:bootRun` or the packaged
`apiml.jar`) for the full application, or extend `mocked-backend/routes/routes.js` when a UI-only
walkthrough needs new fixtures.

Gradle wiring (`api-catalog-ui/build.gradle`):

- `npmSetup` / `npmInstall` provision the Node distribution and install the lockfile.
- `npmTest` (run by `test`), `npmLint`, `npmTypecheck`, `npmBuild`; `build` depends on all of them.
- `api-catalog-services` runs the `copyUi` task, which copies `api-catalog-ui/frontend/build` into
  `api-catalog-services/build/uiStatic/static`; `processResources` packages it into the module JAR.

## Routes and URL contract

All routes are hash routes served from the packaged `index.html`. Builders live in
`src/app/routes.ts`; they encode path segments and query values once (`encodeURIComponent`).

| URL | Screen | Access |
| --- | --- | --- |
| `/` and `/#/` | Public Overview | Public |
| `/#/login` | Sign-in form (or resume a validated session) | Public |
| `/#/catalog?q=…&status=UP&sso=true` | API Catalog list; filters live in the URL and are shareable | Protected |
| `/#/service/:serviceId?version=<apiKey>` | Service details; `version` selects a real API key | Protected |
| `/#/service/:serviceId/compare?from=<apiKey>&to=<apiKey>` | Ordered version comparison | Protected |
| `/#/onboarding` | Static onboarding wizard; draft values stay out of the URL and storage | Protected |
| `/#/dashboard` | Legacy alias, replaced in history with `/catalog` and its query values | Protected |
| unknown hash route | "Page not found" diagnostic with links to Overview and Catalog | Public |

Entry points:

- **Root URL** (`/`, `/#/`) always shows the public Overview, with or without a session.
- **Legacy UI entry points** (`/apicatalog/ui/v1`, trailing slash, `index.html`) keep their previous
  Catalog entry behaviour: without a hash (or with a bare `#` / `#/`) an anonymous visitor goes to
  the login page and a signed-in visitor to `/catalog`, never the Overview. This entry decision is
  snapshotted once per page load (`src/app/entry.ts`, `AppShell.tsx`), so an in-app click on
  "Overview" stays on the Overview.
- A validated session returned from an OIDC round trip resumes the remembered internal destination
  (session storage key `apiml.session.destination`, allowlisted in `src/features/auth/destination.ts`).
  A destination outside `/catalog`, `/service/…` or `/onboarding` is ignored.

Protected routes render `RequireSession`: while the session is loading they show a status message,
when anonymous they redirect to `/#/login` with the current path and query as the return location.
After sign-in the user returns there; an expired session is reported once and sends the user back to
login.

## State ownership

One owner per kind of state (`src/app/AppShell.tsx`, `src/features`):

| State | Owner | Notes |
| --- | --- | --- |
| Signed-in user, session status, expiry, password-change notice | `SessionProvider` (`src/features/auth/session.tsx`) | Server-verified via `GET /apicatalog/api/v1/auth/query`; `login` / `logout` / `query` reuse `src/services/user.service.jsx`. Cross-tab `BroadcastChannel('auth_channel')` messages: `logout`, `login`, `logout-settled`. Local sign-out is immediate; queries that began before a logout or answer while one is pending are discarded. `generation` increments on user change and scopes private query keys. |
| Server data: catalog list, service details, API documents, comparison HTML, GraphQL schema | TanStack Query (`src/app/queryClient.ts`, `src/features/catalog/catalogQueries.ts`, `src/features/service/documentQueries.ts`) | Query keys are `[sessionGeneration, gateway, resource, …]`. Polling (30 s period, 300 ms debounce, 10 retries, 1000 ms linear delay, 401/403/500 stop, `ZWEAM104` exception) lives in `src/features/catalog/polling.ts` and is overridable through `VITE_STATUS_UPDATE_*`. Requests carry abort signals; unmounted or superseded queries ignore late answers. |
| Filters, selected service/version, comparison pair | URL / router (`src/app/routes.ts`) | Search typing and alias replacement use history `replace`. The last catalog search is kept in memory (`catalogMemory.ts`) only so the "Back to catalog" link restores it in the same page load. |
| Dialogs, menu focus, unsent form inputs | Component-local state | Manage APIs menu focus containment/restoration lives in `ManageApisMenu.tsx`. |
| Onboarding draft | Screen-scoped reducer (`src/features/onboarding/wizardState.ts`) | Not persisted, not in the URL. |
| Pending static definition after a save | `src/features/catalog/manageApis.ts` module store | Page-load scoped; cleared by a confirmed refresh that registers the saved service or when the session ends. |
| Legacy Redux persistence | `src/app/legacyPersistence.ts` | Startup removes only the old `persist:root` session-storage key; other origin storage is untouched. |

Private query caches, catalog filter memory, pending static changes and the remembered destination
are cleared on logout or account switch (`PrivateCacheBoundary` in `AppShell.tsx`). Expensive tools
(Swagger UI, GraphiQL, onboarding) are lazy-loaded chunks behind route boundaries, so a broken page
does not take down the header or navigation.

## Public overview contract

`GET /apicatalog/api/v1/overview` is anonymous, read-only and `Cache-Control: no-store`. It is
implemented by `CatalogOverviewController` / `CatalogOverviewService` in the `apiml` module and
exposed in `WebSecurityConfig` next to the other public Catalog read paths. Discovery work runs on a
worker thread (`Schedulers.boundedElastic()`), never on the WebFlux event loop. The response is a
`CatalogOverview` DTO:

```json
{
  "authenticationReady": true,
  "instanceCount": 2,
  "apiMl": { "version": "3.5.2", "build": "427" },
  "zowe": null
}
```

- `authenticationReady`: whether the configured authentication provider is usable. A failing
  lookup is `null` (unknown); a non-zOSMF provider is `true`.
- `instanceCount`: number of registered instances of the authentication service from discovery. A
  successful empty lookup is `0`; a failed lookup is `null` (unknown).
- `apiMl` / `zowe`: version and build number read once at startup from `VersionService`. A missing
  or `unknown` version yields `null`; an unknown build number alone yields a `null` `build`.
- Every session-generated value is nullable on purpose: the UI renders `Unknown` for `null` and
  never infers readiness from an absent value.

The client (`src/api/overview.ts`, `useOverview.ts`, `OverviewPage.tsx`) shows the observed
timestamp, a manual refresh, and degrades gracefully: a failed overview request leaves the shell,
the Overview text, the sign-in entry and navigation usable. The frontend never calls protected
endpoints on the public page (the anonymous overview request is the only API call).

`GET /` is served by `ApimlHomepageController`, which returns `classpath:/static/index.html` with
HTML content type and 200 (resolved through the application class loader). There is no catch-all:
missing assets, gateway routes and API errors stay JSON/404 as before, and the legacy
`/apicatalog/ui/v1/` entry chain is preserved.

## Layout

The product header and every page share one horizontal rhythm, so the logo, the page title and the
content start on the same left edge and the account action and the page actions end on the same
right edge.

- **Page container**: a page root takes the `apiml-page` class (`src/app/app-shell.css`). The
  header bar and `apiml-page` use the same rule: at most `--apiml-page-max-width` (1140px) wide,
  with a `--apiml-page-gutter` (24px, 16px on phones) on both sides. A page root never sets its
  own width, margin or padding. The login page stays narrower on purpose.
- **Spacing and controls**: gaps come from the `--apiml-space-1` to `--apiml-space-6` scale
  (4, 8, 12, 16, 24, 32px) and form controls take `--apiml-control-height` (40px, 44px on phones),
  both declared in `src/app/tokens.css`. Shell and feature stylesheets use `--apiml-*` tokens only;
  `src/app/tokens.test.ts` fails on a custom property that `tokens.css` does not define.
- **Breakpoints**: below 960px the catalog rows become a compact grid (the service ID moves under
  the service name), the service list of the details page becomes a "Switch service" popover and
  the onboarding methods take two columns. Below 720px the catalog rows are cards, the service
  facts fold behind a "Service details" toggle, the header takes two rows and the onboarding
  methods take one column. The two toggles exist in the DOM at every width and are hidden by
  `service.css` on wider screens.
- **Legacy stylesheets**: `src/index.css` still loads the pre-refresh stylesheets (`webflow.css`,
  `components/**`). A legacy rule that matches new markup is removed or scoped in the legacy file,
  not overridden from a feature stylesheet. The `*Layout.test.ts` suites next to the stylesheets
  guard the container, the grids and the removed legacy offsets.

## Configuration

Frontend build-time configuration (Vite `.env*` files, in `api-catalog-ui/frontend`):

| Variable | Default / meaning |
| --- | --- |
| `VITE_CATALOG_HOME` | API base path, `/apicatalog/api/v1` |
| `VITE_GATEWAY_URL` | Gateway origin for cross-origin development; empty means same origin |
| `VITE_STATUS_UPDATE_PERIOD` | Polling period in ms (30000) |
| `VITE_STATUS_UPDATE_DEBOUNCE` | Search/filter debounce in ms (300) |
| `VITE_STATUS_UPDATE_MAX_RETRIES` | Retry ceiling (10) |
| `VITE_STATUS_UPDATE_SCALING_DURATION` | Linear retry delay step in ms (1000) |
| `VITE_ZOWE_BUILD_INFO` | Build string shown in the footer |

The packaged build is served under `/apicatalog/ui/v1/` (`vite.config.js` `base`). The API base is
resolved at runtime from the page location when served behind the Gateway (see `src/helpers/urls.jsx`).

Runtime behavior that has a backend switch: static onboarding saves only when
`POST /gateway/auth/check` answers 204 for `ZOWE` / `APIML.SERVICES` / `READ`; the server remains the
final authority (`POST /static-api/generate` 201 success, 409 requires explicit overwrite confirmation
via `/static-api/override`, 403 is reported as a permission outcome). No credentials, tokens or YAML
secrets are written into the URL, persistent storage, logs or test artifacts.

## OpenAPI Explorer

The service docs panel renders the OpenAPI/Swagger document through a Swagger UI **layout plugin**:
Swagger UI stays the engine (parsing, operation resolution, try it out, request building) and the
Explorer replaces its layout, navigation, operation detail and request code (`layout: 'ExplorerLayout'`,
`plugins: [ExplorerPlugin]` in `src/features/service/SwaggerView.tsx`).
The document is fetched once by `documentQueries.ts`; nothing in `explorer/` fetches `/apidoc`.

| File (`src/features/service/explorer/`) | Role |
| --- | --- |
| `ExplorerPlugin.ts` | Swagger UI plugin: registers the `ExplorerLayout` component and the `allowTryItOutFor` selector wrapper that keeps Swagger UI's submit-method rules |
| `ExplorerLayout.tsx` | header, API details disclosure, navigation column (Operations / Schemas tabs, search, method filter), narrow one-pane layout, keyboard shortcuts |
| `ExplorerOperationDetail.tsx` | operation heading, route, authentication, parameters, request body, responses, pager, the `explorer-try` trigger |
| `ExplorerResponses.tsx` | responses per status code (`explorer-status` buttons) with media type and Example / Schema switch |
| `ExplorerSchemaDetail.tsx` | schema model plus "Used by": the operations whose request body or responses reference it |
| `ExplorerTrySheet.tsx` | the Try it out side sheet: a modal dialog hosting Swagger UI's own `OperationContainer` |
| `ExplorerRequestCode.tsx` | request code of the sheet, placed before Swagger UI's `responses` by `ExplorerPlugin`: one language select (remembered in local storage), Wrap lines, Copy, notes for placeholders and service examples |
| `requestCode.ts` | the request Execute would send (Swagger UI's `fn.buildRequest` over the entered values, `{name}` for empty required parameters), credential redaction, cURL through Swagger UI's generators and the other clients through `httpsnippet`, the service's static `codeSnippet` examples |
| `explorerOperations.ts` | document to operation model, the `?op=` key (`operationId`, else `METHOD path`), search and method filtering |
| `explorerDetail.ts` | schema references, parameters, request body and response views |
| `explorerSystem.ts`, `explorerParts.tsx`, `ExplorerViewContext.ts` | shared helpers and the service view context |
| `../explorer.css` | Explorer styles; `--apiml-*` tokens from `src/app/tokens.css` only (`tokens.test.ts` guards them) |

### URL contract

The selected operation lives in the URL next to the API version, so a selection is shareable and
Back walks through the selections: `/#/service/:serviceId?version=<apiKey>&op=<operation key>`.

- The operation key (E4) is the document's `operationId`, else `METHOD path` (for example
  `DELETE /widgets/{widgetId}`). It is carried by every row, the `data-operation-id` attribute.
- Selecting an operation pushes a history entry; Back to the list (narrow layout) and the version
  selector replace the current one. Without `?op=` the first operation of the list is shown and no
  entry is written until the user selects one.
- A key the document does not declare falls back to the first operation.

### Test ids (E10)

`explorer` (root), `explorer-nav`, `explorer-search`, `explorer-method-filter`, `explorer-operation`
(+ `data-operation-id`), `explorer-detail`, `explorer-back`, `explorer-status` (+ `data-status`),
`explorer-try`, `explorer-sheet`, `explorer-schemas-tab`, `explorer-schema`,
`explorer-api-details`. Kept from the previous layout: `#swaggerContainer`, `data-testid="swagger"`,
`#swagger-label`, `swagger-loading`, `swagger-error*` and `swagger-credentials-note` (inside the Try
it out sheet). Jest behaviour tests and the Cypress specs (`cypress/e2e/detail-page/`) use these ids
and the operation keys, never Swagger UI's opblock ids.

### Try it out side sheet (E6)

`explorer-try` opens `explorer-sheet`: `role="dialog"`, `aria-modal="true"`, named by its title and
the operation, at most 520px wide on the right and full screen below 720px. It traps Tab / Shift+Tab,
Esc, Close and a backdrop click close it and return focus to the trigger; the Explorer's keyboard
shortcuts stand down while it is open. Inside it Swagger UI's own `OperationContainer` renders the
parameters, the body editor, Execute / Clear, the request snippets (incl. cURL (CMD)) and the live
response, so `supportedSubmitMethods`, `requestSnippetsEnabled` and the XSRF `requestInterceptor`
(`updateCsrfHeader`) keep working unchanged. The separate-credentials note
(`swagger-credentials-note`) lives in the sheet verbatim. A 401 of a Try it out request is shown in
the sheet and never expires the Catalog session: only a 401 of the document query calls
`onUnauthorized`.

### Adding a Swagger UI plugin

`SwaggerView.tsx` passes Swagger UI a `plugins` array. A plugin is a plain object with
`components` (named React components a layout can reach through `system.getComponent(name)`) and
`statePlugins` (`selectors`, `actions`, `wrapSelectors`, `wrapActions`); `ExplorerPlugin` is the
smallest example (one component, one selector wrapper). Layout state that is not a Swagger UI
concern (the selected operation, the service, the tiles) is served through
`ExplorerViewContext` instead of props, because Swagger UI does not forward props to a layout.
A plugin that needs to read the document should use the system's selectors
(`specSelectors.specJson()`, `taggedOperations()`, `specResolvedSubtree(path)`) rather than parsing
the spec again.

## Testing

Run the frontend checks from `api-catalog-ui/frontend` after `:api-catalog-ui:npmInstall`:

```sh
npm run lint
npm run typecheck
npm test
npm run build
```

- **Unit/contract tests**: Jest + React Testing Library under `src/**/*.test.{js,jsx,ts,tsx}`
  (67 suites, 693 tests). Routes, session, query keys, polling, diagnostics, wizard, overview and
  the Explorer (including the Try it out side sheet) have dedicated suites.
  `npm test -- --runTestsByPath <file>` runs a focused file.
- **End-to-end**: Cypress specs under `cypress/e2e/{overview,dashboard,detail-page,graphql,login,onboarding}`.
  CI runs them against the packaged `apiml` test stack with:

  ```sh
  npm run cy:e2e:ci
  ```

  `cy:e2e:ci` targets `https://gateway-service:10010/apicatalog/ui/v1` and excludes the live-OIDC
  spec (`cypress/e2e/login/login-oauth2.cy.js`); `cy:e2e:ci-with-oidc` runs it where an OIDC
  provider is configured. `cy:e2e:localhost` targets a local stack on `localhost:10010`. The specs
  use the URL contract above: root Overview, legacy entry points, aliases, URL filters, session
  resume/expiry/logout, OIDC provider buttons, Manage APIs keyboard menu, static refresh outcomes,
  permission-gated onboarding and failure diagnostics. They never print credentials; Cypress env
  values (`username`, `password`, `catalogHomePage`, `loginUrl`) are supplied by the runner.
- **Backend tests**: `:apiml:test` (overview, homepage/redirect/security contracts) and
  `:api-catalog-services:test`; `:apiml:bootJar` packages the UI into `apiml/build/libs/apiml.jar`.
  Focused classes: `ApimlHomepageControllerTest`, `HomePageTemplateResolutionTest`,
  `ReactiveCatalogControllerTest`, `ApiCatalogRedirectTests`, `ApiCatalogUiSecurityHeaderTest`,
  `CatalogOverviewControllerTest`, `CatalogOverviewServiceTest`,
  `ApiCatalogSecurityAcceptanceTest`.

Cypress, Docker integration tests and live OIDC are verified in CI; they are not required for the
unit/build loop and must not be reported as run locally.

## Reverting the UI and backend entry changes together

The new UI, the packaged `index.html` and the root overview endpoint ship as one change: the
backend `GET /` now serves the React index instead of the Thymeleaf home template, and the frontend
expects `GET /apicatalog/api/v1/overview`. Do not mix an old UI artifact with the new backend entry
(or the reverse):

- To roll back a deployment, redeploy the **previous known-good `apiml` artifact** (release JAR).
  It contains its own embedded UI, its own `GET /` handling (Thymeleaf home page) and its own API
  surface; nothing else in `zowe.yaml` or the Gateway routing needs to change.
- In source control, revert the merge commit of this change on the release branch
  (`git revert -m 1 <merge-commit>`) or check out the last good release tag and rebuild
  `:apiml:bootJar`. Revert both sides together: the `api-catalog-ui/frontend` sources and the
  `apiml` entry/overview/security classes.
- Browser state written by the new shell is limited to the old `persist:root` session-storage key
  removal (one-time) and the short-lived `apiml.session.destination` key during an OIDC redirect.
  A rollback needs no cleanup; the old UI ignores both.

## Legacy notes

Standalone mode and `env-cmd` instructions for the OLD standalone Catalog build described in
earlier revisions of this file are no longer applicable to the unified shell; the API base is
derived from the page location and `VITE_GATEWAY_URL`.
