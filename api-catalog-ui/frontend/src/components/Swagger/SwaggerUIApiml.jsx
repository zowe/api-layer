/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { Component, createContext, useContext, useEffect, useRef } from 'react';
import SwaggerUi from 'swagger-ui-react';
import InstanceInfo from '../ServiceTab/InstanceInfo';
import getBaseUrl from '../../helpers/urls';
import { CustomizedSnippedGenerator } from '../../utils/generateSnippets';
import { AdvancedFilterPlugin, documentMatches } from '../../utils/filterApis';
import PropTypes from "prop-types";
import ApiDocErrorPanel, { apiDocErrorShape } from './ApiDocErrorPanel';

const SwaggerServiceContext = createContext(null);

// OpenApiUtil appends this Markdown link to the description. Keep the download on the origin
// where the user signed in, even when the document advertises a different gateway address.
const catalogDocumentLink =
    /(\[Swagger\/OpenAPI JSON Document\]\()https?:\/\/[^/\s)]+(\/apicatalog\/api\/v1\/apidoc\/\S+\))$/;

function transformSwaggerToCurrentHost(swagger, service) {
    const { host, origin } = window.location;
    swagger.host = host;

    if (typeof swagger.info?.description === 'string') {
        swagger.info.description = swagger.info.description.replace(catalogDocumentLink, `$1${origin}$2`);
    }

    if (swagger.servers?.length) {
        swagger.servers.forEach((server) => {
            try {
                const swaggerUrl = new URL(server.url);
                if (swaggerUrl?.pathname?.includes('gateway')) {
                    const basePath = service?.basePath === '/' ? '' : service?.basePath || '';

                    server.url = origin + basePath + swaggerUrl.pathname;
                } else {
                    server.url = origin + swaggerUrl.pathname;
                }
            } catch {
                // not a proper url, assume it is an endpoint
                server.url = origin + server.url;
            }
        });
    }
    return swagger;
}

function setFilterBarStyle() {
    const filterInput = document.getElementsByClassName('operation-filter-input');
    if (filterInput && filterInput.length > 0) {
        filterInput.item(0).placeholder = 'Search in endpoints...';
    }
}

function getCookie(name) {
    const value = `; ${document.cookie}`;
    const parts = value.split(`; ${name}=`);
    if (parts.length === 2) return parts.pop().split(";").shift();
}

/**
 * Reads the explanation the API Catalog returns when it could not retrieve an API document.
 *
 * The body is the message shape the rest of the Catalog API uses, so the first message is the one that names the
 * cause. Anything else — an empty body, a proxy error page — leaves the panel with its own wording rather than
 * putting a page of HTML on screen.
 *
 * @param body the response body, as text
 * @returns {{messageNumber, messageContent, messageReason, messageAction, messageInstanceId}|null}
 */
function readApiDocError(body) {
    try {
        const message = JSON.parse(body)?.messages?.[0];
        return message?.messageContent ? message : null;
    } catch {
        // Nothing to handle: a body that is not JSON is a body that carries no explanation, which is one of the
        // outcomes this function is here to report. The panel then shows its own wording.
        return null;
    }
}

function updateCsrfHeader(request) {
    const csrfToken = getCookie("XSRF-TOKEN");
    if (csrfToken && request.method !== "GET") {
        request.headers["X-XSRF-TOKEN"] = csrfToken;
    }
    return request;
}

function getCodeSnippet(service, selectedVersion) {
    const apis = service?.apis;
    for (const version of [selectedVersion, service?.defaultApiVersion, 'default']) {
        const api = apis?.[version];
        if (api != null && 'codeSnippet' in api) {
            return api.codeSnippet;
        }
    }
    return null;
}

function findOperation(specSelectors, method, path) {
    if (!method || !path) return [];

    for (const [tag, group] of specSelectors.taggedOperations().entrySeq()) {
        const operation = group.get('operations').find((op) => op.get('path') === path && op.get('method') === method);
        if (operation) return [tag, operation];
    }
    return [];
}

function findOpenOperation(root, method, path) {
    const summaries = root.querySelectorAll('.opblock-summary-control[aria-expanded="true"]');
    const summary = Array.from(summaries).find((element) =>
        element.querySelector('[data-path]')?.dataset.path === path &&
        element.querySelector('.opblock-summary-method')?.textContent.toLowerCase() === method
    );
    return summary?.closest('.opblock');
}

function openOperation(root, layoutActions, tag, id, method, path) {
    if (tag === undefined || !id || !root) return undefined;

    const key = ['operations', tag, id];
    let frame;
    const scrollWhenOpen = () => {
        const block = findOpenOperation(root, method, path);
        if (!block) return;

        observer.disconnect();
        frame = requestAnimationFrame(() => block.scrollIntoView({ block: 'start' }));
    };
    const observer = new MutationObserver(scrollWhenOpen);
    observer.observe(root, {
        childList: true,
        subtree: true,
        attributes: true,
        attributeFilter: ['aria-expanded'],
    });
    layoutActions.show(['operations-tag', tag], true);
    layoutActions.show(key, true);
    // Swagger can mount the operation only after its virtual list reaches the requested row.
    layoutActions.scrollToVirtualizedOperation(key);
    scrollWhenOpen();

    return () => {
        observer.disconnect();
        if (frame !== undefined) cancelAnimationFrame(frame);
    };
}

function SwaggerOperations({ Original, system: { specSelectors, layoutActions, fn }, method, path, operationProps }) {
    const { service, selectedVersion, tiles } = useContext(SwaggerServiceContext);
    const operationsRoot = useRef(null);
    const [tag, operation] = findOperation(specSelectors, method, path);
    const definition = operation?.get('operation');
    const id = operation && (
        definition?.get('__originalOperationId') || definition?.get('operationId') ||
        fn.opId(definition, path, method) || operation.get('id')
    );

    useEffect(
        () => openOperation(operationsRoot.current, layoutActions, tag, id, method, path),
        [layoutActions, tag, id, method, path]
    );

    return (
        <div ref={operationsRoot}>
            <InstanceInfo {...operationProps} service={service} selectedVersion={selectedVersion} tiles={tiles} />
            <Original {...operationProps} />
        </div>
    );
}

function renderSwaggerOperations(configuration, operationProps) {
    return <SwaggerOperations {...configuration} operationProps={operationProps} />;
}

export default class SwaggerUIApiml extends Component {
    constructor(props) {
        super(props);
        // Each fetch of a document is numbered, so that an answer can be matched to the fetch that asked for it.
        this.currentLoad = 0;
        this.currentTarget = null;
        this.serviceContext = null;
        this.state = {
            swaggerReady: false,
            swaggerLoad: 0,
            swaggerProps: {},
            versionError: null,
        };
    }

    componentDidMount() {
        this.setSwaggerState();
    }

    componentDidUpdate(prevProps) {
        setFilterBarStyle();
        const { service, selectedVersion, operationMethod, operationPath } = this.props;
        if (
            service.serviceId !== prevProps.service.serviceId ||
            service.tileId !== prevProps.service.tileId ||
            service.apiDoc !== prevProps.service.apiDoc ||
            selectedVersion !== prevProps.selectedVersion ||
            operationMethod !== prevProps.operationMethod ||
            operationPath !== prevProps.operationPath
        ) {
            this.setSwaggerState();
        }
    }

    /**
     * The plugins of one fetch of one document.
     * <p>
     * Swagger UI builds its system once and keeps it, so these belong to the fetch that was current when it was
     * built. A request still in flight when the user moves on goes on running its own interceptors and actions
     * against this component, so each fetch is given an identity of its own and only the current one is allowed
     * to report. The name of the version will not do: leaving a version and coming back to it is a second fetch
     * of the same name, and the answer to the first would pass for the answer to the second.
     */
    customPlugins = (load, method, path) => () => ({
        statePlugins: {
            spec: {
                wrapSelectors: {
                    allowTryItOutFor: () => () => true,
                },
                wrapActions: {
                    // Both default and selected documents pass through here. The response interceptor
                    // also sees Try it out responses, which must keep their original content.
                    updateJsonSpec: (original) => (spec) =>
                        original(transformSwaggerToCurrentHost(spec, this.props.service)),
                    updateLoadingStatus: (original) => (...args) => this.updateLoadingStatus(load, original, args),
                },
            },
        },
        wrapComponents: {
            operations: (Original, system) => renderSwaggerOperations.bind(null, { Original, system, method, path }),
        },
    });

    updateLoadingStatus(load, original, args) {
        const [loadingStatus] = args;
        if (this.currentLoad === load) {
            // eslint-disable-next-line react/no-unused-state
            this.setState({ isLoading: loadingStatus === 'loading', loadingStatus });
            // Only a document fetch changes this status. An error from Try it out belongs to that request.
            if (loadingStatus === 'failed' || loadingStatus === 'failedConfig') {
                this.setState({
                    swaggerReady: false,
                    versionError: { apiDocError: readApiDocError(this.failedResponseBody) },
                });
            }
        }
        return original(...args);
    }

    interceptVersionResponse(response, load) {
        // Preserve the error body until the current document reports its loading status.
        if (!response.ok && this.currentLoad === load) {
            this.failedResponseBody = response.text;
        }
        return response;
    }

    setSwaggerState = () => {
        const { service, selectedVersion, filterText, operationMethod, operationPath } = this.props;
        const endpointSelected = Boolean(operationMethod && operationPath);
        // A new number only where another document is now being asked for. This runs again whenever the default
        // document is polled, every thirty seconds, and a version being fetched at that moment is still the one
        // the user is waiting for: numbering it afresh would leave its answer belonging to nobody.
        const target = JSON.stringify([service?.serviceId, selectedVersion, operationMethod, operationPath]);
        if (target !== this.currentTarget) {
            this.currentTarget = target;
            this.currentLoad += 1;
        }
        const load = this.currentLoad;
        // The words the service was found by seed the filter box only where the document answers them, so the
        // operations that answered the search are the ones on screen. A service is often found by what it
        // registered - its name, its description - and those words need not be in any of its operations: the
        // filter would then hide every one of them and the service would look as if it offered nothing. An
        // endpoint opened directly has nothing to filter on: Swagger UI opens it and expands it on its own.
        const seedFilter = !endpointSelected && Boolean(filterText) && documentMatches(filterText, service?.apiDoc);
        const swaggerProps = {
            dom_id: '#swaggerContainer',
            presets: [SwaggerUi.presets.apis],
            requestInterceptor: updateCsrfHeader,
            requestSnippetsEnabled: true,
            plugins: [
                this.customPlugins(load, operationMethod, operationPath),
                AdvancedFilterPlugin,
                CustomizedSnippedGenerator(getCodeSnippet(service, selectedVersion)),
            ],
            filter: seedFilter ? filterText : true,
            ...(endpointSelected && { docExpansion: 'none' }),
        };

        try {
            if (selectedVersion == null && service?.apiDoc?.length) {
                const spec = JSON.parse(service.apiDoc);
                this.setState({ swaggerReady: true, swaggerLoad: load, swaggerProps: { ...swaggerProps, spec } });
            }
            if (selectedVersion && service) {
                const url = `${getBaseUrl()}${import.meta.env.VITE_APIDOC_UPDATE}/${service.serviceId}/${selectedVersion}`;
                this.failedResponseBody = null;
                this.setState({
                    swaggerReady: true,
                    swaggerLoad: load,
                    versionError: null,
                    swaggerProps: {
                        ...swaggerProps,
                        // A versioned document is not the one the Catalog searched: the words the service was found
                        // by say nothing about what this version offers, so they filter nothing here.
                        filter: true,
                        url,
                        responseInterceptor: (response) => this.interceptVersionResponse(response, load),
                    },
                });
            }
        } catch (error) {
            throw new Error(error);
        }
    };

    /**
     * The value the operations of the document read from the context.
     * <p>
     * Swagger UI renders a component for every operation of the document, and each of them reads this value to
     * show where the operation is deployed. The document is polled every thirty seconds and every answer renders
     * this component again: a value made afresh on each render would re-render every operation although nothing
     * it shows has changed. The value is therefore kept for as long as the service, the version on screen and
     * the tiles are the same, and replaced as soon as one of them is another object.
     */
    contextValue = (service, selectedVersion, tiles) => {
        const current = this.serviceContext;
        const changed =
            !current ||
            current.service !== service ||
            current.selectedVersion !== selectedVersion ||
            current.tiles !== tiles;
        if (changed) {
            this.serviceContext = { service, selectedVersion, tiles };
        }
        return this.serviceContext;
    };

    render() {
        const { service, selectedVersion, serviceFetching, tiles } = this.props;
        const { swaggerReady, swaggerProps, swaggerLoad, versionError } = this.state;
        // A selected version is a document of its own, fetched separately: whether it loaded is what the user is
        // looking at, so the state of the default document neither hides it nor stands in for it.
        // A service opened out of the catalog is on screen before its own answer arrives, and until then it
        // carries no API document. That is not a document that could not be retrieved: saying so for the moment
        // the answer takes would accuse a service that is perfectly well.
        const documentMissing =
            service.apiDoc === undefined || service.apiDoc === null || service.apiDoc.length === 0;
        const error = selectedVersion ? Boolean(versionError) : documentMissing && !serviceFetching;
        const apiDocError = selectedVersion ? versionError?.apiDocError : service.apiDocError;
        const apiDocErrorMessage = selectedVersion ? null : service.apiDocErrorMessage;
        return (
            <div style={{ width: '100%', background: '#ffffff' }}>
                {error && (
                    <div style={{ width: '100%', background: '#ffffff', paddingLeft: 55 }}>
                        <ApiDocErrorPanel apiDocError={apiDocError} apiDocErrorMessage={apiDocErrorMessage} />
                    </div>
                )}
                {!error && swaggerReady && (
                    <div id="swaggerContainer" data-testid="swagger">
                        {/* Keyed by the fetch, so that Swagger UI, which builds its system once and keeps it,
                            gets a new one exactly when another document is asked for and not on a poll. */}
                        <SwaggerServiceContext.Provider value={this.contextValue(service, selectedVersion, tiles)}>
                            <SwaggerUi key={swaggerLoad} {...swaggerProps} />
                        </SwaggerServiceContext.Provider>
                    </div>
                )}
            </div>
        );
    }
}

SwaggerUIApiml.propTypes = {
    service: PropTypes.shape({
        apiDoc: PropTypes.string,
        apiDocErrorMessage: PropTypes.string,
        apiDocError: apiDocErrorShape,
    }).isRequired,
    url: PropTypes.string,
};

SwaggerUIApiml.defaultProps = {
    url: `${getBaseUrl()}/apidoc`,
};
