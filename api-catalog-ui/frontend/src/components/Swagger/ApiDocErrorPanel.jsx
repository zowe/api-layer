/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import PropTypes from 'prop-types';
import './ApiDocErrorPanel.css';

/**
 * The structured explanation the API Catalog returns alongside a service whose API doc could not be retrieved.
 * Exported so that components which only pass it through declare the same shape rather than a copy of it.
 */
export const apiDocErrorShape = PropTypes.shape({
    messageNumber: PropTypes.string,
    messageContent: PropTypes.string,
    messageReason: PropTypes.string,
    messageAction: PropTypes.string,
    messageInstanceId: PropTypes.string,
});

const FALLBACK_MESSAGE =
    "API documentation could not be retrieved. There may be something wrong in your Swagger definition. Please review the values of 'schemes', 'host' and 'basePath'.";

/**
 * Explains why the API documentation of a service could not be retrieved.
 *
 * The Catalog used to show one generic sentence whatever the cause, so telling an untrusted certificate from a
 * service that is simply down meant turning on debug logging on the API Catalog. Where the Catalog sends the
 * structured explanation, this shows the cause, why it happened and what to do about it, together with the message
 * instance id that locates the underlying error in the Catalog log.
 */
function ApiDocErrorPanel({ apiDocError, apiDocErrorMessage }) {
    if (!apiDocError?.messageContent) {
        // An older Catalog, or a cause reported before this field existed, still returns plain text only.
        return (
            <div className="apidoc-error" data-testid="apidoc-error">
                <h4 id="no-doc_message">{apiDocErrorMessage || FALLBACK_MESSAGE}</h4>
            </div>
        );
    }

    const { messageContent, messageReason, messageAction, messageNumber, messageInstanceId } = apiDocError;

    return (
        <div className="apidoc-error" data-testid="apidoc-error" role="alert">
            <h4 id="no-doc_message" className="apidoc-error-title" data-testid="apidoc-error-title">
                {messageContent}
            </h4>
            {messageReason && (
                <div className="apidoc-error-section">
                    <span className="apidoc-error-label">Why this happened</span>
                    <p data-testid="apidoc-error-reason">{messageReason}</p>
                </div>
            )}
            {messageAction && (
                <div className="apidoc-error-section">
                    <span className="apidoc-error-label">What to do</span>
                    <p data-testid="apidoc-error-action">{messageAction}</p>
                </div>
            )}
            {(messageNumber || messageInstanceId) && (
                <p className="apidoc-error-reference" data-testid="apidoc-error-reference">
                    {messageNumber && <span>{messageNumber}</span>}
                    {messageInstanceId && <span>Message instance ID: {messageInstanceId}</span>}
                </p>
            )}
        </div>
    );
}

ApiDocErrorPanel.propTypes = {
    apiDocError: apiDocErrorShape,
    apiDocErrorMessage: PropTypes.string,
};

ApiDocErrorPanel.defaultProps = {
    apiDocError: null,
    apiDocErrorMessage: null,
};

export default ApiDocErrorPanel;
