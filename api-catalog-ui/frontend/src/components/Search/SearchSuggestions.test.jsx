/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import '@testing-library/jest-dom';
import SearchSuggestions from './SearchSuggestions';

const mockNavigate = jest.fn();
jest.mock('react-router', () => ({
    __esModule: true,
    ...jest.requireActual('react-router'),
    useNavigate: () => mockNavigate,
}));

describe('>>> Search suggestions tests', () => {
    // What the dashboard is showing: already matched, against what each service registered and against the tile
    // that groups them. The suggestions offer those, and the endpoints that only the Catalog can find.
    const services = [{ serviceId: 'security', title: 'Security Service' }];
    const answeredForAnEndpoint = [
        {
            serviceId: 'security',
            title: 'Security Service',
            operations: [{ path: '/api/v1/certificates', method: 'post', summary: 'Uploads a certificate' }],
        },
    ];

    beforeEach(() => mockNavigate.mockClear());

    it('should show nothing until something is typed', () => {
        render(<SearchSuggestions searchCriteria="" services={services} searchResults={answeredForAnEndpoint} />);

        expect(screen.queryByTestId('search-suggestions')).toBeNull();
    });

    it('should offer the operation that answered, under the service it belongs to', () => {
        // The dashboard shows nothing for this: the words are in the document, which it does not hold.
        render(<SearchSuggestions searchCriteria="certificate" services={[]} searchResults={answeredForAnEndpoint} />);

        screen.getByTestId('search-suggestions');
        screen.getByText('Security Service');
        screen.getByText('POST');
        screen.getByText('/api/v1/certificates');
        screen.getByText('Uploads a certificate');
    });

    it('should open the service on what was searched for', async () => {
        render(<SearchSuggestions searchCriteria="certificate" services={[]} searchResults={answeredForAnEndpoint} />);

        await userEvent.click(screen.getByTestId('search-suggestion'));

        // Swagger UI opens filtered on it, so the endpoint that was looked for is the one on screen.
        expect(mockNavigate).toHaveBeenCalledWith('/service/security?q=certificate');
    });

    it('should offer a service that answered for itself, with no operation under it', () => {
        render(
            <SearchSuggestions
                searchCriteria="security"
                services={[]}
                searchResults={[{ serviceId: 'security', title: 'Security Service', operations: [] }]}
            />
        );

        screen.getByText('Security Service');
        expect(screen.queryByText('POST')).toBeNull();
    });

    it('should not let one document fill the list', () => {
        const manyOperations = [
            {
                serviceId: 'security',
                title: 'Security Service',
                operations: Array.from({ length: 20 }, (unused, index) => ({
                    path: `/api/v1/thing${index}`,
                    method: 'get',
                    summary: `Thing ${index}`,
                })),
            },
        ];

        render(<SearchSuggestions searchCriteria="thing" services={[]} searchResults={manyOperations} />);

        expect(screen.getAllByTestId('search-suggestion')).toHaveLength(8);
    });

    it('should show nothing when nothing answered', () => {
        render(<SearchSuggestions searchCriteria="nothing like this" services={[]} searchResults={[]} />);

        expect(screen.queryByTestId('search-suggestions')).toBeNull();
    });

    it('should offer what the browser matched even when the Catalog answered nothing', () => {
        // An installation that does not have the search yet, or one that cannot be reached: the list still holds
        // the services the browser can match for itself, which is what the dashboard filters by.
        render(
            <SearchSuggestions
                searchCriteria="security"
                services={[{ serviceId: 'security', title: 'Security Service' }]}
                searchResults={[]}
            />
        );

        screen.getByTestId('search-suggestions');
        screen.getByText('Security Service');
    });

    it('should not offer the same service twice', () => {
        // The Catalog answers for a service the browser has already matched by what it registered.
        render(
            <SearchSuggestions
                searchCriteria="security"
                services={[{ serviceId: 'security', title: 'Security Service' }]}
                searchResults={[{ serviceId: 'security', title: 'Security Service', operations: [] }]}
            />
        );

        expect(screen.getAllByTestId('search-suggestion')).toHaveLength(1);
    });

});
