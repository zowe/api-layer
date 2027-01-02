/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { createContext } from 'react';
import type { CatalogContainer, CatalogService } from '../../../api/catalog';

/**
 * The service view the Explorer layout needs from the page around Swagger UI: the service, its
 * catalog tiles (InstanceInfo visibility), the selected API key, the document format label and the
 * selected operation with the callback that stores it (the URL, in the service page).
 */
export interface ExplorerViewContextValue {
    service: CatalogService;
    tiles: CatalogContainer[];
    apiKey: string | null;
    /** Format label from the document itself, e.g. `OpenAPI 3.0.3` or `Swagger 2.0`. */
    format: string;
    /** Selected operation key (`?op=`); null shows the list / the default first operation. */
    operationKey: string | null;
    /** Store a newly selected operation; null returns to the list on the narrow layout. */
    onOperationChange?: (key: string | null, options?: { replace?: boolean }) => void;
}

export const ExplorerViewContext = createContext<ExplorerViewContextValue | null>(null);
