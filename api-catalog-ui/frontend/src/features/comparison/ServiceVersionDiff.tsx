/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import DOMPurify from 'dompurify';

export interface ServiceVersionDiffProps {
    /** Server-rendered comparison HTML; it is sanitized before it reaches the document. */
    html: string;
}

/**
 * The server-rendered comparison of two API versions (brief §4 "Comparison query"). The HTML is
 * shown as returned, after DOMPurify sanitization; no summary counts or other data are derived here.
 */
export default function ServiceVersionDiff({ html }: ServiceVersionDiffProps) {
    const sanitized = DOMPurify.sanitize(html);
    return (
        <div
            className="api-diff-content"
            data-testid="compare-content"
            // eslint-disable-next-line react/no-danger
            dangerouslySetInnerHTML={{ __html: sanitized }}
        />
    );
}
