/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import SwaggerUIApiml from './SwaggerUIApiml';

/**
 * Thin wrapper kept for the service page: the Query-owned service and catalog tiles are passed
 * in as props. The Swagger component itself is migrated in the developer-tools milestone.
 */
function SwaggerContainer({ service, tiles, selectedVersion }) {
    return <SwaggerUIApiml service={service} tiles={tiles} selectedVersion={selectedVersion} />;
}

export default SwaggerContainer;
