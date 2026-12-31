/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { shallow } from 'enzyme';
import { describe, expect, it, jest } from '@jest/globals';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import SwaggerUIApiml from "./SwaggerUIApiml";

describe('>>> Swagger component tests', () => {
    afterEach(() => {
        document.body.innerHTML = '';
    });

    describe('Swagger/OpenAPI JSON Document link', () => {
        const documentPath = (version) => `/apicatalog/api/v1/apidoc/apicatalog/zowe.apiml.apicatalog%20${version}`;
        const externalOrigin = 'https://dvipa.example.com:10010';
        const selectedVersion = 'zowe.apiml.apicatalog 2.0.0';
        const jsonResponse = (body) => new Response(body, { headers: { 'Content-Type': 'application/json' } });
        const description = (version) =>
            `[Other documentation](${externalOrigin}/docs)\n\n[Swagger/OpenAPI JSON Document](${externalOrigin}${documentPath(version)})`;
        const service = {
            serviceId: 'apicatalog',
            apis: { default: { apiId: 'zowe.apiml.apicatalog' } },
            apiDoc: JSON.stringify({
                openapi: '3.1.0',
                info: { title: 'API Catalog', version: '1.0.0', description: description('1.0.0') },
                paths: {},
            }),
        };

        afterEach(() => {
            jest.restoreAllMocks();
        });

        it('opens the default document on the catalog origin and leaves other links alone', async () => {
            render(<SwaggerUIApiml service={service} />);

            const link = await screen.findByRole('link', { name: 'Swagger/OpenAPI JSON Document' });
            expect(link.href).toBe(window.location.origin + documentPath('1.0.0'));
            expect(screen.getByRole('link', { name: 'Other documentation' }).href).toBe(`${externalOrigin}/docs`);
        });

        it.each([{ swagger: '2.0' }, { openapi: '3.1.0' }])(
            'keeps the download on the catalog origin after switching to %j',
            async (format) => {
                const { rerender } = render(<SwaggerUIApiml service={service} />);
                await screen.findByRole('link', { name: 'Swagger/OpenAPI JSON Document' });

                const selectedDoc = JSON.stringify({
                    ...format,
                    info: { title: 'Selected API', version: '2.0.0', description: description('2.0.0') },
                    paths: {},
                });
                jest.spyOn(global, 'fetch').mockResolvedValue(jsonResponse(selectedDoc));
                rerender(<SwaggerUIApiml service={service} selectedVersion={selectedVersion} />);

                await screen.findByText('Selected API');
                const link = screen.getByRole('link', { name: 'Swagger/OpenAPI JSON Document' });
                expect(link.href).toBe(window.location.origin + documentPath('2.0.0'));
            }
        );

        it('uses the catalog origin for Try it out and preserves the document returned by the operation', async () => {
            const selectedDoc = JSON.stringify({
                openapi: '3.0.3',
                info: { title: 'API Catalog', version: '2.0.0', description: description('2.0.0') },
                servers: [{ url: `${externalOrigin}/apicatalog/api/v1` }],
                paths: {
                    '/apidoc/apicatalog': {
                        get: { summary: 'Get document', responses: { 200: { description: 'OK' } } },
                    },
                },
            });
            const fetchSpy = jest
                .spyOn(global, 'fetch')
                .mockResolvedValueOnce(jsonResponse(selectedDoc))
                .mockResolvedValueOnce(jsonResponse(service.apiDoc));
            const { container } = render(<SwaggerUIApiml service={service} selectedVersion={selectedVersion} />);

            fireEvent.click(await screen.findByText('Get document'));
            fireEvent.click(await screen.findByText('Try it out'));
            fireEvent.click(await screen.findByText('Execute'));

            await screen.findByText('Response body');
            expect(fetchSpy).toHaveBeenLastCalledWith(
                `${window.location.origin}/apicatalog/api/v1/apidoc/apicatalog`,
                expect.any(Object)
            );
            expect(container.querySelector('.live-responses-table')).toHaveTextContent(
                externalOrigin + documentPath('1.0.0')
            );
        });
    });

    it('expands and scrolls to the selected HTTP method at a shared path', async () => {
        const path = '/tokens/{id}';
        const service = {
            serviceId: 'gateway',
            baseUrl: 'https://gateway.example/',
            apis: { default: { apiId: 'gateway' } },
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                info: { title: 'Gateway', version: '1' },
                paths: {
                    [path]: {
                        get: { description: 'Read details for the token', responses: { 200: { description: 'OK' } } },
                        delete: { description: 'Evict the expired token', responses: { 204: { description: 'Removed' } } },
                    },
                },
            }),
        };
        const scrollIntoView = jest.fn();
        const originalScroll = Element.prototype.scrollIntoView;
        Element.prototype.scrollIntoView = scrollIntoView;
        try {
            const { container, rerender } = render(
                <SwaggerUIApiml service={service} operationMethod="delete" operationPath={path} />
            );
            await screen.findByText('Evict the expired token');
            const selected = container.querySelector('.opblock-delete');
            expect(selected.querySelector('.opblock-summary-control').getAttribute('aria-expanded')).toBe('true');
            expect(container.querySelector('.opblock-get .opblock-summary-control').getAttribute('aria-expanded')).toBe('false');
            await waitFor(() => expect(scrollIntoView).toHaveBeenCalledTimes(1));
            expect(scrollIntoView.mock.contexts[0]).toBe(selected);

            const updatedService = { ...service, baseUrl: 'https://updated-gateway.example/' };
            rerender(<SwaggerUIApiml service={updatedService} operationMethod="delete" operationPath={path} />);
            expect(screen.getByText(updatedService.baseUrl)).toBeTruthy();
            expect(container.querySelector('.opblock-delete')).toBe(selected);
        } finally {
            Element.prototype.scrollIntoView = originalScroll;
        }
    });

    it('should not render swagger if apiDoc is null', () => {
        const service = {
            serviceId: 'testservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/enabler/',
            basePath: '/enabler/api/v1',
            apiDoc: null,
        };
        service.apis = {
            codeSnippet: {
                codeBlock: 'code',
                endpoint: '/test',
                language: 'java',
            },
        };
        const wrapper = shallow(
            <div>
                <SwaggerUIApiml service={service} />
            </div>
        );
        const swaggerDiv = wrapper.find('#swaggerContainer');

        expect(swaggerDiv.length).toEqual(0);
    });

    it('should not render swagger if apis default is provided', () => {
        const service = {
            serviceId: 'testservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/enabler/',
            basePath: '/enabler/api/v1',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
            }),
            apis: {
                default: {
                    apiId: 'enabler',
                    codeSnippet: {
                        codeBlock: 'code',
                        endpoint: '/test',
                        language: 'java',
                    },
                },
            },
            defaultApiVersion: 0,
        };
        const wrapper = shallow(
            <div>
                <SwaggerUIApiml service={service} />
            </div>
        );
        const swaggerDiv = wrapper.find('#swaggerContainer');

        expect(swaggerDiv.length).toEqual(0);
    });

    it('should not render swagger if apiDoc is undefined', async () => {
        const service = {
            serviceId: 'testservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/enabler/',
            basePath: '/enabler/api/v1',
            defaultApiVersion: 0,
        };
        service.apis = [
            {
                default: { apiId: 'enabler' },
                codeSnippet: {
                    codeBlock: 'code',
                    endpoint: '/test',
                    language: 'java',
                },
            },
        ];

        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        await act(async () => root.render(<SwaggerUIApiml service={service} />));
        expect(container.textContent).toContain(`API documentation could not be retrieved`);
    });

    it('should not render swagger if apiDoc contains error', async () => {
        const service = {
            serviceId: 'testservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/enabler/',
            basePath: '/enabler/api/v1',
            defaultApiVersion: 0,
            apiDoc: null,
            apiDocErrorMessage: "API documentation could not be retrieved. Invalid JSON"

        };

        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        await act(async () => root.render(<SwaggerUIApiml service={service} />));
        expect(container.textContent).toEqual(`API documentation could not be retrieved. Invalid JSON`);
    });

    it('should transform swagger server url', async () => {
        const endpoint = '/enabler/api/v1';
        const service = {
            serviceId: 'testservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/enabler/',
            basePath: '/enabler/api/v1',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                servers: [{ url: `https://bad.com${endpoint}` }],
            }),
            apis: {
                default: {
                    apiId: 'enabler',
                    codeSnippet: {
                        codeBlock: 'code',
                        endpoint: '/test',
                        language: 'java',
                    },
                },
            },
            defaultApiVersion: 0,
        };
        service.apis = [
            {
                default: { apiId: 'enabler' },
                codeSnippet: {
                    codeBlock: 'code',
                    endpoint: '/test',
                    language: 'java',
                },
            },
        ];
        const tiles = [{}];
        const container = document.createElement('div');
        document.body.appendChild(container);

        await act(async () =>
            createRoot(container).render(<SwaggerUIApiml service={service}/>, container)
        );
        expect(container.textContent).toContain(`Servershttp://localhost${endpoint}`);
    });

    it('should update swagger', async () => {
        const endpoint1 = '/oldenabler/api/v1';
        const endpoint2 = '/newenabler/api/v2';
        const service1 = {
            serviceId: 'oldservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/oldenabler/',
            basePath: '/oldenabler/api/v1',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                servers: [{ url: `https://bad.com${endpoint1}` }],
            }),
            apis: {
                default: { apiId: 'oldenabler' },
            },
            defaultApiVersion: 0,
        };
        service1.apis = [
            {
                default: { apiId: 'enabler' },
                codeSnippet: {
                    codeBlock: 'code',
                    endpoint: '/test',
                    language: 'java',
                },
            },
        ];
        const service2 = {
            serviceId: 'newservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/newenabler/',
            basePath: '/newenabler/api/v1',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                servers: [{ url: `https://bad.com${endpoint2}` }],
            }),
            apis: {
                default: { apiId: 'oldenabler' },
            },
            defaultApiVersion: 0,
        };

        service2.apis = [
            {
                default: { apiId: 'enabler' },
                codeSnippet: {
                    codeBlock: 'code2',
                    endpoint: '/test2',
                    language: 'python',
                },
            },
        ];
        const container = document.createElement('div');
        document.body.appendChild(container);
        const tiles = [{}];
        await act(async () =>
            createRoot(container).render(<SwaggerUIApiml service={service1} />, container)
        );
        expect(container.textContent).toContain(`Servershttp://localhost${endpoint1}`);
        await act(async () =>
            createRoot(container).render(<SwaggerUIApiml service={service2} />, container)
        );
        expect(container.textContent).toContain(`Servershttp://localhost${endpoint2}`);
    });

    it('should get snippet from selectedVersion and render swagger', async () => {
        const endpoint1 = '/oldenabler/api/v1';
        const service1 = {
            serviceId: 'oldservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/oldenabler/',
            basePath: '/oldenabler/api/v1',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                servers: [{ url: `https://bad.com${endpoint1}` }],
            }),
            apis: {
                default: { apiId: 'oldenabler' },
            },
            defaultApiVersion: 0,
        };
        service1.apis = [
            {
                default: { apiId: 'enabler' },
            },
        ];
        service1.apis[0].codeSnippet = {
            codeBlock: 'code',
            endpoint: '/test',
            language: 'java',
        };

        const wrapper = shallow(
            <div>
                <SwaggerUIApiml service={service1} selectedVersion="0" />
            </div>
        );
        const swaggerDiv = wrapper.find('#swaggerContainer');

        expect(swaggerDiv).toBeDefined();
    });

    it('should not call a service broken while its API document is still on its way', () => {
        // The service is shown out of the catalog as soon as it is opened, before its own answer arrives, and
        // until then it carries no document. Saying it could not be retrieved would accuse a service that is well.
        const withoutDocument = { serviceId: 'testservice', title: 'Service', apis: [] };

        const wrapper = shallow(<SwaggerUIApiml service={withoutDocument} serviceFetching />);

        expect(wrapper.find('ApiDocErrorPanel').exists()).toEqual(false);
    });

    it('should report a document that is missing once it has been asked for', () => {
        const withoutDocument = { serviceId: 'testservice', title: 'Service', apis: [] };

        const wrapper = shallow(<SwaggerUIApiml service={withoutDocument} serviceFetching={false} />);

        expect(wrapper.find('ApiDocErrorPanel').exists()).toEqual(true);
    });

    it('should start Swagger UI filtered on what the service was found by', () => {
        // The service was found by one of its endpoints: Swagger UI opens on that endpoint rather than at the
        // top of a document that can hold hundreds of operations.
        const withDocument = {
            serviceId: 'testservice',
            title: 'Service',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                paths: { '/certificates': { post: { summary: 'Uploads a certificate' } } },
            }),
            apis: [],
        };

        const wrapper = shallow(<SwaggerUIApiml service={withDocument} filterText="certificates" />);

        expect(wrapper.state('swaggerProps').filter).toEqual('certificates');
    });

    it('should not filter a document whose operations say nothing of what was searched for', () => {
        // A service is often found by what it registered - its name, its description - and those words need not
        // be in any of its operations. Filtering on them would hide every operation and leave the document
        // looking as if the service offered nothing.
        const withDocument = {
            serviceId: 'testservice',
            title: 'Certificates Service',
            description: 'Looks after certificates',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                paths: { '/greetings': { get: { summary: 'Returns a greeting' } } },
            }),
            apis: [],
        };

        const wrapper = shallow(<SwaggerUIApiml service={withDocument} filterText="certificates" />);

        expect(wrapper.state('swaggerProps').filter).toEqual(true);
    });

    it('should leave the filter box empty when the service was opened directly', () => {
        const withDocument = {
            serviceId: 'testservice',
            title: 'Service',
            apiDoc: JSON.stringify({ openapi: '3.0.0', paths: {} }),
            apis: [],
        };

        const wrapper = shallow(<SwaggerUIApiml service={withDocument} filterText="" />);

        expect(wrapper.state('swaggerProps').filter).toEqual(true);
    });

    it('should leave the filter box empty for a versioned document, which is not the one the Catalog searched', () => {
        const serviceWithVersions = {
            serviceId: 'testservice',
            title: 'Service',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                paths: { '/certificates': { post: { summary: 'Uploads a certificate' } } },
            }),
            apis: { '0': { apiId: 'enabler' } },
        };

        const wrapper = shallow(
            <SwaggerUIApiml service={serviceWithVersions} selectedVersion="0" filterText="certificates" />
        );

        expect(wrapper.state('swaggerProps').filter).toEqual(true);
    });

    /**
     * The values the rendered tree hands to its context providers.
     */
    function providedValues(element, found = []) {
        if (Array.isArray(element)) {
            element.forEach((child) => providedValues(child, found));
        } else if (element && typeof element === 'object') {
            if (element.type?.$$typeof === Symbol.for('react.provider')) {
                found.push(element.props.value);
            }
            providedValues(element.props?.children, found);
        }
        return found;
    }

    it('should keep the value the operations read while the service, version and tiles are the same', () => {
        // Swagger UI renders a component for every operation, and each reads the service, the version and the
        // tiles from the context. The default document is polled every thirty seconds, so a value made afresh on
        // every render would re-render every operation although nothing it shows has changed.
        const service = {
            serviceId: 'gateway',
            title: 'Gateway',
            apiDoc: JSON.stringify({ openapi: '3.0.0', paths: {} }),
            apis: [],
        };
        const tiles = [{ id: 'gateway' }];
        const wrapper = shallow(<SwaggerUIApiml service={service} tiles={tiles} />);
        const shown = providedValues(wrapper.getElement());

        expect(shown).toHaveLength(1);
        expect(shown[0].service).toBe(service);
        expect(shown[0].tiles).toBe(tiles);

        wrapper.setProps({ serviceFetching: false });
        const polled = providedValues(wrapper.getElement());

        expect(polled[0]).toBe(shown[0]);

        // Another answer from the Catalog is another service object, and the operations have to see it.
        const refreshed = { ...service };
        wrapper.setProps({ service: refreshed });
        const updated = providedValues(wrapper.getElement());

        expect(updated[0]).not.toBe(shown[0]);
        expect(updated[0].service).toBe(refreshed);
        expect(updated[0].tiles).toBe(tiles);
    });

    describe('when the selected version fails to load', () => {
        const serviceWithVersions = {
            serviceId: 'testservice',
            title: 'Spring Boot Enabler Service',
            status: 'UP',
            basePath: '/enabler/api/v1',
            apiDoc: JSON.stringify({ openapi: '3.0.0', servers: [{ url: 'https://bad.com/enabler/api/v1' }] }),
            apis: [{ default: { apiId: 'enabler' } }],
            defaultApiVersion: 0,
        };

        const failedResponse = (body) => ({ ok: false, status: 404, text: body });

        /**
         * Swagger UI reports the outcome of fetching the API document through the loading status of the
         * specification, and runs the response interceptor for Try it out calls as well. A failure of the document
         * is therefore the two together: a body that came back with an error, and a specification that failed.
         */
        const specOf = (wrapper, load) => wrapper.instance().customPlugins(load)().statePlugins.spec;

        // What one fetch of a document holds: the interceptor it was given, and the number it was made under.
        const fetchOf = (wrapper) => ({ props: wrapper.state('swaggerProps'), load: wrapper.instance().currentLoad });

        const answerWith = (wrapper, fetch, body) => {
            fetch.props.responseInterceptor(failedResponse(body));
            specOf(wrapper, fetch.load).wrapActions.updateLoadingStatus(() => {})('failed');
            wrapper.update();
        };

        const failToLoad = (wrapper, body) => answerWith(wrapper, fetchOf(wrapper), body);

        it('should show the explanation the Catalog returned instead of the Swagger UI error', () => {
            const wrapper = shallow(<SwaggerUIApiml service={serviceWithVersions} selectedVersion="0" />);

            failToLoad(
                wrapper,
                JSON.stringify({
                    messages: [
                        {
                            messageNumber: 'ZWEAC110W',
                            messageContent: 'Its documentation URL is not accepted',
                            messageReason: 'The address is not one the API Catalog may fetch from',
                            messageAction: 'Correct the swaggerUrl',
                            messageInstanceId: 'b4a1',
                        },
                    ],
                })
            );

            const panel = wrapper.find('ApiDocErrorPanel');
            expect(panel.exists()).toEqual(true);
            expect(panel.prop('apiDocError').messageNumber).toEqual('ZWEAC110W');
            expect(wrapper.find('#swaggerContainer').exists()).toEqual(false);
        });

        it('should still report a failure when the body carries no explanation', () => {
            const wrapper = shallow(<SwaggerUIApiml service={serviceWithVersions} selectedVersion="0" />);

            failToLoad(wrapper, '<html>Gateway timeout</html>');

            const panel = wrapper.find('ApiDocErrorPanel');
            expect(panel.exists()).toEqual(true);
            expect(panel.prop('apiDocError')).toBeFalsy();
        });

        it('should not let the version left behind take the one on screen off it', () => {
            const wrapper = shallow(<SwaggerUIApiml service={serviceWithVersions} selectedVersion="0" />);
            const leftBehind = fetchOf(wrapper);

            wrapper.setProps({ selectedVersion: '1' });
            answerWith(wrapper, leftBehind, '{"messages":[{"messageContent":"too late"}]}');

            expect(wrapper.find('ApiDocErrorPanel').exists()).toEqual(false);
            expect(wrapper.find('#swaggerContainer').exists()).toEqual(true);
        });

        it('should not let the first fetch of a version answer for the second one', () => {
            const wrapper = shallow(<SwaggerUIApiml service={serviceWithVersions} selectedVersion="0" />);
            const firstFetch = fetchOf(wrapper);

            // Away and back again: the same version, asked for a second time, is a fetch of its own.
            wrapper.setProps({ selectedVersion: '1' });
            wrapper.setProps({ selectedVersion: '0' });
            answerWith(wrapper, firstFetch, '{"messages":[{"messageContent":"too late"}]}');

            expect(wrapper.find('ApiDocErrorPanel').exists()).toEqual(false);
            expect(wrapper.find('#swaggerContainer').exists()).toEqual(true);
        });

        it('should still explain the failure of a version polled over while it was being fetched', () => {
            const wrapper = shallow(<SwaggerUIApiml service={serviceWithVersions} selectedVersion="0" />);
            const inFlight = fetchOf(wrapper);

            // The Catalog polls the default document of every service on screen every thirty seconds, which
            // lands here while the selected version is still being fetched. It is still the fetch the user is
            // waiting for, so its answer is still the one to explain.
            wrapper.setProps({ service: { ...serviceWithVersions, apiDoc: JSON.stringify({ openapi: '3.0.1' }) } });

            answerWith(
                wrapper,
                inFlight,
                JSON.stringify({ messages: [{ messageNumber: 'ZWEAC108W', messageContent: 'not reachable' }] })
            );

            const panel = wrapper.find('ApiDocErrorPanel');
            expect(panel.exists()).toEqual(true);
            expect(panel.prop('apiDocError').messageNumber).toEqual('ZWEAC108W');
        });

        it('should pass through a successful plain text response from Try it out', () => {
            const wrapper = shallow(<SwaggerUIApiml service={serviceWithVersions} selectedVersion="0" />);
            const response = { ok: true, text: 'Service is up' };

            expect(wrapper.state('swaggerProps').responseInterceptor(response)).toBe(response);
        });

        it('should keep the documentation on screen when a Try it out call is answered with an error', () => {
            const wrapper = shallow(<SwaggerUIApiml service={serviceWithVersions} selectedVersion="0" />);

            // The same interceptor runs for Try it out, where a 400 is the answer the user asked for. Only the
            // document failing to load may take the documentation off the screen.
            wrapper.state('swaggerProps').responseInterceptor(failedResponse('{"error":"bad request"}'));
            wrapper.update();

            expect(wrapper.find('ApiDocErrorPanel').exists()).toEqual(false);
            expect(wrapper.find('#swaggerContainer').exists()).toEqual(true);
        });

        it('should not let a failed default document hide a version that loads', () => {
            const brokenDefault = { ...serviceWithVersions, apiDoc: null, apiDocErrorMessage: 'default is broken' };
            const wrapper = shallow(<SwaggerUIApiml service={brokenDefault} selectedVersion="0" />);

            expect(wrapper.find('ApiDocErrorPanel').exists()).toEqual(false);
            expect(wrapper.find('#swaggerContainer').exists()).toEqual(true);
        });
    });

    it('should not create element if api portal disabled and element does not exist', () => {
        const service = {
            serviceId: 'testservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/enabler/',
            basePath: '/enabler/api/v1',
            apiDoc: null,
        };
        service.apis = {
            codeSnippet: {
                codeBlock: 'code',
                endpoint: '/test',
                language: 'java',
            },
        };
        jest.spyOn(document, 'getElementById').mockImplementation(() => null);
        const wrapper = shallow(
            <div>
                <SwaggerUIApiml service={service} />
            </div>
        );
        const swaggerDiv = wrapper.find('span');

        expect(swaggerDiv).toBeDefined();
    });

    it('should set correct Gateway server URL based on its basePath', async () => {
        const endpoint = '/gateway/api/v1';
        const service = {
            serviceId: 'gateway',
            title: 'Gateway service',
            description: 'Gateway service',
            status: 'UP',
            secured: true,
            homePageUrl: 'http://localhost:10010/',
            basePath: '/',
            apiDoc: JSON.stringify({
                openapi: '3.0.0',
                servers: [{ url: `https://bad.com${endpoint}` }],
            }),
            apis: {
                default: {
                    apiId: 'gateway',
                },
            },
            defaultApiVersion: 0,
        };
        const wrapper = shallow(
            <div>
                <SwaggerUIApiml service={service}/>
            </div>
        );


        const tiles = [{}];
        const container = document.createElement('div');

        await act(async () =>
            createRoot(container).render(<SwaggerUIApiml service={service} />, container)
        );
        expect(container.textContent).toContain(`Servershttp://localhost${endpoint}`);

    });

    describe('updateCsrfHeader request interceptor', () => {
        const service = {
            serviceId: 'testservice',
            apiDoc: JSON.stringify({ openapi: '3.0.0' }),
            apis: { default: { apiId: 'testservice' } },
            defaultApiVersion: 0,
        };

        function getRequestInterceptor() {
            const wrapper = shallow(<SwaggerUIApiml service={service} />);
            return wrapper.instance().state.swaggerProps.requestInterceptor;
        }

        beforeEach(() => {
            Object.defineProperty(document, 'cookie', {
                configurable: true,
                get: () => 'XSRF-TOKEN=test-csrf-token',
            });
        });

        afterEach(() => {
            Object.defineProperty(document, 'cookie', {
                configurable: true,
                get: () => '',
            });
        });

        it('should add X-XSRF-TOKEN header for non-GET requests when cookie is present', () => {
            const interceptor = getRequestInterceptor();
            const request = { method: 'POST', headers: {} };
            const result = interceptor(request);
            expect(result.headers['X-XSRF-TOKEN']).toBe('test-csrf-token');
        });

        it('should add X-XSRF-TOKEN header for PUT requests when cookie is present', () => {
            const interceptor = getRequestInterceptor();
            const request = { method: 'PUT', headers: {} };
            const result = interceptor(request);
            expect(result.headers['X-XSRF-TOKEN']).toBe('test-csrf-token');
        });

        it('should not add X-XSRF-TOKEN header for GET requests', () => {
            const interceptor = getRequestInterceptor();
            const request = { method: 'GET', headers: {} };
            const result = interceptor(request);
            expect(result.headers['X-XSRF-TOKEN']).toBeUndefined();
        });

        it('should not add X-XSRF-TOKEN header when XSRF-TOKEN cookie is absent', () => {
            Object.defineProperty(document, 'cookie', {
                configurable: true,
                get: () => '',
            });
            const interceptor = getRequestInterceptor();
            const request = { method: 'POST', headers: {} };
            const result = interceptor(request);
            expect(result.headers['X-XSRF-TOKEN']).toBeUndefined();
        });

        it('should return the original request object', () => {
            const interceptor = getRequestInterceptor();
            const request = { method: 'POST', headers: {} };
            expect(interceptor(request)).toBe(request);
        });
    });

    it('should not create element api portal disabled and span already exists', () => {
        const service = {
            serviceId: 'testservice',
            title: 'Spring Boot Enabler Service',
            description: 'Dummy Service for enabling others',
            status: 'UP',
            secured: false,
            homePageUrl: 'http://localhost:10013/enabler/',
            basePath: '/enabler/api/v1',
            apiDoc: null,
        };
        service.apis = {
            codeSnippet: {
                codeBlock: 'code',
                endpoint: '/test',
                language: 'java',
            },
        };
        jest.spyOn(document, 'getElementById').mockImplementation(() => <span id="filter-label" />);
        const createElement = jest.spyOn(document, 'createElement');
        const wrapper = shallow(
            <div>
                <SwaggerUIApiml service={service} />
            </div>
        );
        const swaggerDiv = wrapper.find('span');

        expect(swaggerDiv.length).toEqual(0);
        expect(createElement).not.toHaveBeenCalled();
    });
});
