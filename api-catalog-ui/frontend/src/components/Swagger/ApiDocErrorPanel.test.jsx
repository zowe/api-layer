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
import '@testing-library/jest-dom';
import ApiDocErrorPanel from './ApiDocErrorPanel';

const apiDocError = {
    messageNumber: 'ZWEAC107W',
    messageKey: 'org.zowe.apiml.apicatalog.apiDocTlsNotTrusted',
    messageContent: "API Documentation for service 'discoverableclient' was not retrieved because the TLS connection was not trusted",
    messageReason: 'The certificate the service presented was rejected.',
    messageAction: 'Import the certificate into the API Catalog truststore.',
    messageInstanceId: '0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0',
};

describe('>>> ApiDocErrorPanel component tests', () => {
    it('should show what happened, why, and what to do', () => {
        render(<ApiDocErrorPanel apiDocError={apiDocError} />);

        expect(screen.getByTestId('apidoc-error-title')).toHaveTextContent('the TLS connection was not trusted');
        expect(screen.getByTestId('apidoc-error-reason')).toHaveTextContent(apiDocError.messageReason);
        expect(screen.getByTestId('apidoc-error-action')).toHaveTextContent(apiDocError.messageAction);
    });

    it('should show the message number and the instance id that locate the cause in the log', () => {
        render(<ApiDocErrorPanel apiDocError={apiDocError} />);

        const reference = screen.getByTestId('apidoc-error-reference');
        expect(reference).toHaveTextContent('ZWEAC107W');
        expect(reference).toHaveTextContent(apiDocError.messageInstanceId);
    });

    it('should be announced to assistive technology', () => {
        render(<ApiDocErrorPanel apiDocError={apiDocError} />);

        expect(screen.getByRole('alert')).toBeInTheDocument();
    });

    it('should omit the sections the Catalog did not send', () => {
        render(<ApiDocErrorPanel apiDocError={{ messageContent: 'Something went wrong' }} />);

        expect(screen.getByTestId('apidoc-error-title')).toBeInTheDocument();
        expect(screen.queryByTestId('apidoc-error-reason')).not.toBeInTheDocument();
        expect(screen.queryByTestId('apidoc-error-action')).not.toBeInTheDocument();
        expect(screen.queryByTestId('apidoc-error-reference')).not.toBeInTheDocument();
    });

    it('should fall back to the plain message when the Catalog sends no structured error', () => {
        render(<ApiDocErrorPanel apiDocErrorMessage="API documentation could not be retrieved. Invalid JSON" />);

        expect(screen.getByText('API documentation could not be retrieved. Invalid JSON')).toBeInTheDocument();
    });

    it('should fall back to the generic text when there is nothing at all', () => {
        render(<ApiDocErrorPanel />);

        expect(screen.getByText(/There may be something wrong in your Swagger definition/)).toBeInTheDocument();
    });
});
