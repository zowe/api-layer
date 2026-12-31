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
import { fireEvent, render, screen } from '@testing-library/react';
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

        it.each([
            ['application/json', service.apiDoc, externalOrigin + documentPath('1.0.0')],
            ['text/plain', 'Service is up', 'Service is up'],
        ])('keeps Try it out on this origin and preserves %s', async (contentType, body, expected) => {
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
                .mockResolvedValueOnce(new Response(body, { headers: { 'Content-Type': contentType } }));
            const { container } = render(<SwaggerUIApiml service={service} selectedVersion={selectedVersion} />);

            fireEvent.click(await screen.findByText('Get document'));
            fireEvent.click(await screen.findByText('Try it out'));
            fireEvent.click(await screen.findByText('Execute'));

            await screen.findByText('Response body');
            expect(fetchSpy).toHaveBeenLastCalledWith(
                `${window.location.origin}/apicatalog/api/v1/apidoc/apicatalog`,
                expect.any(Object)
            );
            expect(container.querySelector('.live-responses-table')).toHaveTextContent(expected);
        });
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
