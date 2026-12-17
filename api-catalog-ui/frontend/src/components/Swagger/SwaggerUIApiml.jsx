/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { Component } from 'react';
import * as React from 'react';
import SwaggerUi from 'swagger-ui-react';
import InstanceInfo from '../ServiceTab/InstanceInfo';
import getBaseUrl from '../../helpers/urls';
import { CustomizedSnippedGenerator } from '../../utils/generateSnippets';
import { AdvancedFilterPlugin } from '../../utils/filterApis';
import PropTypes from "prop-types";
import ApiDocErrorPanel, { apiDocErrorShape } from './ApiDocErrorPanel';

function transformSwaggerToCurrentHost(swagger, service) {
    swagger.host = window.location.host;

    if (swagger.servers?.length) {
        swagger.servers.forEach((server) => {
            const location = `${window.location.protocol}//${window.location.host}`;
            try {
                const swaggerUrl = new URL(server.url);
                if (swaggerUrl?.pathname?.includes('gateway')) {
                    const basePath = service?.basePath === '/' ? '' : service?.basePath || '';

                    server.url = location + basePath + swaggerUrl.pathname;
                }
                else {
                    server.url = location + swaggerUrl.pathname;
                }
            } catch (e) {
                // not a proper url, assume it is an endpoint
                server.url = location + server.url;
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

export default class SwaggerUIApiml extends Component {
    constructor(props) {
        super(props);
        // Each fetch of a document is numbered, so that an answer can be matched to the fetch that asked for it.
        this.currentLoad = 0;
        this.currentTarget = null;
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
    customPlugins = (load, operationMethod, operationPath) => () => ({
        statePlugins: {
            spec: {
                wrapSelectors: {
                    allowTryItOutFor: () => () => true,
                },
                wrapActions: {
                    updateLoadingStatus:
                        (ori) =>
                        (...args) => {
                            const [loadingStatus] = args;
                            if (this.currentLoad !== load) {
                                return ori(...args);
                            }
                            // eslint-disable-next-line react/no-unused-state
                            this.setState({ isLoading: loadingStatus === 'loading' });
                            // eslint-disable-next-line react/no-unused-state
                            this.setState({ loadingStatus });
                            // Only the fetch of the API document reports a loading status; a Try it out call does
                            // not. That is what tells the two apart, because Swagger UI runs the response
                            // interceptor for both and a 4xx answered to Try it out is what the user asked for,
                            // not a document that failed to load.
                            if (loadingStatus === 'failed' || loadingStatus === 'failedConfig') {
                                this.setState({
                                    swaggerReady: false,
                                    versionError: { apiDocError: readApiDocError(this.failedResponseBody) },
                                });
                            }
                            return ori(...args);
                        },
                },
            },
        },
        wrapComponents: {
            // prettier-ignore
            // eslint-disable-next-line no-shadow, react/no-unstable-nested-components
            operations: (Original, { React, specSelectors, layoutActions, fn }) => function Operations(props) {
                const { service, selectedVersion, tiles } = this.props;
                const operationsRoot = React.useRef(null);
                const match = operationMethod && operationPath && specSelectors.taggedOperations().entrySeq()
                    .map(([tag, group]) => [tag, group.get('operations').find(
                        (op) => op.get('path') === operationPath && op.get('method') === operationMethod
                    )])
                    .find(([, operation]) => operation);
                const [tag, operation] = match || [];
                const definition = operation?.get('operation');
                const id = operation && (
                    definition?.get('__originalOperationId') || definition?.get('operationId') ||
                    fn.opId(definition, operationPath, operationMethod) || operation.get('id')
                );

                React.useEffect(() => {
                    if (tag === undefined || !id) return;
                    const key = ['operations', tag, id];
                    const root = operationsRoot.current;
                    let frame;
                    const scrollWhenOpen = () => {
                        const openOperations = root.querySelectorAll('.opblock-summary-control[aria-expanded="true"]');
                        const summary = Array.from(openOperations).find((element) =>
                            element.querySelector('[data-path]')?.getAttribute('data-path') === operationPath &&
                            element.querySelector('.opblock-summary-method')?.textContent.toLowerCase() === operationMethod
                        );
                        const block = summary?.closest('.opblock');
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
                }, [tag, id, layoutActions, operationMethod, operationPath]);

                return (
                    <div ref={operationsRoot}>
                        <InstanceInfo {...props} service={service} selectedVersion={selectedVersion} tiles={tiles} />
                        <Original {...props} />
                    </div>
                )
            }.bind(this),
        },
    });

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
        let codeSnippets = null;
        if (service && 'apis' in service && service.apis && service.apis.length !== 0) {
            if (
                service.apis[selectedVersion] !== null &&
                service.apis[selectedVersion] !== undefined &&
                'codeSnippet' in service.apis[selectedVersion]
            ) {
                codeSnippets = service.apis[selectedVersion].codeSnippet;
            } else if (
                service.apis[service.defaultApiVersion] !== null &&
                service.apis[service.defaultApiVersion] !== undefined &&
                'codeSnippet' in service.apis[service.defaultApiVersion]
            ) {
                codeSnippets = service.apis[service.defaultApiVersion].codeSnippet;
            } else if (
                service.apis.default !== null &&
                service.apis.default !== undefined &&
                'codeSnippet' in service.apis.default
            ) {
                codeSnippets = service.apis.default.codeSnippet;
            }
        }

        try {
            // If no version selected use the default apiDoc
            if (
                (selectedVersion === null || selectedVersion === undefined) &&
                service?.apiDoc?.length
            ) {
                const swagger = transformSwaggerToCurrentHost(JSON.parse(service.apiDoc), service);

                this.setState({
                    swaggerReady: true,
                    swaggerLoad: load,
                    swaggerProps: {
                        dom_id: '#swaggerContainer',
                        spec: swagger,
                        presets: [SwaggerUi.presets.apis],
                        requestInterceptor: updateCsrfHeader,
                        requestSnippetsEnabled: true,
                        plugins: [this.customPlugins(load, operationMethod, operationPath), AdvancedFilterPlugin, CustomizedSnippedGenerator(codeSnippets)],
                        filter: endpointSelected ? true : filterText || true,
                        ...(endpointSelected && { docExpansion: 'none' }),
                    },
                });
            }
            if (selectedVersion && service) {
                const basePath = `${service.serviceId}/${selectedVersion}`;
                const url = `${getBaseUrl()}${import.meta.env.VITE_APIDOC_UPDATE}/${basePath}`;
                // The body of whatever failed last says nothing about the document about to be fetched.
                this.failedResponseBody = null;
                this.setState({
                    swaggerReady: true,
                    swaggerLoad: load,
                    // A version is fetched by Swagger UI itself, so the outcome of the previous one says nothing
                    // about this one.
                    versionError: null,
                    swaggerProps: {
                        dom_id: '#swaggerContainer',
                        url,
                        requestInterceptor: updateCsrfHeader,
                        presets: [SwaggerUi.presets.apis],
                        requestSnippetsEnabled: true,
                        plugins: [this.customPlugins(load, operationMethod, operationPath), AdvancedFilterPlugin, CustomizedSnippedGenerator(codeSnippets)],
                        filter: endpointSelected ? true : filterText || true,
                        ...(endpointSelected && { docExpansion: 'none' }),
                        responseInterceptor: (res) => {
                            if (!res.ok) {
                                // Swagger UI would show its own "failed to load API definition" here, with the raw
                                // body under it. The Catalog explains the cause itself, so the body is kept and,
                                // where it holds the explanation, shown in place of that. Kept rather than shown
                                // straight away because this runs for Try it out calls too: whether the document
                                // failed is decided by the loading status of the specification, above. A reply to
                                // a version the user has since left is not kept at all.
                                if (this.currentLoad === load) {
                                    this.failedResponseBody = res.text;
                                }
                                return res;
                            }
                            // response.text field is used to render the swagger
                            const swagger = transformSwaggerToCurrentHost(JSON.parse(res.text), service);
                            res.text = JSON.stringify(swagger);
                            return res;
                        },
                    },
                });
            }
        } catch (e) {
            throw new Error(e);
        }
    };

    render() {
        const { service, selectedVersion, serviceFetching } = this.props;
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
                        <SwaggerUi key={swaggerLoad} {...swaggerProps} />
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
